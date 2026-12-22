# Least-privilege Vault policy for management-api only.
# sso-worker intentionally has NO Vault policy or AppRole credentials.

path "secret/data/sso/*" {
  capabilities = ["create", "read", "update", "delete", "list"]
}

path "secret/metadata/sso/*" {
  capabilities = ["read", "list", "delete"]
}
