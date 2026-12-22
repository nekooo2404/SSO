$ErrorActionPreference = "Stop"

# Bootstrap Keycloak realms via Admin REST API only (never touches Keycloak DB).
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$templatesDir = Join-Path $scriptDir "templates"

$vaultToken = if ($env:VAULT_DEV_ROOT_TOKEN) { $env:VAULT_DEV_ROOT_TOKEN } else { "dev-root-token-change-me" }
$kcBase = "https://localhost"
$kcHost = "login.sso.local"

function Escape-JsonString([string]$val) {
    return ($val -replace '\\', '\\' -replace '"', '\"')
}

function Get-OrCreateVaultClientSecret {
    param([string]$Path, [string]$ClientId, [string]$DefaultSecret)
    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $raw = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json $Path 2>$null
    $exit = $LASTEXITCODE
    $ErrorActionPreference = $prevPref
    if ($exit -eq 0 -and $raw) {
        $parsed = $raw | ConvertFrom-Json
        if ($parsed.data.data.client_secret) {
            return [string]$parsed.data.data.client_secret
        }
    }
    docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv put $Path `
        "client_id=$ClientId" `
        "client_secret=$DefaultSecret" | Out-Null
    return $DefaultSecret
}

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
        if ($LASTEXITCODE -ne 0) {
            throw "curl failed (exit $LASTEXITCODE) calling $Method $Path"
        }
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

function Remove-RolesFromRealmDefaults {
    param([string]$RealmName)
    $res = Invoke-KcApi -Method "GET" -Path "/admin/realms/$RealmName/default-default-client-scopes" -Token $token
    if ($res.Status -ne 200) {
        throw "Failed to list default client scopes for '$RealmName' (HTTP $($res.Status))"
    }
    $scopes = $res.Body | ConvertFrom-Json
    $rolesScope = $scopes | Where-Object { $_.name -eq "roles" } | Select-Object -First 1
    if ($rolesScope) {
        Write-Host "[kc-bootstrap] Removing built-in 'roles' scope from '$RealmName' default-default-client-scopes..."
        $del = Invoke-KcApi -Method "DELETE" -Path "/admin/realms/$RealmName/default-default-client-scopes/$($rolesScope.id)" -Token $token
        if ($del.Status -lt 200 -or $del.Status -ge 300) {
            throw "Failed to detach 'roles' scope from '$RealmName' (HTTP $($del.Status)): $($del.Body)"
        }
    }
}

function Ensure-CustomClientScope {
    param([string]$RealmName, [string]$ScopeName, [string]$Description, [string]$AttachClientId)
    $listRes = Invoke-KcApi -Method "GET" -Path "/admin/realms/$RealmName/client-scopes" -Token $token
    $scopes = $listRes.Body | ConvertFrom-Json
    $existing = $scopes | Where-Object { $_.name -eq $ScopeName } | Select-Object -First 1

    if (-not $existing) {
        Write-Host "[kc-bootstrap] Creating custom client scope '$ScopeName' in '$RealmName'..."
        $payload = @{
            name = $ScopeName
            description = $Description
            protocol = "openid-connect"
            attributes = @{
                "include.in.token.scope" = "true"
                "display.on.consent.screen" = "false"
            }
        } | ConvertTo-Json -Depth 4 -Compress
        $createRes = Invoke-KcApi -Method "POST" -Path "/admin/realms/$RealmName/client-scopes" -Token $token -BodyJson $payload
        if ($createRes.Status -lt 200 -or $createRes.Status -ge 300) {
            throw "Failed to create client scope '$ScopeName' (HTTP $($createRes.Status)): $($createRes.Body)"
        }
        $listRes = Invoke-KcApi -Method "GET" -Path "/admin/realms/$RealmName/client-scopes" -Token $token
        $existing = ($listRes.Body | ConvertFrom-Json) | Where-Object { $_.name -eq $ScopeName } | Select-Object -First 1
    }

    if ($AttachClientId -and $existing) {
        $cRes = Invoke-KcApi -Method "GET" -Path "/admin/realms/$RealmName/clients?clientId=$AttachClientId" -Token $token
        $clientObj = ($cRes.Body | ConvertFrom-Json) | Select-Object -First 1
        if ($clientObj) {
            $putRes = Invoke-KcApi -Method "PUT" -Path "/admin/realms/$RealmName/clients/$($clientObj.id)/default-client-scopes/$($existing.id)" -Token $token
            if ($putRes.Status -lt 200 -or $putRes.Status -ge 300) {
                throw "Failed to attach scope '$ScopeName' to '$AttachClientId' (HTTP $($putRes.Status))"
            }
        }
    }
}

function Ensure-RealmFromJson {
    param([string]$RealmName, [string]$JsonContent)

    $existing = Invoke-KcApi -Method "GET" -Path "/admin/realms/$RealmName" -Token $token
    if ($existing.Status -eq 200) {
        Write-Host "[kc-bootstrap] Realm '$RealmName' already exists — preserving existing state (idempotent)."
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

function Ensure-ClientRedirectUri {
    param([string]$RealmName, [string]$ClientId, [string]$RedirectUri)
    $cRes = Invoke-KcApi -Method "GET" -Path "/admin/realms/$RealmName/clients?clientId=$ClientId" -Token $token
    if ($cRes.Status -ne 200) {
        throw "Failed to fetch client '$ClientId' in '$RealmName' (HTTP $($cRes.Status))"
    }
    $clientObj = ($cRes.Body | ConvertFrom-Json) | Select-Object -First 1
    if (-not $clientObj) {
        return
    }
    $uris = @($clientObj.redirectUris)
    if ($uris -contains $RedirectUri) {
        return
    }
    Write-Host "[kc-bootstrap] Adding redirectUri '$RedirectUri' to '$ClientId' in '$RealmName'..."
    $clientObj.redirectUris = @($uris + $RedirectUri)
    $updateJson = $clientObj | ConvertTo-Json -Depth 12 -Compress
    $putRes = Invoke-KcApi -Method "PUT" -Path "/admin/realms/$RealmName/clients/$($clientObj.id)" -Token $token -BodyJson $updateJson
    if ($putRes.Status -lt 200 -or $putRes.Status -ge 300) {
        throw "Failed to update redirectUris for '$ClientId' in '$RealmName' (HTTP $($putRes.Status)): $($putRes.Body)"
    }
}

# 1. Platform realm (Global Admins + HRM Sync Client) — idempotent Vault secret read/seed
$platformAdminPortalSecret = Get-OrCreateVaultClientSecret `
    -Path "secret/sso/platform/admin-portal" `
    -ClientId "admin-portal" `
    -DefaultSecret "dev-admin-portal-secret-change-me"
$hrmSyncSecret = Get-OrCreateVaultClientSecret `
    -Path "secret/sso/platform/hrm-sync" `
    -ClientId "hrm-sync-client" `
    -DefaultSecret "dev-hrm-sync-secret-change-me"

$platformTemplate = Get-Content -Raw -Encoding UTF8 (Join-Path $templatesDir "platform-realm.json")
$platformJson = $platformTemplate.
    Replace("{{ADMIN_PORTAL_SECRET}}", (Escape-JsonString $platformAdminPortalSecret)).
    Replace("{{HRM_SYNC_SECRET}}", (Escape-JsonString $hrmSyncSecret))

Ensure-RealmFromJson -RealmName "platform" -JsonContent $platformJson
Remove-RolesFromRealmDefaults -RealmName "platform"
Ensure-ClientRedirectUri -RealmName "platform" -ClientId "admin-portal" -RedirectUri "https://admin.sso.local/login/oauth2/code/platform"
Ensure-CustomClientScope `
    -RealmName "platform" `
    -ScopeName "hrm:sync" `
    -Description "Technical scope for authoritative HRM inbound identity synchronization" `
    -AttachClientId "hrm-sync-client"

# 2. Dev tenant realm cty-b rendered from reusable tenant-realm-template.json
$ctyBSecret = Get-OrCreateVaultClientSecret `
    -Path "secret/sso/tenants/cty-b/clients/admin-portal" `
    -ClientId "admin-portal" `
    -DefaultSecret "dev-cty-b-admin-portal-secret-change-me"

$tenantTemplate = Get-Content -Raw -Encoding UTF8 (Join-Path $templatesDir "tenant-realm-template.json")
$ctyBJson = $tenantTemplate.
    Replace("{{TENANT_SLUG}}", "cty-b").
    Replace("{{TENANT_DISPLAY_NAME}}", (Escape-JsonString "Cong ty B")).
    Replace("{{ADMIN_PORTAL_SECRET}}", (Escape-JsonString $ctyBSecret))

Ensure-RealmFromJson -RealmName "cty-b" -JsonContent $ctyBJson
Remove-RolesFromRealmDefaults -RealmName "cty-b"
Ensure-ClientRedirectUri -RealmName "cty-b" -ClientId "admin-portal" -RedirectUri "https://admin.sso.local/login/oauth2/code/cty-b"

Write-Host "[kc-bootstrap] All realms bootstrapped, roles scope detached from defaults, and secrets synced idempotently."
