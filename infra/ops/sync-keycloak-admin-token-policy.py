#!/usr/bin/env python3
"""
Idempotently syncs Keycloak realms (platform + all tenant realms) for Admin API token isolation
and exact (non-wildcard) OIDC callback URIs (RFC 9700 §2.1 & §4.10.2).

Features:
  1. Ensures custom client scope `sso:admin` with `oidc-audience-mapper` emitting
     `aud = sso-management-admin-api` ONLY in access tokens (`id.token.claim = false`)
     across every non-master realm.
  2. Removes wildcard `*` redirectUris, webOrigins (`+`), and post.logout.redirect.uris (`*`)
     from `admin-portal` (and `tenant-broker` in `platform`), replacing them with exact
     environment-specific callback URLs.
  3. Saves a JSON backup snapshot before applying changes and supports `--rollback-file`
     to restore exact prior client configurations if post-rollout checks fail.
"""

from __future__ import annotations

import argparse
import json
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any


class KeycloakClient:
    def __init__(self, base_url: str, token: str):
        self.base_url = base_url.rstrip("/")
        self.token = token

    def request(self, method: str, path: str, body: Any = None) -> tuple[int, Any]:
        data = json.dumps(body).encode("utf-8") if body is not None else None
        headers = {"Authorization": f"Bearer {self.token}"}
        if data is not None:
            headers["Content-Type"] = "application/json"
        req = urllib.request.Request(f"{self.base_url}{path}", data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                raw = resp.read().decode("utf-8")
                return resp.status, (json.loads(raw) if raw.strip() else None)
        except urllib.error.HTTPError as exc:
            err_body = exc.read().decode("utf-8", errors="replace")
            raise RuntimeError(f"Keycloak {method} {path} failed (HTTP {exc.code}): {err_body}") from exc

    def get(self, path: str) -> Any:
        _, payload = self.request("GET", path)
        return payload

    def post(self, path: str, body: Any) -> Any:
        _, payload = self.request("POST", path, body)
        return payload

    def put(self, path: str, body: Any) -> Any:
        _, payload = self.request("PUT", path, body)
        return payload


def acquire_master_token(kc_base: str, username: str, password: str) -> str:
    data = urllib.parse.urlencode(
        {
            "grant_type": "password",
            "client_id": "admin-cli",
            "username": username,
            "password": password,
        }
    ).encode("utf-8")
    req = urllib.request.Request(
        f"{kc_base.rstrip('/')}/realms/master/protocol/openid-connect/token",
        data=data,
        headers={"Content-Type": "application/x-www-form-urlencoded"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))["access_token"]


def ensure_admin_scope(
    kc: KeycloakClient,
    realm: str,
    scope_name: str,
    audience: str,
    apply_changes: bool,
) -> dict[str, Any]:
    scopes = kc.get(f"/admin/realms/{realm}/client-scopes")
    scope_obj = next((s for s in scopes if s.get("name") == scope_name), None)
    actions: list[str] = []

    if scope_obj is None:
        actions.append(f"create_scope:{scope_name}")
        if apply_changes:
            kc.post(
                f"/admin/realms/{realm}/client-scopes",
                {
                    "name": scope_name,
                    "description": "Dedicated scope granting access to Enterprise SSO Admin Management API",
                    "protocol": "openid-connect",
                    "attributes": {
                        "include.in.token.scope": "true",
                        "display.on.consent.screen": "false",
                    },
                },
            )
            scopes = kc.get(f"/admin/realms/{realm}/client-scopes")
            scope_obj = next((s for s in scopes if s.get("name") == scope_name), None)

    mapper_name = "sso-management-admin-api-audience"
    desired_mapper = {
        "name": mapper_name,
        "protocol": "openid-connect",
        "protocolMapper": "oidc-audience-mapper",
        "consentRequired": False,
        "config": {
            "included.custom.audience": audience,
            "id.token.claim": "false",
            "access.token.claim": "true",
            "userinfo.token.claim": "false",
        },
    }

    if scope_obj is not None:
        scope_id = scope_obj["id"]
        mappers = kc.get(f"/admin/realms/{realm}/client-scopes/{scope_id}/protocol-mappers/models")
        existing_mapper = next((m for m in mappers if m.get("name") == mapper_name), None)
        if existing_mapper is None:
            actions.append(f"create_audience_mapper:{audience}")
            if apply_changes:
                kc.post(
                    f"/admin/realms/{realm}/client-scopes/{scope_id}/protocol-mappers/models",
                    desired_mapper,
                )
        elif existing_mapper.get("config", {}) != desired_mapper["config"]:
            actions.append(f"update_audience_mapper:{audience}")
            if apply_changes:
                updated = dict(existing_mapper)
                updated["config"] = desired_mapper["config"]
                kc.put(
                    f"/admin/realms/{realm}/client-scopes/{scope_id}/protocol-mappers/models/{existing_mapper['id']}",
                    updated,
                )
    else:
        actions.append(f"create_audience_mapper:{audience} (pending scope creation)")

    return {"realm": realm, "scope": scope_name, "audience": audience, "actions": actions}


def tighten_admin_portal_client(
    kc: KeycloakClient,
    realm: str,
    portal_origins: list[str],
    apply_changes: bool,
    backup_records: list[dict[str, Any]],
) -> dict[str, Any]:
    clients = kc.get(f"/admin/realms/{realm}/clients?clientId=admin-portal")
    if not clients:
        return {"realm": realm, "clientId": "admin-portal", "status": "not_found"}
    client = clients[0]
    backup_records.append({"realm": realm, "clientId": "admin-portal", "id": client["id"], "snapshot": client})

    desired_redirects = [f"{origin}/login/oauth2/code/{realm}" for origin in portal_origins]
    desired_origins = list(portal_origins)
    desired_post_logout = "##".join(
        uri for origin in portal_origins for uri in (f"{origin}/?logged_out=1", f"{origin}/")
    )

    updated = json.loads(json.dumps(client))
    updated["baseUrl"] = portal_origins[0]
    updated["redirectUris"] = desired_redirects
    updated["webOrigins"] = desired_origins
    attrs = dict(updated.get("attributes") or {})
    attrs["pkce.code.challenge.method"] = "S256"
    attrs["post.logout.redirect.uris"] = desired_post_logout
    updated["attributes"] = attrs

    changed = (
        client.get("redirectUris") != desired_redirects
        or client.get("webOrigins") != desired_origins
        or (client.get("attributes") or {}).get("post.logout.redirect.uris") != desired_post_logout
        or client.get("baseUrl") != portal_origins[0]
    )
    if changed and apply_changes:
        kc.put(f"/admin/realms/{realm}/clients/{client['id']}", updated)

    return {
        "realm": realm,
        "clientId": "admin-portal",
        "changed": changed,
        "beforeRedirectUris": client.get("redirectUris"),
        "afterRedirectUris": desired_redirects,
        "afterPostLogout": desired_post_logout,
    }


def tighten_tenant_broker_client(
    kc: KeycloakClient,
    kc_public_origin: str,
    tenant_realms: list[str],
    apply_changes: bool,
    backup_records: list[dict[str, Any]],
) -> dict[str, Any] | None:
    clients = kc.get("/admin/realms/platform/clients?clientId=tenant-broker")
    if not clients:
        return None
    client = clients[0]
    backup_records.append({"realm": "platform", "clientId": "tenant-broker", "id": client["id"], "snapshot": client})

    desired_redirects = [
        f"{kc_public_origin}/realms/{slug}/broker/platform-sso/endpoint" for slug in sorted(tenant_realms)
    ]
    desired_post_logout = "##".join(
        f"{kc_public_origin}/realms/{slug}/broker/platform-sso/endpoint/logout_response"
        for slug in sorted(tenant_realms)
    )

    updated = json.loads(json.dumps(client))
    updated["redirectUris"] = desired_redirects
    updated["webOrigins"] = [kc_public_origin]
    attrs = dict(updated.get("attributes") or {})
    if desired_post_logout:
        attrs["post.logout.redirect.uris"] = desired_post_logout
    updated["attributes"] = attrs

    changed = (
        client.get("redirectUris") != desired_redirects
        or client.get("webOrigins") != [kc_public_origin]
        or (client.get("attributes") or {}).get("post.logout.redirect.uris") != desired_post_logout
    )
    if changed and apply_changes:
        kc.put(f"/admin/realms/platform/clients/{client['id']}", updated)

    return {
        "realm": "platform",
        "clientId": "tenant-broker",
        "changed": changed,
        "beforeRedirectUris": client.get("redirectUris"),
        "afterRedirectUris": desired_redirects,
        "afterPostLogout": desired_post_logout,
    }


def rollback(kc: KeycloakClient, rollback_file: Path) -> None:
    payload = json.loads(rollback_file.read_text(encoding="utf-8"))
    for item in payload.get("clients", []):
        realm = item["realm"]
        cid = item["id"]
        kc.put(f"/admin/realms/{realm}/clients/{cid}", item["snapshot"])
        print(f"[ROLLBACK] Restored client {item['clientId']} in realm '{realm}'")


def main() -> int:
    parser = argparse.ArgumentParser(description="Sync Keycloak admin token scopes and exact callback URIs")
    parser.add_argument("--kc-url", default="http://127.0.0.1:8080")
    parser.add_argument("--kc-user", required=True)
    parser.add_argument("--kc-pass", required=True)
    parser.add_argument(
        "--portal-origin",
        action="append",
        dest="portal_origins",
        help="Exact portal origin(s) allowed for callbacks, e.g. https://sso.qtsgroup.vn (no trailing slash, no *)",
    )
    parser.add_argument("--kc-public-origin", default="https://sso.qtsgroup.vn")
    parser.add_argument("--admin-scope", default="sso:admin")
    parser.add_argument("--admin-audience", default="sso-management-admin-api")
    parser.add_argument("--apply", action="store_true", help="Apply changes (default is dry-run)")
    parser.add_argument("--backup-file", type=Path, help="Write pre-change client snapshots to this JSON file")
    parser.add_argument("--rollback-file", type=Path, help="Restore clients from a previous backup JSON file")
    args = parser.parse_args()

    token = acquire_master_token(args.kc_url, args.kc_user, args.kc_pass)
    kc = KeycloakClient(args.kc_url, token)

    if args.rollback_file:
        rollback(kc, args.rollback_file)
        return 0

    origins = [o.rstrip("/") for o in (args.portal_origins or ["https://sso.qtsgroup.vn"])]
    for origin in origins:
        if "*" in origin or not (origin.startswith("https://") or origin.startswith("http://")):
            raise ValueError(f"Invalid portal origin (must be exact http/https without wildcards): {origin}")

    realms = [r["realm"] for r in kc.get("/admin/realms") if r.get("realm") != "master"]
    tenant_realms = [r for r in realms if r != "platform"]

    backup_records: list[dict[str, Any]] = []
    report: dict[str, Any] = {"mode": "APPLY" if args.apply else "DRY_RUN", "scopes": [], "clients": []}

    # Snapshot all target clients BEFORE applying any mutation so --rollback-file works even after a partial failure.
    if args.backup_file:
        for realm in realms:
            ap_clients = kc.get(f"/admin/realms/{realm}/clients?clientId=admin-portal")
            if ap_clients:
                client = ap_clients[0]
                backup_records.append(
                    {"realm": realm, "clientId": "admin-portal", "id": client["id"], "snapshot": client}
                )
        broker_clients = kc.get("/admin/realms/platform/clients?clientId=tenant-broker")
        if broker_clients:
            client = broker_clients[0]
            backup_records.append(
                {"realm": "platform", "clientId": "tenant-broker", "id": client["id"], "snapshot": client}
            )
        args.backup_file.parent.mkdir(parents=True, exist_ok=True)
        args.backup_file.write_text(json.dumps({"clients": backup_records}, indent=2), encoding="utf-8")
        report["backupFile"] = str(args.backup_file)

    discard_records: list[dict[str, Any]] = []
    for realm in realms:
        report["scopes"].append(
            ensure_admin_scope(kc, realm, args.admin_scope, args.admin_audience, args.apply)
        )
        report["clients"].append(
            tighten_admin_portal_client(kc, realm, origins, args.apply, discard_records)
        )

    broker_res = tighten_tenant_broker_client(
        kc, args.kc_public_origin.rstrip("/"), tenant_realms, args.apply, discard_records
    )
    if broker_res is not None:
        report["clients"].append(broker_res)

    print(json.dumps(report, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
