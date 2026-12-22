$ErrorActionPreference = "Stop"

# Bootstrap Keycloak realms via Admin REST API only (never touches Keycloak DB).
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$templatesDir = Join-Path $scriptDir "templates"

$vaultToken = if ($env:VAULT_DEV_ROOT_TOKEN) { $env:VAULT_DEV_ROOT_TOKEN } else { "dev-root-token-change-me" }
$kcBase = "https://localhost"
$kcHost = "login.sso.local"

function Invoke-KcApi {
    param(
        [string]$Method,
        [string]$Path,
        [string]$Token,
        [string]$BodyJson = ""
    )
    $tmpFile = $null
    try {
        $argsList = @("-sk", "-w", "`n%{http_code}", "-X", $Method, "-H", "Host: $kcHost", "-H", "Authorization: Bearer $Token")
        if ($BodyJson -ne "") {
            $tmpFile = [System.IO.Path]::GetTempFileName()
            [System.IO.File]::WriteAllText($tmpFile, $BodyJson, (New-Object System.Text.UTF8Encoding($false)))
            $argsList += @("-H", "Content-Type: application/json", "--data-binary", "@$tmpFile")
        }
        $argsList += "$kcBase$Path"
        $raw = & curl.exe @argsList
        $lines = $raw -split "`n"
        $status = [int]$lines[-1].Trim()
        $body = ($lines[0..($lines.Length - 2)] -join "`n").Trim()
        return @{ Status = $status; Body = $body }
    } finally {
        if ($tmpFile -and (Test-Path $tmpFile)) { Remove-Item $tmpFile -Force }
    }
}

Write-Host "[kc-bootstrap] Reading Keycloak break-glass admin credentials from Vault..."
$kcAdminJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json secret/sso/keycloak/admin | ConvertFrom-Json
$kcUser = $kcAdminJson.data.data.username
$kcPass = $kcAdminJson.data.data.password

Write-Host "[kc-bootstrap] Requesting master admin token via REST API..."
$tokenResp = & curl.exe -sk -X POST `
    -H "Host: $kcHost" `
    -H "Content-Type: application/x-www-form-urlencoded" `
    --data-urlencode "grant_type=password" `
    --data-urlencode "client_id=admin-cli" `
    --data-urlencode "username=$kcUser" `
    --data-urlencode "password=$kcPass" `
    "$kcBase/realms/master/protocol/openid-connect/token" | ConvertFrom-Json

if (-not $tokenResp.access_token) {
    throw "Failed to obtain master admin token from Keycloak: $($tokenResp | ConvertTo-Json -Compress)"
}
$token = $tokenResp.access_token

function Ensure-RealmFromJson {
    param([string]$RealmName, [string]$JsonContent)

    $existing = Invoke-KcApi -Method "GET" -Path "/admin/realms/$RealmName" -Token $token
    if ($existing.Status -eq 200) {
        Write-Host "[kc-bootstrap] Realm '$RealmName' already exists — skipping initial import (idempotent)."
        return
    }
    if ($existing.Status -ne 404) {
        throw "Unexpected status $($existing.Status) checking realm '$RealmName': $($existing.Body)"
    }

    Write-Host "[kc-bootstrap] Creating realm '$RealmName' via Admin REST API..."
    $res = Invoke-KcApi -Method "POST" -Path "/admin/realms" -Token $token -BodyJson $JsonContent
    if ($res.Status -lt 200 -or $res.Status -ge 300) {
        throw "Failed to create realm '$RealmName' (HTTP $($res.Status)): $($res.Body)"
    }
    Write-Host "[kc-bootstrap] Realm '$RealmName' created successfully."
}

# 1. Platform realm (Global Admins + HRM Sync Client)
$platformJson = Get-Content -Raw -Encoding UTF8 (Join-Path $templatesDir "platform-realm.json")
Ensure-RealmFromJson -RealmName "platform" -JsonContent $platformJson

# Sync hrm-sync-client secret to Vault
docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv put secret/sso/platform/hrm-sync `
    client_id="hrm-sync-client" `
    client_secret="dev-hrm-sync-secret-change-me" | Out-Null

# 2. Dev tenant realm cty-b rendered from reusable tenant-realm-template.json
$ctyBSecret = "dev-cty-b-admin-portal-secret-change-me"
$tenantTemplate = Get-Content -Raw -Encoding UTF8 (Join-Path $templatesDir "tenant-realm-template.json")
$ctyBJson = $tenantTemplate `
    -replace "\{\{TENANT_SLUG\}\}", "cty-b" `
    -replace "\{\{TENANT_DISPLAY_NAME\}\}", "Cong ty B" `
    -replace "\{\{ADMIN_PORTAL_SECRET\}\}", $ctyBSecret

Ensure-RealmFromJson -RealmName "cty-b" -JsonContent $ctyBJson

# Sync cty-b admin-portal secret to Vault
docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv put secret/sso/tenants/cty-b/clients/admin-portal `
    client_id="admin-portal" `
    client_secret="$ctyBSecret" | Out-Null

Write-Host "[kc-bootstrap] All realms bootstrapped and secrets synced to Vault."
