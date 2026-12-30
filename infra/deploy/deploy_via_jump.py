#!/usr/bin/env python3
"""
Deploy Enterprise SSO to LAN server 192.168.1.101 (WireGuard 10.0.0.2)
through public WireGuard/SSH jump gateway 103.75.185.136:24700.

Credentials are read from infra/deploy/.env.deploy (gitignored) or environment
variables. Never commit passwords or private keys to Git.
"""

from __future__ import annotations

import argparse
import os
import posixpath
import shlex
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

try:
    import paramiko
except ImportError:  # pragma: no cover - runtime prerequisite check
    paramiko = None


REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_ENV_FILE = REPO_ROOT / "infra" / "deploy" / ".env.deploy"
LOCAL_THEME_JAR = REPO_ROOT / "infra" / "docker" / "keycloak" / "providers" / "enterprise-sso-theme.jar"


def load_env_file(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if not path.is_file():
        return values
    for raw_line in path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, val = line.split("=", 1)
        key = key.strip()
        val = val.strip()
        if len(val) >= 2 and val[0] == val[-1] and val[0] in ("'", '"'):
            val = val[1:-1]
        values[key] = val
    return values


def resolve_config(env_file: Path) -> dict[str, str]:
    file_vals = load_env_file(env_file)

    def get(key: str, default: str = "") -> str:
        env_val = os.environ.get(key)
        if env_val is not None and env_val != "":
            return env_val
        file_val = file_vals.get(key)
        if file_val is not None and file_val != "":
            return file_val
        return default

    return {
        "jump_host": get("SSO_JUMP_HOST", "103.75.185.136"),
        "jump_port": get("SSO_JUMP_PORT", "24700"),
        "jump_user": get("SSO_JUMP_USER", "root"),
        "jump_key": get("SSO_JUMP_KEY", ""),
        "jump_pass": get("SSO_JUMP_PASS", ""),
        "target_host": get("SSO_TARGET_HOST", "10.0.0.2"),
        "target_lan_ip": get("SSO_TARGET_LAN_IP", "192.168.1.101"),
        "target_port": get("SSO_TARGET_PORT", "22"),
        "target_user": get("SSO_TARGET_USER", "dev"),
        "target_key": get("SSO_TARGET_KEY", ""),
        "target_pass": get("SSO_TARGET_PASS", ""),
        "remote_dir": get("SSO_REMOTE_DIR", "/home/dev/SSO"),
        "git_repo": get("SSO_GIT_REPO", "https://github.com/nekooo2404/SSO.git"),
        "git_branch": get("SSO_GIT_BRANCH", "main"),
        "public_domain": get("SSO_PUBLIC_DOMAIN", "sso.qtsgroup.vn"),
    }


def open_jump_session(cfg: dict[str, str]):
    if paramiko is None:
        raise RuntimeError(
            "Missing Python dependency 'paramiko'. Install with: pip install paramiko"
        )

    jump_client = paramiko.SSHClient()
    jump_client.set_missing_host_key_policy(paramiko.AutoAddPolicy())

    jump_kwargs: dict[str, object] = {
        "hostname": cfg["jump_host"],
        "port": int(cfg["jump_port"]),
        "username": cfg["jump_user"],
        "timeout": 20,
    }
    if cfg["jump_key"]:
        jump_kwargs["key_filename"] = cfg["jump_key"]
    elif cfg["jump_pass"]:
        jump_kwargs["password"] = cfg["jump_pass"]
    else:
        jump_kwargs["allow_agent"] = True
        jump_kwargs["look_for_keys"] = True

    jump_client.connect(**jump_kwargs)
    transport = jump_client.get_transport()
    if transport is None:
        jump_client.close()
        raise RuntimeError("Failed to establish transport to jump host.")

    channel = transport.open_channel(
        "direct-tcpip",
        (cfg["target_host"], int(cfg["target_port"])),
        ("127.0.0.1", 0),
    )

    target_client = paramiko.SSHClient()
    target_client.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    target_kwargs: dict[str, object] = {
        "hostname": cfg["target_host"],
        "port": int(cfg["target_port"]),
        "username": cfg["target_user"],
        "sock": channel,
        "timeout": 25,
    }
    if cfg["target_key"]:
        target_kwargs["key_filename"] = cfg["target_key"]
    elif cfg["target_pass"]:
        target_kwargs["password"] = cfg["target_pass"]
    else:
        target_kwargs["allow_agent"] = True
        target_kwargs["look_for_keys"] = True

    try:
        target_client.connect(**target_kwargs)
    except Exception:
        jump_client.close()
        raise
    return jump_client, target_client


def run_remote(target_client, script: str, timeout: int = 300) -> int:
    _, stdout, stderr = target_client.exec_command("bash -s", timeout=timeout)
    stdout.channel.sendall(script.encode("utf-8"))
    stdout.channel.shutdown_write()

    out = stdout.read().decode("utf-8", "replace")
    err = stderr.read().decode("utf-8", "replace")
    code = stdout.channel.recv_exit_status()
    if out:
        sys.stdout.buffer.write(out.encode("utf-8", "replace"))
        sys.stdout.buffer.flush()
    if err:
        sys.stderr.buffer.write(err.encode("utf-8", "replace"))
        sys.stderr.buffer.flush()
    return code


def upload_theme_jar(target_client, local_jar: Path, remote_dir: str) -> None:
    remote_jar = posixpath.join(
        remote_dir, "infra/docker/keycloak/providers/enterprise-sso-theme.jar"
    )
    remote_tmp = remote_jar + ".uploading"
    sftp = target_client.open_sftp()
    try:
        sftp.put(str(local_jar), remote_tmp)
        try:
            sftp.remove(remote_jar)
        except OSError:
            pass
        sftp.rename(remote_tmp, remote_jar)
    finally:
        sftp.close()
    print(f"[OK] Uploaded {local_jar.name} ({local_jar.stat().st_size:,} bytes) -> {remote_jar}")


def build_theme_jar_locally() -> None:
    theme_dir = (REPO_ROOT / "frontend" / "keycloak-theme").resolve()
    providers_dir = (REPO_ROOT / "infra" / "docker" / "keycloak" / "providers").resolve()
    providers_dir.mkdir(parents=True, exist_ok=True)
    print("[BUILD] Packaging enterprise-sso-theme.jar in Docker (node:22-alpine + maven)...")
    cmd = [
        "docker",
        "run",
        "--rm",
        "-v",
        f"{theme_dir}:/src:ro",
        "-v",
        f"{providers_dir}:/out",
        "node:22-alpine",
        "sh",
        "-ec",
        (
            "apk add --no-cache maven >/dev/null && mkdir -p /work && "
            "cp -r /src/package.json /src/package-lock.json /src/index.html "
            "/src/tsconfig.json /src/vite.config.ts /src/src /src/public /work/ && "
            "cd /work && npm ci --no-audit --no-fund && npm run build-keycloak-theme && "
            "cp -f /work/dist_keycloak/enterprise-sso-theme.jar /out/enterprise-sso-theme.jar"
        ),
    ]
    subprocess.run(cmd, check=True)
    print(f"[OK] Built {LOCAL_THEME_JAR} ({LOCAL_THEME_JAR.stat().st_size:,} bytes)")


def build_remote_script(cfg: dict[str, str], mode: str, restart_keycloak: bool = True) -> str:
    remote_dir = shlex.quote(cfg["remote_dir"])
    git_repo = shlex.quote(cfg["git_repo"])
    git_branch = shlex.quote(cfg["git_branch"])
    public_domain = shlex.quote(cfg["public_domain"])

    if mode == "status":
        return f"""set -euo pipefail
echo "=== Target Host ==="
hostname && hostname -I
cd {remote_dir}
echo "=== Git Commit ==="
git rev-parse --short HEAD && git status --short
echo "=== Theme JAR ==="
ls -lh infra/docker/keycloak/providers/enterprise-sso-theme.jar 2>/dev/null || echo "MISSING enterprise-sso-theme.jar"
echo "=== Containers ==="
cd {remote_dir}/infra/docker
docker compose -f docker-compose.yml -f docker-compose.lan.yml ps --format 'table {{{{.Name}}}}\\t{{{{.Status}}}}'
"""

    git_sync = f"""set -euo pipefail
export SSO_PUBLIC_DOMAIN={public_domain}
if [ ! -d {remote_dir}/.git ]; then
  git clone --branch {git_branch} {git_repo} {remote_dir}
fi
cd {remote_dir}
# If LAN overlay files were previously untracked on the server, back them up before fast-forward pull
for f in infra/docker/docker-compose.lan.yml infra/docker/nginx/nginx.lan.conf; do
  if [ -f "$f" ] && ! git ls-files --error-unmatch "$f" >/dev/null 2>&1; then
    mv "$f" "$f.pre-tracked.bak"
  fi
done
git fetch origin {git_branch}
git checkout {git_branch}
git pull --ff-only origin {git_branch}
chmod +x infra/ops/*.sh 2>/dev/null || true
cd {remote_dir}/infra/docker
docker network inspect infra_default >/dev/null 2>&1 || docker network create infra_default
"""

    if mode == "ui":
        kc_restart_line = (
            "docker compose -f docker-compose.yml -f docker-compose.lan.yml restart keycloak"
            if restart_keycloak
            else 'echo "[SKIP] Keycloak restart skipped (theme JAR unchanged)"'
        )
        return (
            git_sync
            + f"""
# Vault-safe UI rollout: rebuild admin-portal (and restart keycloak only when theme changed; NEVER recreate sso-vault)
docker compose -f docker-compose.yml -f docker-compose.lan.yml up -d --no-deps --build --force-recreate admin-portal
{kc_restart_line}
"""
            + """for i in $(seq 1 45); do
  kc=$(docker inspect -f '{{.State.Health.Status}}' sso-keycloak 2>/dev/null || echo starting)
  ap=$(docker inspect -f '{{.State.Health.Status}}' sso-admin-portal 2>/dev/null || echo starting)
  echo "health tick=$i keycloak=$kc admin-portal=$ap"
  if [ "$kc" = "healthy" ] && [ "$ap" = "healthy" ]; then break; fi
  sleep 2
done
docker compose -f docker-compose.yml -f docker-compose.lan.yml ps --format 'table {{.Name}}\t{{.Status}}'
"""
        )

    if mode == "services":
        return (
            git_sync
            + """
# Vault-safe application rollout: rebuild app/proxy services and restart keycloak (NEVER recreate sso-vault)
docker compose -f docker-compose.yml -f docker-compose.lan.yml up -d --no-deps --build --force-recreate management-api sso-worker admin-portal nginx
docker compose -f docker-compose.yml -f docker-compose.lan.yml restart keycloak
for i in $(seq 1 60); do
  kc=$(docker inspect -f '{{.State.Health.Status}}' sso-keycloak 2>/dev/null || echo starting)
  api=$(docker inspect -f '{{.State.Health.Status}}' sso-management-api 2>/dev/null || echo starting)
  ap=$(docker inspect -f '{{.State.Health.Status}}' sso-admin-portal 2>/dev/null || echo starting)
  echo "health tick=$i keycloak=$kc management-api=$api admin-portal=$ap"
  if [ "$kc" = "healthy" ] && [ "$api" = "healthy" ] && [ "$ap" = "healthy" ]; then break; fi
  sleep 2
done
docker compose -f docker-compose.yml -f docker-compose.lan.yml ps --format 'table {{.Name}}\t{{.Status}}'
"""
        )

    if mode == "full":
        return (
            git_sync
            + """
# Ensure internal self-signed TLS cert exists for sso-nginx <-> Caddy hop
if [ ! -f ./certs/sso.crt ] || [ ! -f ./certs/sso.key ]; then
  mkdir -p ./certs
  openssl req -x509 -nodes -days 825 -newkey rsa:2048 \
    -keyout ./certs/sso.key -out ./certs/sso.crt \
    -subj "/CN=${SSO_PUBLIC_DOMAIN}" \
    -addext "subjectAltName=DNS:${SSO_PUBLIC_DOMAIN},DNS:login.sso.local,DNS:sso-nginx,IP:127.0.0.1,IP:10.0.0.2,IP:192.168.1.101"
fi
docker compose -f docker-compose.yml -f docker-compose.lan.yml up -d --build
for i in $(seq 1 60); do
  kc=$(docker inspect -f '{{.State.Health.Status}}' sso-keycloak 2>/dev/null || echo starting)
  api=$(docker inspect -f '{{.State.Health.Status}}' sso-management-api 2>/dev/null || echo starting)
  ap=$(docker inspect -f '{{.State.Health.Status}}' sso-admin-portal 2>/dev/null || echo starting)
  echo "health tick=$i keycloak=$kc management-api=$api admin-portal=$ap"
  if [ "$kc" = "healthy" ] && [ "$api" = "healthy" ] && [ "$ap" = "healthy" ]; then break; fi
  sleep 2
done
docker compose -f docker-compose.yml -f docker-compose.lan.yml ps --format 'table {{.Name}}\t{{.Status}}'
"""
        )

    raise ValueError(f"Unsupported mode: {mode}")


def check_public_endpoints(domain: str) -> bool:
    checks = [
        (f"https://{domain}/", {200}),
        (f"https://{domain}/realms/platform/.well-known/openid-configuration", {200}),
        (f"https://{domain}/actuator/health", {403}),
    ]
    all_ok = True
    print(f"=== Public Endpoint Verification (https://{domain}) ===")
    for url, expected in checks:
        req = urllib.request.Request(url, headers={"User-Agent": "sso-deploy-check/1.0"})
        try:
            with urllib.request.urlopen(req, timeout=15) as resp:
                status = resp.status
        except urllib.error.HTTPError as err:
            status = err.code
        except Exception as err:
            print(f"[FAIL] {url} -> {err}")
            all_ok = False
            continue
        ok = status in expected
        tag = "OK" if ok else "FAIL"
        print(f"[{tag}] {url} -> HTTP {status} (expected {sorted(expected)})")
        if not ok:
            all_ok = False
    return all_ok


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Deploy Enterprise SSO to 192.168.1.101 (10.0.0.2) via 103.75.185.136"
    )
    parser.add_argument(
        "--mode",
        choices=["status", "ui", "services", "full"],
        default="status",
        help="Deployment mode (default: status)",
    )
    parser.add_argument(
        "--env-file",
        type=Path,
        default=DEFAULT_ENV_FILE,
        help=f"Path to deploy env file (default: {DEFAULT_ENV_FILE})",
    )
    parser.add_argument(
        "--build-theme",
        action="store_true",
        help="Rebuild enterprise-sso-theme.jar locally in Docker before uploading",
    )
    parser.add_argument(
        "--skip-theme-upload",
        action="store_true",
        help="Do not upload local enterprise-sso-theme.jar",
    )
    parser.add_argument(
        "--skip-public-check",
        action="store_true",
        help="Skip public HTTPS verification checks after deployment",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Print planned jump-host route and remote script without executing",
    )
    args = parser.parse_args()

    cfg = resolve_config(args.env_file)
    should_upload_jar = (
        args.mode in ("ui", "services", "full")
        and not args.skip_theme_upload
        and (args.build_theme or LOCAL_THEME_JAR.is_file())
    )
    script = build_remote_script(cfg, args.mode, restart_keycloak=should_upload_jar)

    print(
        f"[ROUTE] Jump {cfg['jump_user']}@{cfg['jump_host']}:{cfg['jump_port']} "
        f"-> Target {cfg['target_user']}@{cfg['target_host']}:{cfg['target_port']} "
        f"(LAN {cfg['target_lan_ip']}) | mode={args.mode}"
    )

    if args.dry_run:
        print(f"[DRY-RUN] build_theme={args.build_theme}, upload_theme_jar={should_upload_jar}")
        print("--- Remote script preview ---")
        print(script)
        return 0

    if args.build_theme:
        build_theme_jar_locally()

    jump_client, target_client = open_jump_session(cfg)
    try:
        if should_upload_jar and LOCAL_THEME_JAR.is_file():
            upload_theme_jar(target_client, LOCAL_THEME_JAR, cfg["remote_dir"])
        rc = run_remote(target_client, script, timeout=600)
        if rc != 0:
            print(f"[ERROR] Remote deployment script exited with code {rc}", file=sys.stderr)
            return rc
    finally:
        target_client.close()
        jump_client.close()

    if not args.skip_public_check:
        if not check_public_endpoints(cfg["public_domain"]):
            return 1

    print("[DONE] Deployment flow completed successfully.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
