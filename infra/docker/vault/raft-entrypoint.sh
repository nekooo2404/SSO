#!/bin/sh
set -eu

export VAULT_ADDR="${VAULT_ADDR:-http://127.0.0.1:8200}"
UNSEAL_FILE="${VAULT_UNSEAL_KEY_FILE:-/vault/unseal/unseal.key}"

mkdir -p /vault/data
chown -R vault:vault /vault/data

su-exec vault vault server -config=/vault/config/vault-raft.hcl &
VAULT_PID=$!

trap 'kill -TERM "$VAULT_PID" 2>/dev/null || true' TERM INT

i=0
while [ "$i" -lt 45 ]; do
  STATUS_JSON="$(vault status -format=json 2>/dev/null || true)"
  if printf '%s' "$STATUS_JSON" | grep -q '"initialized"'; then
    if printf '%s' "$STATUS_JSON" | grep -q '"initialized": true' && \
       printf '%s' "$STATUS_JSON" | grep -q '"sealed": true'; then
      if [ -r "$UNSEAL_FILE" ]; then
        echo "[vault-raft] Sealed Raft storage detected; applying local auto-unseal key..."
        while IFS= read -r key || [ -n "$key" ]; do
          key="$(printf '%s' "$key" | tr -d '\r\n ')"
          if [ -n "$key" ]; then
            vault operator unseal "$key" >/dev/null 2>&1 || true
          fi
        done < "$UNSEAL_FILE"
        if vault status >/dev/null 2>&1; then
          echo "[vault-raft] Auto-unseal succeeded."
        else
          echo "[vault-raft] Auto-unseal did not reach unsealed state." >&2
        fi
      else
        echo "[vault-raft] Sealed and no readable unseal key at $UNSEAL_FILE; waiting for manual unseal."
      fi
    fi
    break
  fi
  i=$((i + 1))
  sleep 1
done

wait "$VAULT_PID"
