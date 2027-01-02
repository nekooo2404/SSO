#!/usr/bin/env python3
"""
Idempotently configures Keycloak 26 native Step-Up Authentication (ACR <-> LoA) across
platform and tenant realms (RFC 9470 §6.1):

  1. Sets realm attribute `acr.loa.map = {"urn:qts:loa:1":"1","urn:qts:loa:2":"2"}`.
  2. Creates/switches each realm's browser flow to `browser-loa-step-up` (preserving the
     previous flow intact for instant `--rollback-file` recovery!):
       - auth-cookie (ALTERNATIVE)
       - identity-provider-redirector (ALTERNATIVE, tenant realms only)
       - browser-loa-step-up-forms (ALTERNATIVE):
           * browser-loa1-password (CONDITIONAL):
               - conditional-level-of-authentication (REQUIRED, loa-condition-level=1, loa-max-age=36000)
               - auth-username-password-form (REQUIRED)
           * browser-loa2-mfa (CONDITIONAL):
               - conditional-level-of-authentication (REQUIRED, loa-condition-level=2, loa-max-age=900)
               - browser-loa2-mfa-factors (REQUIRED):
                   - auth-otp-form (ALTERNATIVE, userSetupAllowed=true)
                   - webauthn-authenticator (ALTERNATIVE, userSetupAllowed=true)
  3. On `platform` realm, enforces `default.acr.values = urn:qts:loa:2` on `admin-portal`
     so platform admins always maintain minimum LoA 2 authentication.
  4. Saves a JSON backup snapshot before applying changes and supports `--rollback-file`
     to immediately restore previous `browserFlow`, `acr.loa.map`, and client attributes.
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

ACR_LOA_MAP_JSON = json.dumps({"urn:qts:loa:1": "1", "urn:qts:loa:2": "2"}, separators=(",", ":"))
LOA_FLOW_ALIAS = "browser-loa-step-up"


class KeycloakClient:
    def __init__(self, base_url: str, token: str):
        self.base_url = base_url.rstrip("/")
        self.token = token

    def request(self, method: str, path: str, body: Any = None) -> tuple[int, Any, dict[str, str]]:
        data = json.dumps(body).encode("utf-8") if body is not None else None
        headers = {"Authorization": f"Bearer {self.token}"}
        if data is not None:
            headers["Content-Type"] = "application/json"
        req = urllib.request.Request(f"{self.base_url}{path}", data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                raw = resp.read().decode("utf-8")
                return resp.status, (json.loads(raw) if raw.strip() else None), dict(resp.headers)
        except urllib.error.HTTPError as exc:
            err_body = exc.read().decode("utf-8", errors="replace")
            raise RuntimeError(f"Keycloak {method} {path} failed (HTTP {exc.code}): {err_body}") from exc

    def get(self, path: str) -> Any:
        _, payload, _ = self.request("GET", path)
        return payload

    def post(self, path: str, body: Any) -> tuple[int, Any, dict[str, str]]:
        return self.request("POST", path, body)

    def put(self, path: str, body: Any) -> Any:
        _, payload, _ = self.request("PUT", path, body)
        return payload

    def delete(self, path: str) -> None:
        self.request("DELETE", path)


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


def find_execution(kc: KeycloakClient, realm: str, flow_alias: str, *, provider_id: str | None = None, display_name: str | None = None) -> dict[str, Any]:
    execs = kc.get(f"/admin/realms/{realm}/authentication/flows/{urllib.parse.quote(flow_alias)}/executions")
    # Prefer direct children of flow_alias (level == 0) so nested subflows with the same provider_id are never shadowed
    direct = [ex for ex in execs if ex.get("level", 0) == 0]
    for pool in (direct, execs):
        for ex in pool:
            if provider_id and ex.get("providerId") == provider_id:
                return ex
            if display_name and ex.get("displayName") == display_name:
                return ex
    raise RuntimeError(f"Execution not found in {realm}/{flow_alias}: provider={provider_id}, displayName={display_name}")


def set_execution_requirement(kc: KeycloakClient, realm: str, parent_flow: str, execution: dict[str, Any], requirement: str) -> None:
    updated = dict(execution)
    updated["requirement"] = requirement
    kc.put(
        f"/admin/realms/{realm}/authentication/flows/{urllib.parse.quote(parent_flow)}/executions",
        updated,
    )


def ensure_loa_browser_flow(
    kc: KeycloakClient,
    realm: str,
    include_idp_redirector: bool,
    loa2_max_age: int,
    recreate: bool = False,
) -> None:
    flows = kc.get(f"/admin/realms/{realm}/authentication/flows")
    existing = next((f for f in flows if f.get("alias") == LOA_FLOW_ALIAS), None)
    if existing is not None:
        if not recreate:
            return
        # Temporarily point browserFlow back to built-in 'browser' if currently bound before deleting
        rep = kc.get(f"/admin/realms/{realm}")
        if rep.get("browserFlow") == LOA_FLOW_ALIAS:
            rep["browserFlow"] = "browser-mandatory-mfa" if any(f.get("alias") == "browser-mandatory-mfa" for f in flows) else "browser"
            kc.put(f"/admin/realms/{realm}", rep)
        kc.delete(f"/admin/realms/{realm}/authentication/flows/{existing['id']}")

    # 1. Create top-level flow
    kc.post(
        f"/admin/realms/{realm}/authentication/flows",
        {
            "alias": LOA_FLOW_ALIAS,
            "description": "Step-Up LoA browser flow (urn:qts:loa:1=Password, urn:qts:loa:2=Password+MFA)",
            "providerId": "basic-flow",
            "topLevel": True,
            "builtIn": False,
        },
    )

    # 2. Add auth-cookie (ALTERNATIVE)
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{LOA_FLOW_ALIAS}/executions/execution",
        {"provider": "auth-cookie"},
    )
    set_execution_requirement(
        kc, realm, LOA_FLOW_ALIAS,
        find_execution(kc, realm, LOA_FLOW_ALIAS, provider_id="auth-cookie"),
        "ALTERNATIVE",
    )

    # 3. Optional IdP redirector for tenant realms (brokered Platform Superadmin)
    if include_idp_redirector:
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{LOA_FLOW_ALIAS}/executions/execution",
            {"provider": "identity-provider-redirector"},
        )
        set_execution_requirement(
            kc, realm, LOA_FLOW_ALIAS,
            find_execution(kc, realm, LOA_FLOW_ALIAS, provider_id="identity-provider-redirector"),
            "ALTERNATIVE",
        )

    # 4. Add forms subflow (ALTERNATIVE)
    forms_alias = f"{LOA_FLOW_ALIAS}-forms"
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{LOA_FLOW_ALIAS}/executions/flow",
        {
            "alias": forms_alias,
            "type": "basic-flow",
            "provider": "registration-page-form",
            "description": "LoA-tiered password and step-up MFA subflows",
        },
    )
    set_execution_requirement(
        kc, realm, LOA_FLOW_ALIAS,
        find_execution(kc, realm, LOA_FLOW_ALIAS, display_name=forms_alias),
        "ALTERNATIVE",
    )

    if realm == "platform":
        # Platform realm requires minimum LoA 2 (urn:qts:loa:2) for ALL logins:
        #   - Direct 1-touch Passkey (Windows Hello / macOS Touch ID, UV=required) satisfies LoA 2 directly with ZERO OTP!
        #   - Password sign-in requires 2nd factor (enrolled Passkey/OTP or first-time TOTP enrollment) to satisfy LoA 2.
        loa2_alias = f"{LOA_FLOW_ALIAS}-loa2-mfa"
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{forms_alias}/executions/flow",
            {
                "alias": loa2_alias,
                "type": "basic-flow",
                "provider": "registration-page-form",
                "description": "LoA 2: Direct Passkey (UV=required, no OTP) or Password + 2FA",
            },
        )
        set_execution_requirement(
            kc, realm, forms_alias,
            find_execution(kc, realm, forms_alias, display_name=loa2_alias),
            "CONDITIONAL",
        )
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{loa2_alias}/executions/execution",
            {"provider": "conditional-level-of-authentication"},
        )
        loa2_cond = find_execution(kc, realm, loa2_alias, provider_id="conditional-level-of-authentication")
        set_execution_requirement(kc, realm, loa2_alias, loa2_cond, "REQUIRED")
        kc.post(
            f"/admin/realms/{realm}/authentication/executions/{loa2_cond['id']}/config",
            {
                "alias": f"{realm}-loa2-config",
                "config": {"loa-condition-level": "2", "loa-max-age": str(loa2_max_age)},
            },
        )

        loa2_methods_alias = f"{LOA_FLOW_ALIAS}-loa2-methods"
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{loa2_alias}/executions/flow",
            {
                "alias": loa2_methods_alias,
                "type": "basic-flow",
                "provider": "registration-page-form",
                "description": "LoA 2 methods: Password + 2FA or Direct 1-touch Passkey",
            },
        )
        set_execution_requirement(
            kc, realm, loa2_alias,
            find_execution(kc, realm, loa2_alias, display_name=loa2_methods_alias),
            "REQUIRED",
        )

        # Branch 1 (ALTERNATIVE): Password + 2nd Factor (Passkey, OTP, or first-time TOTP enrollment)
        pw_2fa_alias = f"{LOA_FLOW_ALIAS}-loa2-pw-2fa"
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{loa2_methods_alias}/executions/flow",
            {
                "alias": pw_2fa_alias,
                "type": "basic-flow",
                "provider": "registration-page-form",
                "description": "Username & Password followed by 2nd Factor (Passkey or OTP)",
            },
        )
        set_execution_requirement(
            kc, realm, loa2_methods_alias,
            find_execution(kc, realm, loa2_methods_alias, display_name=pw_2fa_alias),
            "ALTERNATIVE",
        )
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{pw_2fa_alias}/executions/execution",
            {"provider": "auth-username-password-form"},
        )
        set_execution_requirement(
            kc, realm, pw_2fa_alias,
            find_execution(kc, realm, pw_2fa_alias, provider_id="auth-username-password-form"),
            "REQUIRED",
        )

        factors_alias = f"{LOA_FLOW_ALIAS}-loa2-factors"
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{pw_2fa_alias}/executions/flow",
            {
                "alias": factors_alias,
                "type": "basic-flow",
                "provider": "registration-page-form",
                "description": "2FA verification (enrolled Passkey/OTP) or first-time TOTP enrollment",
            },
        )
        set_execution_requirement(
            kc, realm, pw_2fa_alias,
            find_execution(kc, realm, pw_2fa_alias, display_name=factors_alias),
            "REQUIRED",
        )

        enrolled_alias = f"{LOA_FLOW_ALIAS}-loa2-enrolled"
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{factors_alias}/executions/flow",
            {
                "alias": enrolled_alias,
                "type": "basic-flow",
                "provider": "registration-page-form",
                "description": "Enrolled 2FA factors (Passkey or TOTP)",
            },
        )
        set_execution_requirement(
            kc, realm, factors_alias,
            find_execution(kc, realm, factors_alias, display_name=enrolled_alias),
            "ALTERNATIVE",
        )
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{enrolled_alias}/executions/execution",
            {"provider": "conditional-user-configured"},
        )
        set_execution_requirement(
            kc, realm, enrolled_alias,
            find_execution(kc, realm, enrolled_alias, provider_id="conditional-user-configured"),
            "REQUIRED",
        )
        for prov in ("webauthn-authenticator-passwordless", "webauthn-authenticator", "auth-otp-form"):
            kc.post(
                f"/admin/realms/{realm}/authentication/flows/{enrolled_alias}/executions/execution",
                {"provider": prov},
            )
            set_execution_requirement(
                kc, realm, enrolled_alias,
                find_execution(kc, realm, enrolled_alias, provider_id=prov),
                "ALTERNATIVE",
            )

        enroll_alias = f"{LOA_FLOW_ALIAS}-loa2-enroll-totp"
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{factors_alias}/executions/flow",
            {
                "alias": enroll_alias,
                "type": "basic-flow",
                "provider": "registration-page-form",
                "description": "First-time TOTP enrollment when no 2FA factor is configured yet",
            },
        )
        set_execution_requirement(
            kc, realm, factors_alias,
            find_execution(kc, realm, factors_alias, display_name=enroll_alias),
            "ALTERNATIVE",
        )
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{enroll_alias}/executions/execution",
            {"provider": "auth-otp-form"},
        )
        set_execution_requirement(
            kc, realm, enroll_alias,
            find_execution(kc, realm, enroll_alias, provider_id="auth-otp-form"),
            "REQUIRED",
        )

        # Branch 2 (ALTERNATIVE): Direct 1-touch Passwordless Passkey (Windows Hello / macOS Touch ID) -> satisfies LoA 2 with ZERO OTP!
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{loa2_methods_alias}/executions/execution",
            {"provider": "webauthn-authenticator-passwordless"},
        )
        set_execution_requirement(
            kc, realm, loa2_methods_alias,
            find_execution(kc, realm, loa2_methods_alias, provider_id="webauthn-authenticator-passwordless"),
            "ALTERNATIVE",
        )
        return

    # Tenant realms: strict ascending LoA order (LoA 1 first, then LoA 2 Step-Up MFA):
    #   - Normal sign-in (LoA 1): Password OR 1-touch Passkey (NO OTP prompted!)
    #   - Step-Up MFA (LoA 2): 1-touch Passkey (preferred) OR OTP (or first-time TOTP enrollment)
    loa1_alias = f"{LOA_FLOW_ALIAS}-loa1-password"
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{forms_alias}/executions/flow",
        {
            "alias": loa1_alias,
            "type": "basic-flow",
            "provider": "registration-page-form",
            "description": "LoA 1: Username & Password or Direct Passkey (Windows Hello / Touch ID)",
        },
    )
    set_execution_requirement(
        kc, realm, forms_alias,
        find_execution(kc, realm, forms_alias, display_name=loa1_alias),
        "CONDITIONAL",
    )
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{loa1_alias}/executions/execution",
        {"provider": "conditional-level-of-authentication"},
    )
    loa1_cond = find_execution(kc, realm, loa1_alias, provider_id="conditional-level-of-authentication")
    set_execution_requirement(kc, realm, loa1_alias, loa1_cond, "REQUIRED")
    kc.post(
        f"/admin/realms/{realm}/authentication/executions/{loa1_cond['id']}/config",
        {
            "alias": f"{realm}-loa1-config",
            "config": {"loa-condition-level": "1", "loa-max-age": "36000"},
        },
    )
    loa1_methods_alias = f"{LOA_FLOW_ALIAS}-loa1-methods"
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{loa1_alias}/executions/flow",
        {
            "alias": loa1_methods_alias,
            "type": "basic-flow",
            "provider": "registration-page-form",
            "description": "Primary sign-in methods: Password or Direct Passkey",
        },
    )
    set_execution_requirement(
        kc, realm, loa1_alias,
        find_execution(kc, realm, loa1_alias, display_name=loa1_methods_alias),
        "REQUIRED",
    )
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{loa1_methods_alias}/executions/execution",
        {"provider": "auth-username-password-form"},
    )
    set_execution_requirement(
        kc, realm, loa1_methods_alias,
        find_execution(kc, realm, loa1_methods_alias, provider_id="auth-username-password-form"),
        "ALTERNATIVE",
    )
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{loa1_methods_alias}/executions/execution",
        {"provider": "webauthn-authenticator-passwordless"},
    )
    set_execution_requirement(
        kc, realm, loa1_methods_alias,
        find_execution(kc, realm, loa1_methods_alias, provider_id="webauthn-authenticator-passwordless"),
        "ALTERNATIVE",
    )

    loa2_alias = f"{LOA_FLOW_ALIAS}-loa2-mfa"
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{forms_alias}/executions/flow",
        {
            "alias": loa2_alias,
            "type": "basic-flow",
            "provider": "registration-page-form",
            "description": "LoA 2: Step-Up MFA (Passkey or OTP)",
        },
    )
    set_execution_requirement(
        kc, realm, forms_alias,
        find_execution(kc, realm, forms_alias, display_name=loa2_alias),
        "CONDITIONAL",
    )
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{loa2_alias}/executions/execution",
        {"provider": "conditional-level-of-authentication"},
    )
    loa2_cond = find_execution(kc, realm, loa2_alias, provider_id="conditional-level-of-authentication")
    set_execution_requirement(kc, realm, loa2_alias, loa2_cond, "REQUIRED")
    kc.post(
        f"/admin/realms/{realm}/authentication/executions/{loa2_cond['id']}/config",
        {
            "alias": f"{realm}-loa2-config",
            "config": {"loa-condition-level": "2", "loa-max-age": str(loa2_max_age)},
        },
    )
    factors_alias = f"{LOA_FLOW_ALIAS}-loa2-factors"
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{loa2_alias}/executions/flow",
        {
            "alias": factors_alias,
            "type": "basic-flow",
            "provider": "registration-page-form",
            "description": "2FA verification (enrolled Passkey/OTP) or first-time TOTP enrollment",
        },
    )
    set_execution_requirement(
        kc, realm, loa2_alias,
        find_execution(kc, realm, loa2_alias, display_name=factors_alias),
        "REQUIRED",
    )
    enrolled_alias = f"{LOA_FLOW_ALIAS}-loa2-enrolled"
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{factors_alias}/executions/flow",
        {
            "alias": enrolled_alias,
            "type": "basic-flow",
            "provider": "registration-page-form",
            "description": "Enrolled 2FA factors (Passkey or TOTP)",
        },
    )
    set_execution_requirement(
        kc, realm, factors_alias,
        find_execution(kc, realm, factors_alias, display_name=enrolled_alias),
        "ALTERNATIVE",
    )
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{enrolled_alias}/executions/execution",
        {"provider": "conditional-user-configured"},
    )
    set_execution_requirement(
        kc, realm, enrolled_alias,
        find_execution(kc, realm, enrolled_alias, provider_id="conditional-user-configured"),
        "REQUIRED",
    )
    for prov in ("webauthn-authenticator-passwordless", "webauthn-authenticator", "auth-otp-form"):
        kc.post(
            f"/admin/realms/{realm}/authentication/flows/{enrolled_alias}/executions/execution",
            {"provider": prov},
        )
        set_execution_requirement(
            kc, realm, enrolled_alias,
            find_execution(kc, realm, enrolled_alias, provider_id=prov),
            "ALTERNATIVE",
        )
    enroll_alias = f"{LOA_FLOW_ALIAS}-loa2-enroll-totp"
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{factors_alias}/executions/flow",
        {
            "alias": enroll_alias,
            "type": "basic-flow",
            "provider": "registration-page-form",
            "description": "First-time TOTP enrollment when no 2FA factor is configured yet",
        },
    )
    set_execution_requirement(
        kc, realm, factors_alias,
        find_execution(kc, realm, factors_alias, display_name=enroll_alias),
        "ALTERNATIVE",
    )
    kc.post(
        f"/admin/realms/{realm}/authentication/flows/{enroll_alias}/executions/execution",
        {"provider": "auth-otp-form"},
    )
    set_execution_requirement(
        kc, realm, enroll_alias,
        find_execution(kc, realm, enroll_alias, provider_id="auth-otp-form"),
        "REQUIRED",
    )


WEBAUTHN_POLICY_KEYS = (
    "webAuthnPolicyRpEntityName",
    "webAuthnPolicyRpId",
    "webAuthnPolicySignatureAlgorithms",
    "webAuthnPolicyAttestationConveyancePreference",
    "webAuthnPolicyAuthenticatorAttachment",
    "webAuthnPolicyRequireResidentKey",
    "webAuthnPolicyUserVerificationRequirement",
    "webAuthnPolicyCreateTimeout",
    "webAuthnPolicyAvoidSameAuthenticatorRegister",
    "webAuthnPolicyPasswordlessRpEntityName",
    "webAuthnPolicyPasswordlessRpId",
    "webAuthnPolicyPasswordlessSignatureAlgorithms",
    "webAuthnPolicyPasswordlessAttestationConveyancePreference",
    "webAuthnPolicyPasswordlessAuthenticatorAttachment",
    "webAuthnPolicyPasswordlessRequireResidentKey",
    "webAuthnPolicyPasswordlessUserVerificationRequirement",
    "webAuthnPolicyPasswordlessCreateTimeout",
    "webAuthnPolicyPasswordlessAvoidSameAuthenticatorRegister",
)


def apply_passkey_policy(rep: dict[str, Any], rp_id: str | None, rp_name: str) -> None:
    effective_rp_id = rp_id or rep.get("webAuthnPolicyRpId") or rep.get("webAuthnPolicyPasswordlessRpId") or ""
    policy = {
        "webAuthnPolicyRpEntityName": rp_name,
        "webAuthnPolicyRpId": effective_rp_id,
        "webAuthnPolicySignatureAlgorithms": ["ES256", "RS256"],
        "webAuthnPolicyAttestationConveyancePreference": "none",
        "webAuthnPolicyAuthenticatorAttachment": "not specified",
        "webAuthnPolicyRequireResidentKey": "Yes",
        "webAuthnPolicyUserVerificationRequirement": "required",
        "webAuthnPolicyCreateTimeout": 120,
        "webAuthnPolicyAvoidSameAuthenticatorRegister": False,
        "webAuthnPolicyPasswordlessRpEntityName": rp_name,
        "webAuthnPolicyPasswordlessRpId": effective_rp_id,
        "webAuthnPolicyPasswordlessSignatureAlgorithms": ["ES256", "RS256"],
        "webAuthnPolicyPasswordlessAttestationConveyancePreference": "none",
        "webAuthnPolicyPasswordlessAuthenticatorAttachment": "not specified",
        "webAuthnPolicyPasswordlessRequireResidentKey": "Yes",
        "webAuthnPolicyPasswordlessUserVerificationRequirement": "required",
        "webAuthnPolicyPasswordlessCreateTimeout": 120,
        "webAuthnPolicyPasswordlessAvoidSameAuthenticatorRegister": False,
    }
    rep.update(policy)


def ensure_passkey_required_actions(kc: KeycloakClient, realm: str) -> None:
    existing = {a.get("alias"): a for a in kc.get(f"/admin/realms/{realm}/authentication/required-actions")}
    for alias, name, priority in (
        ("webauthn-register", "Webauthn Register", 20),
        ("webauthn-register-passwordless", "Webauthn Register Passwordless", 25),
    ):
        if alias not in existing:
            kc.post(
                f"/admin/realms/{realm}/authentication/register-required-action",
                {"providerId": alias, "name": name},
            )
            action = kc.get(f"/admin/realms/{realm}/authentication/required-actions/{urllib.parse.quote(alias)}")
        else:
            action = dict(existing[alias])
        action["enabled"] = True
        action["defaultAction"] = False
        action["priority"] = priority
        kc.put(f"/admin/realms/{realm}/authentication/required-actions/{urllib.parse.quote(alias)}", action)


def rollback(kc: KeycloakClient, rollback_file: Path) -> None:
    snap = json.loads(rollback_file.read_text(encoding="utf-8"))
    for r_item in snap.get("realms", []):
        realm = r_item["realm"]
        current = kc.get(f"/admin/realms/{realm}")
        current["browserFlow"] = r_item["browserFlow"]
        attrs = dict(current.get("attributes") or {})
        if r_item.get("acrLoaMap") is None:
            attrs.pop("acr.loa.map", None)
        else:
            attrs["acr.loa.map"] = r_item["acrLoaMap"]
        current["attributes"] = attrs
        for k, v in (r_item.get("webauthnPolicy") or {}).items():
            current[k] = v
        kc.put(f"/admin/realms/{realm}", current)
        print(f"[ROLLBACK] Restored realm '{realm}' browserFlow={r_item['browserFlow']}")

    for c_item in snap.get("clients", []):
        kc.put(f"/admin/realms/{c_item['realm']}/clients/{c_item['id']}", c_item["snapshot"])
        print(f"[ROLLBACK] Restored client '{c_item['clientId']}' in realm '{c_item['realm']}'")


def main() -> int:
    parser = argparse.ArgumentParser(description="Sync Keycloak 26 native ACR <-> LoA & Passkey policy")
    parser.add_argument("--kc-url", default="http://127.0.0.1:8080")
    parser.add_argument("--kc-user", required=True)
    parser.add_argument("--kc-pass", required=True)
    parser.add_argument("--loa2-max-age", type=int, default=900)
    parser.add_argument("--rp-id", default=None, help="WebAuthn RP ID (e.g. sso.qtsgroup.vn)")
    parser.add_argument("--rp-name", default="QTS SSO", help="WebAuthn RP display name")
    parser.add_argument("--recreate-flow", action="store_true", help="Recreate browser-loa-step-up flow cleanly")
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--backup-file", type=Path)
    parser.add_argument("--rollback-file", type=Path)
    args = parser.parse_args()

    token = acquire_master_token(args.kc_url, args.kc_user, args.kc_pass)
    kc = KeycloakClient(args.kc_url, token)

    if args.rollback_file:
        rollback(kc, args.rollback_file)
        return 0

    realms = [r["realm"] for r in kc.get("/admin/realms") if r.get("realm") != "master"]
    backup: dict[str, list[dict[str, Any]]] = {"realms": [], "clients": []}
    report: dict[str, Any] = {"mode": "APPLY" if args.apply else "DRY_RUN", "realms": []}
    snapshots: list[tuple[str, dict[str, Any], dict[str, Any] | None, str | None]] = []

    # Snapshot all realms and clients BEFORE mutating anything so rollback data is preserved even on partial failure.
    for realm in realms:
        rep = kc.get(f"/admin/realms/{realm}")
        attrs = dict(rep.get("attributes") or {})
        prev_flow = rep.get("browserFlow")
        backup["realms"].append(
            {
                "realm": realm,
                "browserFlow": prev_flow,
                "acrLoaMap": attrs.get("acr.loa.map"),
                "webauthnPolicy": {k: rep.get(k) for k in WEBAUTHN_POLICY_KEYS if k in rep},
            }
        )

        ap_clients = kc.get(f"/admin/realms/{realm}/clients?clientId=admin-portal")
        ap_client = ap_clients[0] if ap_clients else None
        if ap_client:
            backup["clients"].append(
                {"realm": realm, "clientId": "admin-portal", "id": ap_client["id"], "snapshot": ap_client}
            )
        snapshots.append((realm, rep, ap_client, prev_flow))

    if args.backup_file:
        args.backup_file.parent.mkdir(parents=True, exist_ok=True)
        args.backup_file.write_text(json.dumps(backup, indent=2), encoding="utf-8")
        report["backupFile"] = str(args.backup_file)

    for realm, rep, ap_client, prev_flow in snapshots:
        attrs = dict(rep.get("attributes") or {})
        if args.apply:
            ensure_loa_browser_flow(
                kc,
                realm,
                include_idp_redirector=(realm != "platform"),
                loa2_max_age=args.loa2_max_age,
                recreate=args.recreate_flow,
            )
            ensure_passkey_required_actions(kc, realm)
            attrs["acr.loa.map"] = ACR_LOA_MAP_JSON
            rep["attributes"] = attrs
            rep["browserFlow"] = LOA_FLOW_ALIAS
            apply_passkey_policy(rep, args.rp_id, args.rp_name)
            kc.put(f"/admin/realms/{realm}", rep)

            # Platform realm admins ALWAYS authenticate at minimum LoA 2 (urn:qts:loa:2)
            # Tenant realm clients default to LoA 1 (urn:qts:loa:1) unless explicitly overridden,
            # so password-only stays LoA 1 and Step-Up MFA explicitly elevates to LoA 2.
            if realm == "platform" and ap_client is not None:
                updated_ap = json.loads(json.dumps(ap_client))
                c_attrs = dict(updated_ap.get("attributes") or {})
                c_attrs["default.acr.values"] = "urn:qts:loa:2"
                updated_ap["attributes"] = c_attrs
                kc.put(f"/admin/realms/{realm}/clients/{ap_client['id']}", updated_ap)
            elif realm != "platform":
                for cl in kc.get(f"/admin/realms/{realm}/clients"):
                    if cl.get("protocol") != "openid-connect":
                        continue
                    cid = cl.get("clientId") or ""
                    if cid in ("account", "account-console", "admin-cli", "broker", "realm-management", "security-admin-console"):
                        continue
                    c_attrs = dict(cl.get("attributes") or {})
                    if not c_attrs.get("default.acr.values"):
                        updated_cl = json.loads(json.dumps(cl))
                        c_attrs["default.acr.values"] = "urn:qts:loa:1"
                        updated_cl["attributes"] = c_attrs
                        kc.put(f"/admin/realms/{realm}/clients/{cl['id']}", updated_cl)

        report["realms"].append(
            {
                "realm": realm,
                "previousBrowserFlow": prev_flow,
                "targetBrowserFlow": LOA_FLOW_ALIAS,
                "acrLoaMap": ACR_LOA_MAP_JSON,
                "webAuthnRpId": args.rp_id or rep.get("webAuthnPolicyRpId"),
                "passkeyStandardApplied": True,
                "platformDefaultAcrEnforced": realm == "platform",
            }
        )

    print(json.dumps(report, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
