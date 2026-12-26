ui            = false
disable_mlock = true

storage "raft" {
  path    = "/vault/data"
  node_id = "sso-vault-1"
}

listener "tcp" {
  address     = "0.0.0.0:8200"
  tls_disable = 1
}

api_addr     = "http://sso-vault:8200"
cluster_addr = "http://sso-vault:8201"
