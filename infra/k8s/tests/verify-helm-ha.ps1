$ErrorActionPreference = 'Stop'

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$K8sDir = (Resolve-Path (Join-Path $ScriptDir '..')).Path
$RepoRoot = (Resolve-Path (Join-Path $K8sDir '..\..')).Path
$AlertsFile = (Resolve-Path (Join-Path $RepoRoot 'infra\observability\prometheus-alerts.yaml')).Path
$HelmImage = 'alpine/helm:3.17.0'

$TempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("sso-helm-verify-" + [System.Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $TempDir -Force | Out-Null

$RenderedFile = Join-Path $TempDir 'rendered-prod-ha.yaml'
$ValidatorPy = Join-Path $TempDir 'validate_k8s_ha.py'

try {
    Write-Host "[1/4] Running helm lint --strict (default values) via $HelmImage..."
    docker run --rm -v "${K8sDir}:/k8s:ro" $HelmImage lint --strict /k8s/helm/enterprise-sso
    if ($LASTEXITCODE -ne 0) {
        throw "helm lint --strict (default values) failed with exit code $LASTEXITCODE"
    }

    Write-Host "[2/4] Running helm lint --strict (values-prod-ha.yaml) via $HelmImage..."
    docker run --rm -v "${K8sDir}:/k8s:ro" $HelmImage lint --strict /k8s/helm/enterprise-sso -f /k8s/helm/enterprise-sso/values-prod-ha.yaml
    if ($LASTEXITCODE -ne 0) {
        throw "helm lint --strict (values-prod-ha.yaml) failed with exit code $LASTEXITCODE"
    }

    Write-Host "[3/4] Rendering helm template with values-prod-ha.yaml via $HelmImage..."
    $RenderedOutput = docker run --rm -v "${K8sDir}:/k8s:ro" $HelmImage template enterprise-sso /k8s/helm/enterprise-sso -f /k8s/helm/enterprise-sso/values-prod-ha.yaml
    if ($LASTEXITCODE -ne 0) {
        throw "helm template failed with exit code $LASTEXITCODE"
    }
    [System.IO.File]::WriteAllText($RenderedFile, ($RenderedOutput -join "`n") + "`n", [System.Text.UTF8Encoding]::new($false))

    Write-Host "[4/4] Programmatically verifying all HA, Pod Security, Zero-Trust, Ingress, PrometheusRule, and Dependency invariants..."

    $PyScript = @'
import os
import sys
import yaml


def load_yaml_docs(path):
    with open(path, "r", encoding="utf-8") as f:
        return [doc for doc in yaml.safe_load_all(f) if doc is not None]


def assert_true(cond, msg):
    if not cond:
        raise AssertionError(msg)


def env_map(container):
    out = {}
    for item in container.get("env", []):
        out[item["name"]] = item
    return out


def main():
    rendered_path, k8s_dir, alerts_path = sys.argv[1], sys.argv[2], sys.argv[3]
    docs = load_yaml_docs(rendered_path)
    assert_true(len(docs) >= 20, f"Expected >= 20 rendered K8s documents, got {len(docs)}")

    by_kind = {}
    for doc in docs:
        by_kind.setdefault(doc["kind"], []).append(doc)

    # 1. Verify Scope documentation in Chart.yaml, values.yaml, values-prod-ha.yaml
    chart_dir = os.path.join(k8s_dir, "helm", "enterprise-sso")
    with open(os.path.join(chart_dir, "Chart.yaml"), "r", encoding="utf-8") as f:
        chart_text = f.read()
    assert_true("Single-Cluster 3-Node HA" in chart_text and "out of scope" in chart_text.lower(),
                "Chart.yaml must explicitly state Single-Cluster 3-Node HA scope and Active-Active Multi-Site DR out of scope")

    for vf in ("values.yaml", "values-prod-ha.yaml"):
        vdata = load_yaml_docs(os.path.join(chart_dir, vf))[0]
        assert_true(vdata.get("global", {}).get("topologyScope") == "single-cluster-3-node-ha",
                    f"{vf}: global.topologyScope must be single-cluster-3-node-ha")
        assert_true(vdata.get("global", {}).get("multiSiteActiveActiveDrSupported") is False,
                    f"{vf}: global.multiSiteActiveActiveDrSupported must be false")

    # 2. ServiceAccounts baseline
    sas = {d["metadata"]["name"]: d for d in by_kind.get("ServiceAccount", [])}
    expected_components = ["keycloak", "management-api", "sso-worker", "admin-portal"]
    for comp in expected_components:
        sa_name = f"enterprise-sso-{comp}"
        assert_true(sa_name in sas, f"Missing ServiceAccount {sa_name}")
        assert_true(sas[sa_name].get("automountServiceAccountToken") is False,
                    f"ServiceAccount {sa_name} must set automountServiceAccountToken: false")

    # 3. ALL Deployments Pod Security & HA Baseline
    deployments = {d["metadata"]["labels"]["app.kubernetes.io/component"]: d for d in by_kind.get("Deployment", [])}
    assert_true(set(deployments.keys()) == set(expected_components),
                f"Expected Deployments for {expected_components}, got {sorted(deployments.keys())}")

    for comp, dep in deployments.items():
        pod_spec = dep["spec"]["template"]["spec"]
        assert_true(pod_spec.get("automountServiceAccountToken") is False,
                    f"{comp}: podSpec.automountServiceAccountToken must be false")
        assert_true(pod_spec.get("serviceAccountName") == f"enterprise-sso-{comp}",
                    f"{comp}: must use dedicated ServiceAccount enterprise-sso-{comp}")

        pod_sc = pod_spec.get("securityContext", {})
        assert_true(pod_sc.get("runAsNonRoot") is True, f"{comp}: pod securityContext.runAsNonRoot must be true")
        assert_true(pod_sc.get("seccompProfile", {}).get("type") == "RuntimeDefault",
                    f"{comp}: pod seccompProfile.type must be RuntimeDefault")

        tscs = pod_spec.get("topologySpreadConstraints", [])
        assert_true(any(t.get("topologyKey") == "topology.kubernetes.io/zone" for t in tscs),
                    f"{comp}: must define topologySpreadConstraints across topology.kubernetes.io/zone")

        containers = pod_spec.get("containers", [])
        assert_true(len(containers) >= 1, f"{comp}: must have at least 1 container")
        for c in containers:
            csc = c.get("securityContext", {})
            assert_true(csc.get("runAsNonRoot") is True, f"{comp}/{c['name']}: container runAsNonRoot must be true")
            assert_true(csc.get("allowPrivilegeEscalation") is False,
                        f"{comp}/{c['name']}: allowPrivilegeEscalation must be false")
            assert_true("ALL" in csc.get("capabilities", {}).get("drop", []),
                        f"{comp}/{c['name']}: capabilities.drop must contain ALL")
            assert_true(csc.get("seccompProfile", {}).get("type") == "RuntimeDefault",
                        f"{comp}/{c['name']}: container seccompProfile.type must be RuntimeDefault")
            for p in c.get("ports", []):
                cport = p.get("containerPort")
                assert_true(isinstance(cport, int) and cport >= 1024,
                            f"{comp}/{c['name']}: containerPort {cport} must be unprivileged (>= 1024) when runAsNonRoot=true and capabilities.drop=[ALL]")
            res = c.get("resources", {})
            assert_true("cpu" in res.get("requests", {}) and "memory" in res.get("requests", {}),
                        f"{comp}/{c['name']}: resources.requests cpu & memory required")
            assert_true("cpu" in res.get("limits", {}) and "memory" in res.get("limits", {}),
                        f"{comp}/{c['name']}: resources.limits cpu & memory required")
    print("  [PASS] Pod Security, Unprivileged Ports (>=1024) & HA Baseline across all 4 Deployments + ServiceAccounts")

    pdbs = {d["metadata"]["labels"]["app.kubernetes.io/component"]: d for d in by_kind.get("PodDisruptionBudget", [])}
    hpas = {d["metadata"]["labels"]["app.kubernetes.io/component"]: d for d in by_kind.get("HorizontalPodAutoscaler", [])}

    # 4. Keycloak HA Assertions
    kc = deployments["keycloak"]
    assert_true(kc["spec"]["replicas"] == 3, f"Keycloak replicas must be 3, got {kc['spec']['replicas']}")
    kc_c = kc["spec"]["template"]["spec"]["containers"][0]
    assert_true(kc_c["image"] == "registry.internal/enterprise-sso/keycloak:26.0.7-optimized",
                f"Keycloak must use pre-built optimized image, got {kc_c['image']}")
    assert_true(kc_c.get("args") == ["start", "--optimized"],
                f"Keycloak args must be ['start', '--optimized'], got {kc_c.get('args')}")
    assert_true(kc_c["securityContext"].get("readOnlyRootFilesystem") is True,
                "Keycloak container must enforce readOnlyRootFilesystem: true")
    kc_env = env_map(kc_c)
    for k, v in {
        "KC_CACHE": "ispn",
        "KC_CACHE_STACK": "jdbc-ping",
        "KC_HEALTH_ENABLED": "true",
        "KC_METRICS_ENABLED": "true",
        "KC_HTTP_METRICS_HISTOGRAMS_ENABLED": "true",
        "KC_PROXY_HEADERS": "xforwarded",
    }.items():
        assert_true(kc_env.get(k, {}).get("value") == v, f"Keycloak env {k} expected {v!r}, got {kc_env.get(k)}")
    for probe_name, expected_path in [
        ("startupProbe", "/health/started"),
        ("readinessProbe", "/health/ready"),
        ("livenessProbe", "/health/live"),
    ]:
        probe = kc_c.get(probe_name, {}).get("httpGet", {})
        assert_true(probe.get("port") == 9000 and probe.get("path") == expected_path,
                    f"Keycloak {probe_name} must target :9000 {expected_path}, got {probe}")
    assert_true(pdbs["keycloak"]["spec"]["minAvailable"] == 2, "Keycloak PDB minAvailable must be 2")
    assert_true(hpas["keycloak"]["spec"]["minReplicas"] == 3 and hpas["keycloak"]["spec"]["maxReplicas"] == 6,
                "Keycloak HPA must have minReplicas=3, maxReplicas=6")
    print("  [PASS] Keycloak 3-Node HA, optimized image, jdbc-ping, metrics histograms, :9000 probes, PDB=2, HPA 3..6")

    # 5. Management API Assertions
    mgmt = deployments["management-api"]
    assert_true(mgmt["spec"]["replicas"] == 2, "management-api replicas must be 2")
    mgmt_c = mgmt["spec"]["template"]["spec"]["containers"][0]
    mgmt_env = env_map(mgmt_c)
    assert_true(mgmt_env.get("SPRING_PROFILES_ACTIVE", {}).get("value") == "prod",
                "management-api SPRING_PROFILES_ACTIVE must be prod")
    assert_true(mgmt_env.get("SSO_AUTO_APPROVE_ENABLED", {}).get("value") == "false",
                "management-api SSO_AUTO_APPROVE_ENABLED must be false")
    hrm_rpm = int(mgmt_env.get("SSO_HRM_THROTTLE_MAX_EVENTS_PER_MINUTE", {}).get("value", "0"))
    hrm_batch = int(mgmt_env.get("SSO_HRM_THROTTLE_MAX_BATCH_SIZE", {}).get("value", "0"))
    assert_true(hrm_rpm == 600 and hrm_batch == 500 and hrm_rpm >= hrm_batch,
                f"management-api HRM throttle must set 600/min >= 500 batch, got rpm={hrm_rpm}, batch={hrm_batch}")
    assert_true("VAULT_ROLE_ID" in mgmt_env and "VAULT_SECRET_ID" in mgmt_env,
                "management-api must reference Vault AppRole secrets")
    mgmt_ann = mgmt["spec"]["template"]["metadata"].get("annotations", {})
    assert_true(mgmt_ann.get("prometheus.io/scrape") == "true"
                and mgmt_ann.get("prometheus.io/port") == "8081"
                and mgmt_ann.get("prometheus.io/path") == "/actuator/prometheus",
                f"management-api Prometheus scrape annotations invalid: {mgmt_ann}")
    assert_true(pdbs["management-api"]["spec"]["minAvailable"] == 1, "management-api PDB minAvailable must be 1")
    assert_true(hpas["management-api"]["spec"]["minReplicas"] == 2 and hpas["management-api"]["spec"]["maxReplicas"] == 6,
                "management-api HPA must have minReplicas=2, maxReplicas=6")
    print("  [PASS] Management API HA (2 replicas, prod, auto-approve=false, Vault AppRole, PDB=1, HPA 2..6)")

    # 6. SSO Worker Zero-Trust Isolation Assertions
    worker = deployments["sso-worker"]
    assert_true(worker["spec"]["replicas"] == 2, "sso-worker replicas must be 2")
    assert_true(pdbs["sso-worker"]["spec"]["minAvailable"] == 1, "sso-worker PDB minAvailable must be 1")
    worker_ann = worker["spec"]["template"]["metadata"].get("annotations", {})
    assert_true(worker_ann.get("prometheus.io/scrape") == "true"
                and worker_ann.get("prometheus.io/port") == "8082"
                and worker_ann.get("prometheus.io/path") == "/actuator/prometheus",
                f"sso-worker Prometheus scrape annotations invalid: {worker_ann}")

    worker_spec = worker["spec"]["template"]["spec"]
    for vol in worker_spec.get("volumes", []):
        assert_true("secret" not in vol, f"sso-worker must have ZERO Secret volume mounts, found {vol}")

    forbidden_tokens = ("vault", "keycloak", "kc_", "admin")
    for c in worker_spec["containers"]:
        assert_true(not c.get("envFrom"), f"sso-worker must not use envFrom: {c.get('envFrom')}")
        for e in c.get("env", []):
            ename = e["name"].lower()
            eval_str = str(e.get("value", "")).lower()
            sref = e.get("valueFrom", {}).get("secretKeyRef", {})
            sname = str(sref.get("name", "")).lower()
            skey = str(sref.get("key", "")).lower()
            for tok in forbidden_tokens:
                assert_true(tok not in ename, f"sso-worker env name {e['name']} violates Zero-Trust token {tok!r}")
                assert_true(tok not in eval_str, f"sso-worker env value for {e['name']} violates Zero-Trust token {tok!r}")
                assert_true(tok not in sname, f"sso-worker secretRef {sname} violates Zero-Trust token {tok!r}")
                assert_true(tok not in skey, f"sso-worker secretKey {skey} violates Zero-Trust token {tok!r}")
    print("  [PASS] sso-worker Zero-Trust Isolation (ZERO Vault/Keycloak/Admin env vars or Secret mounts)")

    # 7. Admin Portal Assertions
    portal = deployments["admin-portal"]
    assert_true(portal["spec"]["replicas"] == 2, "admin-portal replicas must be 2")
    assert_true(pdbs["admin-portal"]["spec"]["minAvailable"] == 1, "admin-portal PDB minAvailable must be 1")
    assert_true(portal["spec"]["template"]["spec"]["containers"][0]["ports"][0]["containerPort"] == 8080,
                "admin-portal containerPort must be unprivileged port 8080")
    svcs = {d["metadata"]["name"]: d for d in by_kind.get("Service", [])}
    assert_true(svcs["enterprise-sso-admin-portal"]["spec"]["ports"][0]["port"] == 8080,
                "admin-portal Service port must be 8080")
    print("  [PASS] Admin Portal HA (2 replicas, PDB=1, unprivileged port 8080)")

    # 8. NGINX Ingress Assertions
    ingresses = by_kind.get("Ingress", [])
    zones_found = {}
    server_snippet_owners_by_host = {}
    all_hosts = set()
    for ing in ingresses:
        ing_name = ing["metadata"]["name"]
        ann = ing["metadata"].get("annotations", {})
        zone = ing["metadata"].get("labels", {}).get("sso.enterprise.io/rate-limit-zone")
        if zone:
            zones_found[zone] = ann.get("nginx.ingress.kubernetes.io/limit-rps")
        assert_true(ing["spec"].get("ingressClassName") == "nginx", f"Ingress {ing_name} must use nginx class")
        assert_true(bool(ing["spec"].get("tls")), f"Ingress {ing_name} must configure TLS")

        # Reject invalid ingress-nginx controller ConfigMap HSTS annotations
        for bad_hsts_key in (
            "nginx.ingress.kubernetes.io/hsts",
            "nginx.ingress.kubernetes.io/hsts-max-age",
            "nginx.ingress.kubernetes.io/hsts-include-subdomains",
        ):
            assert_true(bad_hsts_key not in ann,
                        f"Ingress {ing_name} must not use invalid annotation {bad_hsts_key}")

        # Enforce HSTS via configuration-snippet
        cfg_snippet = ann.get("nginx.ingress.kubernetes.io/configuration-snippet", "")
        assert_true("Strict-Transport-Security" in cfg_snippet
                    and "max-age=31536000" in cfg_snippet
                    and "includeSubDomains" in cfg_snippet,
                    f"Ingress {ing_name} must enforce HSTS via configuration-snippet, got: {cfg_snippet!r}")

        assert_true(ann.get("nginx.ingress.kubernetes.io/proxy-body-size") == "1m",
                    f"Ingress {ing_name} must set proxy-body-size=1m")

        srv_snippet = ann.get("nginx.ingress.kubernetes.io/server-snippet")
        for rule in ing["spec"].get("rules", []):
            host = rule.get("host")
            assert_true(bool(host), f"Ingress {ing_name} rule missing host")
            all_hosts.add(host)
            if srv_snippet is not None:
                assert_true("/actuator" in srv_snippet and "403" in srv_snippet,
                            f"Ingress {ing_name} server-snippet must deny /actuator with 403")
                server_snippet_owners_by_host.setdefault(host, []).append(ing_name)
            for p in rule.get("http", {}).get("paths", []):
                path_str = p.get("path", "").lower()
                assert_true("/actuator" not in path_str and "/metrics" not in path_str,
                            f"Ingress {ing_name} must NEVER route {path_str} publicly")

    for host in sorted(all_hosts):
        owners = server_snippet_owners_by_host.get(host, [])
        assert_true(len(owners) == 1,
                    f"Host {host!r} must have EXACTLY ONE Ingress owning server-snippet (/actuator 403), got {owners}")

    for required_zone in ("login", "refresh", "jwks", "admin", "hrm"):
        assert_true(required_zone in zones_found and zones_found[required_zone],
                    f"Missing separated NGINX rate-limit Ingress for zone {required_zone!r}; found {zones_found}")
    assert_true(len(set([zones_found["login"], zones_found["refresh"], zones_found["jwks"], zones_found["admin"]])) >= 4,
                f"Keycloak Ingress rate-limits must be separated: {zones_found}")
    print(f"  [PASS] NGINX Ingress separated rate-limits {zones_found}, TLS, HSTS configuration-snippet, 1m body cap, 1 canonical /actuator 403 server-snippet per host")

    # 9. Zero-Trust NetworkPolicies Assertions
    nps = {d["metadata"]["name"]: d for d in by_kind.get("NetworkPolicy", [])}
    assert_true("enterprise-sso-default-deny-all" in nps, "Missing default-deny-all NetworkPolicy")
    deny_np = nps["enterprise-sso-default-deny-all"]
    assert_true(deny_np["spec"]["podSelector"] == {}, "default-deny-all must target podSelector: {}")
    assert_true(set(deny_np["spec"]["policyTypes"]) == {"Ingress", "Egress"},
                "default-deny-all must cover both Ingress and Egress")
    assert_true("ingress" not in deny_np["spec"] and "egress" not in deny_np["spec"],
                "default-deny-all must not allow any ingress or egress rules")

    # Check sso-worker NetworkPolicy strictly
    worker_np = nps.get("enterprise-sso-sso-worker")
    assert_true(worker_np is not None, "Missing sso-worker NetworkPolicy")
    assert_true(set(worker_np["spec"]["policyTypes"]) == {"Ingress", "Egress"}, "sso-worker NP must set Ingress & Egress")
    # Ingress ONLY from Prometheus on port 8082
    w_ing = worker_np["spec"].get("ingress", [])
    assert_true(len(w_ing) == 1, f"sso-worker NP must allow ingress ONLY from Prometheus, got {len(w_ing)} rules")
    w_ing_ports = [p["port"] for p in w_ing[0].get("ports", [])]
    assert_true(w_ing_ports == [8082], f"sso-worker NP ingress must allow ONLY port 8082, got {w_ing_ports}")
    assert_true(w_ing[0]["from"][0]["podSelector"]["matchLabels"].get("app.kubernetes.io/name") == "prometheus",
                "sso-worker NP ingress must restrict to Prometheus podSelector")

    # Egress checks for sso-worker
    w_egr = worker_np["spec"].get("egress", [])
    w_egr_ports = set()
    all_except_cidrs = set()
    for rule in w_egr:
        for p in rule.get("ports", []):
            w_egr_ports.add(p["port"])
        for target in rule.get("to", []):
            target_str = yaml.safe_dump(target).lower()
            assert_true("vault" not in target_str, f"sso-worker NP MUST NOT allow Vault egress: {target}")
            assert_true("keycloak" not in target_str, f"sso-worker NP MUST NOT allow Keycloak egress: {target}")
            if "ipBlock" in target:
                for ex in target["ipBlock"].get("except", []):
                    all_except_cidrs.add(ex)
    assert_true(8200 not in w_egr_ports and 8080 not in w_egr_ports,
                f"sso-worker NP MUST NOT allow ports 8200 (Vault) or 8080 (Keycloak), got {w_egr_ports}")
    for req_port in (5432, 5672, 53, 443):
        assert_true(req_port in w_egr_ports, f"sso-worker NP missing required egress port {req_port}")
    for req_except in (
        "0.0.0.0/8",
        "127.0.0.0/8",
        "100.64.0.0/10",
        "169.254.169.254/32",
        "224.0.0.0/4",
        "240.0.0.0/4",
        "::/96",
        "::ffff:0:0/96",
        "fe80::/10",
        "fc00::/7",
        "ff00::/8",
    ):
        assert_true(req_except in all_except_cidrs,
                    f"sso-worker NP ipBlock.except MUST explicitly exclude {req_except}, got {sorted(all_except_cidrs)}")

    # Check keycloak, management-api, admin-portal NetworkPolicies exist with expected ports
    kc_np = nps["enterprise-sso-keycloak"]
    kc_ing_ports = {p["port"] for r in kc_np["spec"]["ingress"] for p in r["ports"]}
    kc_egr_ports = {p["port"] for r in kc_np["spec"]["egress"] for p in r["ports"]}
    assert_true({8080, 9000, 7800}.issubset(kc_ing_ports), f"keycloak NP ingress ports missing: {kc_ing_ports}")
    assert_true({5432, 53, 587, 443, 7800}.issubset(kc_egr_ports), f"keycloak NP egress ports missing: {kc_egr_ports}")

    mgmt_np = nps["enterprise-sso-management-api"]
    mgmt_ing_ports = {p["port"] for r in mgmt_np["spec"]["ingress"] for p in r["ports"]}
    mgmt_egr_ports = {p["port"] for r in mgmt_np["spec"]["egress"] for p in r["ports"]}
    assert_true(mgmt_ing_ports == {8081}, f"management-api NP ingress ports invalid: {mgmt_ing_ports}")
    assert_true({5432, 8200, 8080, 53}.issubset(mgmt_egr_ports), f"management-api NP egress ports missing: {mgmt_egr_ports}")

    portal_np = nps["enterprise-sso-admin-portal"]
    portal_ing_ports = {p["port"] for r in portal_np["spec"]["ingress"] for p in r["ports"]}
    assert_true(portal_ing_ports == {8080}, f"admin-portal NP ingress ports invalid: {portal_ing_ports}")
    assert_true(portal_np["spec"].get("egress") == [], "admin-portal NP should deny all egress")
    print("  [PASS] Zero-Trust NetworkPolicies (default-deny + keycloak/management-api/sso-worker/admin-portal)")

    # 10. ExternalSecrets Assertions
    stores = by_kind.get("SecretStore", [])
    assert_true(len(stores) == 1 and "vault" in stores[0]["spec"]["provider"],
                "Expected 1 Vault SecretStore")
    ext_secrets = by_kind.get("ExternalSecret", [])
    assert_true(len(ext_secrets) == 6, f"Expected 6 ExternalSecrets, got {len(ext_secrets)}")
    for es in ext_secrets:
        es_yaml = yaml.safe_dump(es).lower()
        assert_true("sso-worker" not in es_yaml and "worker" not in es_yaml,
                    f"ExternalSecret MUST NOT target sso-worker: {es['metadata']['name']}")
    print("  [PASS] ExternalSecrets (Vault SecretStore + 6 ExternalSecrets; ZERO for sso-worker)")

    # 11. PrometheusRule 100% Verbatim Alignment Assertions
    prom_rules = by_kind.get("PrometheusRule", [])
    assert_true(len(prom_rules) == 1, f"Expected 1 PrometheusRule, got {len(prom_rules)}")
    assert_true(prom_rules[0]["apiVersion"] == "monitoring.coreos.com/v1", "PrometheusRule apiVersion mismatch")
    canonical_alerts = load_yaml_docs(alerts_path)[0]
    rendered_groups = prom_rules[0]["spec"]["groups"]
    canonical_groups = canonical_alerts["groups"]

    rendered_names = [r["alert"] for g in rendered_groups for r in g["rules"]]
    canonical_names = [r["alert"] for g in canonical_groups for r in g["rules"]]
    assert_true(len(canonical_names) == 14, f"Canonical alerts file must have 14 rules, got {len(canonical_names)}")
    assert_true(rendered_names == canonical_names,
                f"PrometheusRule alert names mismatch!\nRendered:  {rendered_names}\nCanonical: {canonical_names}")
    assert_true(rendered_groups == canonical_groups,
                "PrometheusRule spec.groups does NOT match infra/observability/prometheus-alerts.yaml verbatim!")
    print(f"  [PASS] PrometheusRule matches all {len(rendered_names)} alert names, PromQL, labels & annotations 100% verbatim")

    # 12. HA Dependency Manifests Assertions
    deps_dir = os.path.join(k8s_dir, "dependencies")

    # 12a. Postgres CNPG
    pg_docs = load_yaml_docs(os.path.join(deps_dir, "postgres-cnpg-cluster.yaml"))
    pg_cluster = next((d for d in pg_docs if d["kind"] == "Cluster" and d["apiVersion"] == "postgresql.cnpg.io/v1"), None)
    assert_true(pg_cluster is not None, "Missing CNPG Cluster in postgres-cnpg-cluster.yaml")
    assert_true(pg_cluster["spec"]["instances"] == 3, "CNPG Cluster instances must be 3")
    pg_params = pg_cluster["spec"].get("postgresql", {}).get("parameters", {})
    assert_true("ssl" not in pg_params and "wal_level" not in pg_params and "archive_mode" not in pg_params,
                f"CNPG fixed parameters ssl/wal_level/archive_mode must NOT be in spec.postgresql.parameters: {pg_params}")
    assert_true("barmanObjectStore" in pg_cluster["spec"].get("backup", {}),
                "CNPG Cluster must configure barmanObjectStore WAL/PITR backup")
    role_names = {r["name"] for r in pg_cluster["spec"].get("managed", {}).get("roles", [])}
    assert_true(role_names == {"keycloak", "management", "demo_erp", "demo_crm"},
                f"CNPG Cluster roles must be keycloak/management/demo_erp/demo_crm, got {role_names}")

    # 12b. RabbitMQ Cluster Operator
    rmq_docs = load_yaml_docs(os.path.join(deps_dir, "rabbitmq-cluster.yaml"))
    rmq = next((d for d in rmq_docs if d["kind"] == "RabbitmqCluster"), None)
    assert_true(rmq is not None, "Missing RabbitmqCluster in rabbitmq-cluster.yaml")
    assert_true(rmq["spec"]["replicas"] == 3, "RabbitmqCluster replicas must be 3")
    assert_true("default_queue_type = quorum" in rmq["spec"]["rabbitmq"]["additionalConfig"],
                "RabbitmqCluster must set default_queue_type = quorum")
    assert_true("rabbitmq_prometheus" in rmq["spec"]["rabbitmq"]["additionalPlugins"],
                "RabbitmqCluster must enable rabbitmq_prometheus plugin")

    # 12c. Redis Sentinel
    redis_docs = load_yaml_docs(os.path.join(deps_dir, "redis-sentinel.yaml"))
    redis_sts = next((d for d in redis_docs if d["kind"] == "StatefulSet"), None)
    redis_cm = next((d for d in redis_docs if d["kind"] == "ConfigMap"), None)
    assert_true(redis_sts is not None and redis_sts["spec"]["replicas"] == 3, "Redis StatefulSet replicas must be 3")
    assert_true(redis_cm is not None and " 6379 2" in redis_cm["data"]["sentinel.conf"] and redis_cm["data"]["quorum"] == "2",
                "Redis Sentinel must configure quorum=2")
    redis_conf = redis_cm["data"]["redis.conf"]
    assert_true("maxmemory-policy noeviction" in redis_conf,
                f"Redis HA must set maxmemory-policy noeviction to avoid silent revocation key eviction, got:\n{redis_conf}")
    assert_true("allkeys-lru" not in redis_conf,
                "Redis HA must NOT set maxmemory-policy allkeys-lru")
    assert_true(redis_sts["spec"]["template"]["spec"]["securityContext"].get("runAsNonRoot") is True,
                "Redis StatefulSet must enforce runAsNonRoot: true")
    for rc in redis_sts["spec"]["template"]["spec"]["containers"]:
        assert_true(any(e["name"] == "REDIS_PASSWORD" for e in rc.get("env", [])),
                    f"Redis container {rc['name']} must configure REDIS_PASSWORD auth")
        assert_true(rc["securityContext"].get("allowPrivilegeEscalation") is False,
                    f"Redis container {rc['name']} must set allowPrivilegeEscalation: false")

    # 12d. Vault Raft HA
    vault_docs = load_yaml_docs(os.path.join(deps_dir, "vault-ha-raft.yaml"))
    vault_sts = next((d for d in vault_docs if d["kind"] == "StatefulSet"), None)
    vault_cm = next((d for d in vault_docs if d["kind"] == "ConfigMap"), None)
    vault_role = next((d for d in vault_docs if d["kind"] == "Role"), None)
    vault_rb = next((d for d in vault_docs if d["kind"] == "RoleBinding"), None)
    assert_true(vault_sts is not None and vault_sts["spec"]["replicas"] == 3, "Vault StatefulSet replicas must be 3")
    assert_true(vault_role is not None and vault_role["metadata"].get("namespace") == "vault",
                "vault-ha-raft.yaml must define a namespace-scoped Role in namespace vault for service_registration")
    pod_rules = [
        r for r in vault_role.get("rules", [])
        if "" in r.get("apiGroups", []) and "pods" in r.get("resources", [])
    ]
    assert_true(
        any({"get", "list", "watch", "patch", "update"}.issubset(set(r.get("verbs", []))) for r in pod_rules),
        f"Vault Role must grant pods get/list/watch/patch/update for Kubernetes service_registration, got {vault_role.get('rules')}"
    )
    assert_true(vault_rb is not None and vault_rb["metadata"].get("namespace") == "vault",
                "vault-ha-raft.yaml must define a RoleBinding in namespace vault")
    assert_true(
        vault_rb.get("roleRef", {}).get("kind") == "Role"
        and vault_rb.get("roleRef", {}).get("name") == vault_role["metadata"]["name"],
        f"Vault RoleBinding must reference Role/{vault_role['metadata']['name']}, got {vault_rb.get('roleRef')}"
    )
    assert_true(
        any(
            s.get("kind") == "ServiceAccount" and s.get("name") == "vault" and s.get("namespace") == "vault"
            for s in vault_rb.get("subjects", [])
        ),
        f"Vault RoleBinding must bind ServiceAccount/vault in namespace vault, got {vault_rb.get('subjects')}"
    )
    vault_hcl = vault_cm["data"]["vault.hcl"]
    assert_true('storage "raft"' in vault_hcl and "tls_disable        = 0" in vault_hcl,
                "Vault HCL must configure Raft storage with TLS enabled (tls_disable = 0)")
    assert_true(vault_sts["spec"]["template"]["spec"]["securityContext"].get("runAsNonRoot") is True,
                "Vault StatefulSet must enforce runAsNonRoot: true")
    vault_c = vault_sts["spec"]["template"]["spec"]["containers"][0]
    assert_true(vault_c["readinessProbe"]["httpGet"]["path"] == "/v1/sys/health?standbyok=true",
                f"Vault readinessProbe must reject sealed/uninit nodes, got {vault_c['readinessProbe']}")
    assert_true(vault_c["livenessProbe"]["httpGet"]["path"] == "/v1/sys/health?standbyok=true&sealedcode=204&uninitcode=204",
                f"Vault livenessProbe must tolerate sealed/uninit nodes during bootstrap, got {vault_c['livenessProbe']}")
    with open(os.path.join(deps_dir, "vault-ha-raft.yaml"), "r", encoding="utf-8") as f:
        vault_raw = f.read()
    assert_true("auth/kubernetes" in vault_raw, "vault-ha-raft.yaml must document Kubernetes auth mount")

    print("  [PASS] All 4 HA Dependency Manifests (Postgres CNPG 3-node, RabbitMQ 3-node quorum, Redis Sentinel 3-node, Vault Raft 3-node)")


if __name__ == "__main__":
    main()
'@

    [System.IO.File]::WriteAllText($ValidatorPy, $PyScript, [System.Text.UTF8Encoding]::new($false))
    python $ValidatorPy $RenderedFile $K8sDir $AlertsFile
    if ($LASTEXITCODE -ne 0) {
        throw "Programmatic K8s/Helm HA validation failed with exit code $LASTEXITCODE"
    }

    Write-Host ""
    Write-Host "=== ALL PHASE 4 K8S/HELM HA CHECKS PASSED ==="
    exit 0
}
finally {
    if (Test-Path $TempDir) {
        Remove-Item -Recurse -Force $TempDir -ErrorAction SilentlyContinue
    }
}
