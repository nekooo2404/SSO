param(
    [ValidateSet("smoke", "full")]
    [string]$LoadProfile = "smoke"
)

$ErrorActionPreference = "Stop"

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$dockerDir = (Resolve-Path (Join-Path $scriptDir "..")).Path
$infraDir = (Resolve-Path (Join-Path $dockerDir "..")).Path
$repoRoot = (Resolve-Path (Join-Path $infraDir "..")).Path

$obsDir = Join-Path $infraDir "observability"
$alertsFile = Join-Path $obsDir "prometheus-alerts.yaml"
$promConfigFile = Join-Path $obsDir "prometheus.yml"
$dashboardFile = Join-Path $obsDir "grafana-dashboard-sso.json"
$runbooksDir = Join-Path $repoRoot "docs\runbooks"

$expectedRunbooks = @(
    "01-key-rotation.md",
    "02-dlq-and-outbox-recovery.md",
    "03-ha-failover-and-pitr.md",
    "04-security-incident-response.md"
)

$gateResults = New-Object System.Collections.Generic.List[object]
$overallFailed = $false

function Invoke-MasterGate {
    param(
        [int]$Index,
        [string]$Name,
        [scriptblock]$Action
    )
    Write-Host ""
    Write-Host "================================================================================" -ForegroundColor Cyan
    Write-Host ("[GATE {0}/7] {1}" -f $Index, $Name) -ForegroundColor Cyan
    Write-Host "================================================================================" -ForegroundColor Cyan

    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    try {
        $detail = & $Action
        $sw.Stop()
        $elapsed = "{0:N1}s" -f $sw.Elapsed.TotalSeconds
        $detailText = if ($null -ne $detail -and -not [string]::IsNullOrWhiteSpace(([string]$detail))) {
            ([string]$detail).Trim()
        } else {
            "OK"
        }
        $script:gateResults.Add([pscustomobject]@{
            Gate     = "Gate $Index"
            Name     = $Name
            Status   = "PASS"
            Duration = $elapsed
            Details  = $detailText
        })
        Write-Host ("[PASS] Gate {0}: {1} ({2})" -f $Index, $Name, $elapsed) -ForegroundColor Green
    } catch {
        $sw.Stop()
        $elapsed = "{0:N1}s" -f $sw.Elapsed.TotalSeconds
        $errMsg = $_.Exception.Message
        $script:gateResults.Add([pscustomobject]@{
            Gate     = "Gate $Index"
            Name     = $Name
            Status   = "FAIL"
            Duration = $elapsed
            Details  = $errMsg
        })
        Write-Host ("[FAIL] Gate {0}: {1} ({2}) - {3}" -f $Index, $Name, $elapsed, $errMsg) -ForegroundColor Red
        $script:overallFailed = $true
        throw
    }
}

function Invoke-CheckedCommand {
    param(
        [string]$Label,
        [scriptblock]$Command
    )
    Write-Host "[RUN] $Label"
    & $Command | Out-Host
    if ($LASTEXITCODE -ne 0) {
        throw "$Label failed with exit code $LASTEXITCODE"
    }
}

Write-Host "================================================================================"
Write-Host "  Enterprise SSO Platform - Master Phase 4 Acceptance Gate (verify-phase4.ps1)"
Write-Host "  Repository : $repoRoot"
Write-Host "  LoadProfile: $LoadProfile"
Write-Host "================================================================================"

try {
    # ------------------------------------------------------------------
    # GATE 1: Runbook Completeness & 14-Alert Dynamic Cross-Reference
    # ------------------------------------------------------------------
    Invoke-MasterGate -Index 1 -Name "Runbook Completeness & Cross-Reference Check" -Action {
        if (-not (Test-Path $alertsFile)) {
            throw "Missing canonical alerts file: $alertsFile"
        }

        $pyCheck = @'
import os
import sys
import yaml

alerts_path = sys.argv[1]
runbooks_dir = sys.argv[2]
expected_files = sys.argv[3:]

with open(alerts_path, "r", encoding="utf-8") as f:
    alerts_doc = yaml.safe_load(f)

alert_names = [
    rule["alert"]
    for group in alerts_doc.get("groups", [])
    for rule in group.get("rules", [])
]
if len(alert_names) != 14:
    raise SystemExit(f"Expected exactly 14 alerts in {alerts_path}, found {len(alert_names)}: {alert_names}")

combined_text = []
for fname in expected_files:
    fpath = os.path.join(runbooks_dir, fname)
    if not os.path.isfile(fpath):
        raise SystemExit(f"Missing required runbook: {fpath}")
    with open(fpath, "r", encoding="utf-8") as rf:
        content = rf.read()
    if len(content.strip()) < 500:
        raise SystemExit(f"Runbook appears empty or incomplete (<500 chars): {fpath}")
    combined_text.append(content)
    print(f"  [PASS] {fname} ({len(content)} chars)")

all_text = "\n".join(combined_text)
missing_alerts = [a for a in alert_names if a not in all_text]
if missing_alerts:
    raise SystemExit(f"Runbooks missing alert references: {missing_alerts}")

required_metrics = [
    "sso_outbox_pending_count",
    "sso_outbox_dlq_count",
    "sso_delivery_pending_count",
    "sso_delivery_max_lag_seconds",
    "sso_hrm_bulk_throttled_total",
    "sso_probe_ssrf_blocked_total",
    "sso_jwt_rejected_total",
    "sso_bcl_received_total",
]
missing_metrics = [m for m in required_metrics if m not in all_text]
if missing_metrics:
    raise SystemExit(f"Runbooks missing exact metric references: {missing_metrics}")

required_artifacts = [
    "sso.lifecycle.exchange",
    "sso.lifecycle.dlq",
    "sso.ack.queue",
    "/api/v1/hrm/identity-events",
    "/actuator/prometheus",
    ":9000/metrics",
    "verify-phase4-security.ps1",
    "verify-phase4-load-failover.ps1",
    "verify-helm-ha.ps1",
]
missing_artifacts = [x for x in required_artifacts if x not in all_text]
if missing_artifacts:
    raise SystemExit(f"Runbooks missing required endpoint/queue/script references: {missing_artifacts}")

# Proposal v2.3 hard invariants check
with open(os.path.join(runbooks_dir, "03-ha-failover-and-pitr.md"), "r", encoding="utf-8") as f3:
    rb3 = f3.read().lower()
if "active-active multi-site dr" not in rb3 or ("out of scope" not in rb3 and "ngoài phạm vi" not in rb3):
    raise SystemExit("03-ha-failover-and-pitr.md must document Active-Active Multi-Site DR is out of scope")

with open(os.path.join(runbooks_dir, "04-security-incident-response.md"), "r", encoding="utf-8") as f4:
    rb4 = f4.read().lower()
if "break-glass" not in rb4 or "vault" not in rb4 or ("rotate" not in rb4 and "xoay" not in rb4):
    raise SystemExit("04-security-incident-response.md must document Vault break-glass storage & mandatory rotation")

print(f"  [PASS] All {len(alert_names)}/14 alerts, {len(required_metrics)} metrics, endpoints/queues/scripts & v2.3 invariants verified.")
'@

        $tmpPy = Join-Path ([System.IO.Path]::GetTempPath()) ("verify-runbooks-" + [guid]::NewGuid().ToString("N") + ".py")
        try {
            [System.IO.File]::WriteAllText($tmpPy, $pyCheck, [System.Text.UTF8Encoding]::new($false))
            Invoke-CheckedCommand -Label "Runbook & 14-alert cross-reference validation" -Command {
                & python $tmpPy $alertsFile $runbooksDir @expectedRunbooks
            }
        } finally {
            if (Test-Path $tmpPy) { Remove-Item $tmpPy -Force -ErrorAction SilentlyContinue }
        }
        return "4 runbooks, 14/14 alerts, 8/8 metrics, v2.3 invariants verified"
    }

    # ------------------------------------------------------------------
    # GATE 2: Observability Rules & Dashboard Validation (Docker promtool)
    # ------------------------------------------------------------------
    Invoke-MasterGate -Index 2 -Name "Observability Rules & Dashboard Validation" -Action {
        Invoke-CheckedCommand -Label "promtool check rules (prom/prometheus:v2.55.1)" -Command {
            $rulesOut = & docker run --rm --entrypoint promtool -v "${obsDir}:/etc/prometheus:ro" prom/prometheus:v2.55.1 check rules /etc/prometheus/prometheus-alerts.yaml
            $rulesText = ($rulesOut | Out-String)
            Write-Host $rulesText.TrimEnd()
            if ($LASTEXITCODE -eq 0 -and $rulesText -notmatch '14 rules found') {
                throw "Expected '14 rules found' from promtool check rules"
            }
        }

        Invoke-CheckedCommand -Label "promtool check config (prom/prometheus:v2.55.1)" -Command {
            & docker run --rm --entrypoint promtool -v "${obsDir}:/etc/prometheus:ro" prom/prometheus:v2.55.1 check config /etc/prometheus/prometheus.yml
        }

        Invoke-CheckedCommand -Label "python -m json.tool grafana-dashboard-sso.json" -Command {
            & python -m json.tool $dashboardFile | Out-Null
        }

        return "promtool check rules (14 rules), check config, grafana-dashboard-sso.json valid"
    }

    # ------------------------------------------------------------------
    # GATE 3: Kubernetes / Helm 3-Node HA Gate
    # ------------------------------------------------------------------
    Invoke-MasterGate -Index 3 -Name "Kubernetes / Helm 3-Node HA Gate" -Action {
        $helmScript = Join-Path $infraDir "k8s\tests\verify-helm-ha.ps1"
        Invoke-CheckedCommand -Label "verify-helm-ha.ps1" -Command {
            & powershell -ExecutionPolicy Bypass -File $helmScript
        }
        return "helm lint --strict (default + prod-ha), template & PyYAML invariants passed"
    }

    # ------------------------------------------------------------------
    # GATE 4: Java & Frontend Unit / Adversarial / Stress Suites
    # ------------------------------------------------------------------
    Invoke-MasterGate -Index 4 -Name "Java & Frontend Unit / Adversarial / Stress Suites" -Action {
        Push-Location $repoRoot
        try {
            Invoke-CheckedCommand -Label ".\mvnw.cmd test" -Command {
                & .\mvnw.cmd test
            }
            Invoke-CheckedCommand -Label "npm --prefix frontend/keycloak-theme test" -Command {
                & npm --prefix frontend/keycloak-theme test
            }
            Invoke-CheckedCommand -Label "npm --prefix frontend/admin-portal test" -Command {
                & npm --prefix frontend/admin-portal test
            }
        } finally {
            Pop-Location
        }
        return "Maven multi-module + keycloak-theme + admin-portal tests passed"
    }

    # ------------------------------------------------------------------
    # GATE 5: Live Security & Attack Penetration Gate (A1-A5)
    # ------------------------------------------------------------------
    Invoke-MasterGate -Index 5 -Name "Live Security & Attack Penetration Gate (A1-A5)" -Action {
        $secScript = Join-Path $scriptDir "verify-phase4-security.ps1"
        Invoke-CheckedCommand -Label "verify-phase4-security.ps1" -Command {
            & powershell -ExecutionPolicy Bypass -File $secScript
        }
        return "A1-A5 live penetration & hardening checks passed (clean DLQ/state)"
    }

    # ------------------------------------------------------------------
    # GATE 6: Live Overload (L1-L4) & Chaos/Failover (F1-F4) Gate
    # ------------------------------------------------------------------
    Invoke-MasterGate -Index 6 -Name "Live Overload (L1-L4) & Chaos/Failover (F1-F4) Gate" -Action {
        $lfScript = Join-Path $scriptDir "verify-phase4-load-failover.ps1"
        Invoke-CheckedCommand -Label "verify-phase4-load-failover.ps1 -Profile $LoadProfile" -Command {
            & powershell -ExecutionPolicy Bypass -File $lfScript -Profile $LoadProfile
        }
        return "L1-L4 k6 ($LoadProfile) & F1-F4 chaos/failover drills passed"
    }

    # ------------------------------------------------------------------
    # GATE 7: Full Phase 1-3 Regression Gates
    # ------------------------------------------------------------------
    Invoke-MasterGate -Index 7 -Name "Full Phase 1-3 Regression Gates" -Action {
        foreach ($p in @("verify-phase1.ps1", "verify-phase2.ps1", "verify-phase3.ps1")) {
            $pScript = Join-Path $scriptDir $p
            Invoke-CheckedCommand -Label $p -Command {
                & powershell -ExecutionPolicy Bypass -File $pScript
            }
        }
        return "verify-phase1.ps1, verify-phase2.ps1, verify-phase3.ps1 all passed"
    }
} catch {
    $overallFailed = $true
} finally {
    Write-Host ""
    Write-Host "================================================================================" -ForegroundColor White
    Write-Host "  PHASE 4 MASTER ACCEPTANCE SCORECARD" -ForegroundColor White
    Write-Host "================================================================================" -ForegroundColor White
    $gateResults | Format-Table -AutoSize -Property Gate, Status, Duration, Name, Details
}

if ($overallFailed -or $gateResults.Count -ne 7 -or (@($gateResults | Where-Object { $_.Status -ne "PASS" }).Count -gt 0)) {
    Write-Host "=== PHASE 4 MASTER ACCEPTANCE GATE FAILED ===" -ForegroundColor Red
    exit 1
}

Write-Host "=== ALL PHASE 4 HARDENING, SECURITY, LOAD, FAILOVER & REGRESSION CHECKS PASSED ===" -ForegroundColor Green
exit 0
