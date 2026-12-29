$ErrorActionPreference = "Stop"

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$dockerDir = Split-Path -Parent $scriptDir
$composeFile = Join-Path $dockerDir "docker-compose.yml"
$startQSystemScript = Join-Path $dockerDir "scripts\start-qsystem-pilot.ps1"

$httpsBase = "https://localhost"
$kcHost = "login.sso.local"
$adminHost = "admin.sso.local"
$crmHost = "crm.sso.local"
$qsystemHost = "qsystem.sso.local"

$vaultToken = if ($env:VAULT_DEV_ROOT_TOKEN) { $env:VAULT_DEV_ROOT_TOKEN } else { "dev-root-token-change-me" }
$mgmtDbUser = if ($env:MGMT_DB_USER) { $env:MGMT_DB_USER } else { "mgmt_user" }
$mgmtDbPass = if ($env:MGMT_DB_PASSWORD) { $env:MGMT_DB_PASSWORD } else { "dev_mgmt_db_change_me" }
$crmDbUser = if ($env:CRM_DB_USER) { $env:CRM_DB_USER } else { "crm_user" }
$crmDbPass = if ($env:CRM_DB_PASSWORD) { $env:CRM_DB_PASSWORD } else { "dev_crm_db_change_me" }
$rmqUser = if ($env:RABBITMQ_DEFAULT_USER) { $env:RABBITMQ_DEFAULT_USER } else { "sso_broker" }
$rmqPass = if ($env:RABBITMQ_DEFAULT_PASS) { $env:RABBITMQ_DEFAULT_PASS } else { "dev_rmq_change_me" }

$failures = @()

function Assert-Equal {
    param([string]$Name, $Actual, $Expected)
    if ($Actual -eq $Expected) {
        Write-Host "[PASS] $Name ($Actual)"
    } else {
        Write-Host "[FAIL] $Name - expected '$Expected', got '$Actual'" -ForegroundColor Red
        $script:failures += "$Name (expected=$Expected, actual=$Actual)"
    }
}

function Assert-True {
    param([string]$Name, [bool]$Condition, [string]$Detail = "")
    if ($Condition) {
        Write-Host "[PASS] $Name"
    } else {
        Write-Host "[FAIL] $Name - $Detail" -ForegroundColor Red
        $script:failures += "$Name ($Detail)"
    }
}

function Decode-JwtPart {
    param([string]$B64)
    $padded = $B64.Replace("-", "+").Replace("_", "/")
    switch ($padded.Length % 4) { 2 { $padded += "==" } 3 { $padded += "=" } }
    return [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String($padded)) | ConvertFrom-Json
}

function Compute-HmacSha256Hex {
    param([string]$SecretKey, [byte[]]$PayloadBytes)
    $hmac = New-Object System.Security.Cryptography.HMACSHA256
    try {
        $hmac.Key = [System.Text.Encoding]::UTF8.GetBytes($SecretKey)
        $hash = $hmac.ComputeHash($PayloadBytes)
        return ([System.BitConverter]::ToString($hash) -replace '-', '').ToLowerInvariant()
    } finally {
        $hmac.Dispose()
    }
}

function Invoke-Http {
    param(
        [string]$Method = "GET",
        [string]$Url,
        [string]$HostHeader = "",
        [string]$BearerToken = "",
        [hashtable]$Headers = @{},
        [string]$BodyJson = "",
        [hashtable]$FormFields = $null,
        [string]$BasicAuth = ""
    )
    $tmpFile = $null
    try {
        $argsList = @("-sk", "-w", "`n%{http_code}", "-X", $Method)
        if ($HostHeader) {
            $argsList += @("-H", "Host: $HostHeader")
        }
        if ($BearerToken) {
            $argsList += @("-H", "Authorization: Bearer $BearerToken")
        }
        if ($BasicAuth) {
            $argsList += @("-u", $BasicAuth)
        }
        foreach ($key in $Headers.Keys) {
            $argsList += @("-H", "${key}: $($Headers[$key])")
        }
        if ($FormFields) {
            $argsList += @("-H", "Content-Type: application/x-www-form-urlencoded")
            foreach ($fk in $FormFields.Keys) {
                $argsList += @("--data-urlencode", "${fk}=$($FormFields[$fk])")
            }
        } elseif ($BodyJson -ne "") {
            $tmpFile = [System.IO.Path]::GetTempFileName()
            $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
            [System.IO.File]::WriteAllText($tmpFile, $BodyJson, $utf8NoBom)
            $argsList += @("-H", "Content-Type: application/json", "--data-binary", "@$tmpFile")
        }
        $argsList += $Url

        $raw = & curl.exe @argsList
        if ($LASTEXITCODE -ne 0) {
            throw "curl failed (exit $LASTEXITCODE) calling $Method $Url"
        }
        $lines = @($raw)
        if ($lines.Count -eq 1) {
            $lines = $lines[0] -split "`n"
        }
        $status = [int]$lines[-1].Trim()
        $body = if ($lines.Count -gt 1) { ($lines[0..($lines.Count - 2)] -join "`n").Trim() } else { "" }
        $parsed = $null
        if ($body -and ($body.StartsWith("{") -or $body.StartsWith("["))) {
            try { $parsed = $body | ConvertFrom-Json } catch { $parsed = $null }
        }
        return @{ Status = $status; RawBody = $body; Json = $parsed }
    } finally {
        if ($tmpFile -and (Test-Path $tmpFile)) { Remove-Item $tmpFile -Force }
    }
}

function Invoke-MgmtSql {
    param([string]$Sql)
    $out = docker exec -e "PGPASSWORD=$mgmtDbPass" sso-postgres psql -U $mgmtDbUser -d management -v ON_ERROR_STOP=1 -tA -c $Sql
    if ($LASTEXITCODE -ne 0) {
        throw "psql (management) failed running SQL: $Sql"
    }
    return ($out | Out-String).Trim()
}

function Invoke-CrmSql {
    param([string]$Sql)
    $out = docker exec -e "PGPASSWORD=$crmDbPass" sso-postgres psql -U $crmDbUser -d demo_crm -v ON_ERROR_STOP=1 -tA -c $Sql
    if ($LASTEXITCODE -ne 0) {
        throw "psql (demo_crm) failed running SQL: $Sql"
    }
    return ($out | Out-String).Trim()
}

function Invoke-QSystemSql {
    param([string]$Sql)
    $out = docker exec -e "PGPASSWORD=postgres" qsystem-pilot-postgres-1 psql -U qsystem -d qsystem -v ON_ERROR_STOP=1 -tA -c $Sql
    if ($LASTEXITCODE -ne 0) {
        throw "psql (qsystem) failed running SQL: $Sql"
    }
    return ($out | Out-String).Trim()
}

function Get-KeycloakMasterToken {
    $kcAdminJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json secret/sso/keycloak/admin | ConvertFrom-Json
    $tokenResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=password" `
        --data-urlencode "client_id=admin-cli" `
        --data-urlencode "username=$($kcAdminJson.data.data.username)" `
        --data-urlencode "password=$($kcAdminJson.data.data.password)" `
        "$httpsBase/realms/master/protocol/openid-connect/token" | ConvertFrom-Json
    if (-not $tokenResp.access_token) {
        throw "Failed to get Keycloak master admin token"
    }
    return [string]$tokenResp.access_token
}

function Remove-KcClientByClientId {
    param([string]$MasterToken, [string]$Realm, [string]$ClientId)
    $res = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/$Realm/clients?clientId=$ClientId" -HostHeader $kcHost -BearerToken $MasterToken
    if ($res.Status -eq 200 -and $res.Json) {
        foreach ($c in @($res.Json)) {
            if ($c.clientId -eq $ClientId -and $c.id) {
                Invoke-Http -Method "DELETE" -Url "$httpsBase/admin/realms/$Realm/clients/$($c.id)" -HostHeader $kcHost -BearerToken $MasterToken | Out-Null
            }
        }
    }
}

function Remove-KcUserByUsername {
    param([string]$MasterToken, [string]$Realm, [string]$Username)
    $res = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/$Realm/users?username=$Username&exact=true" -HostHeader $kcHost -BearerToken $MasterToken
    if ($res.Status -eq 200 -and $res.Json) {
        foreach ($u in @($res.Json)) {
            if ($u.id) {
                Invoke-Http -Method "DELETE" -Url "$httpsBase/admin/realms/$Realm/users/$($u.id)" -HostHeader $kcHost -BearerToken $MasterToken | Out-Null
            }
        }
    }
}

function Provision-E2eServiceAccountAdmin {
    param([string]$MasterToken, [string]$ClientId, [string]$ClientSecret, [string]$Email)
    Remove-KcClientByClientId -MasterToken $MasterToken -Realm "platform" -ClientId $ClientId

    $nowEpoch = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $clientPayload = @{
        clientId                  = $ClientId
        name                      = "Phase 3 E2E Temporary Global Admin ($ClientId)"
        enabled                   = $true
        protocol                  = "openid-connect"
        publicClient              = $false
        secret                    = $ClientSecret
        standardFlowEnabled       = $false
        implicitFlowEnabled       = $false
        directAccessGrantsEnabled = $false
        serviceAccountsEnabled    = $true
        fullScopeAllowed          = $false
        defaultClientScopes       = @("basic", "profile", "email", "acr", "sso:admin")
        optionalClientScopes      = @()
        protocolMappers           = @(
            @{
                name            = "e2e-auth-time"
                protocol        = "openid-connect"
                protocolMapper  = "oidc-hardcoded-claim-mapper"
                consentRequired = $false
                config          = @{
                    "claim.name"           = "auth_time"
                    "claim.value"          = "$nowEpoch"
                    "jsonType.label"       = "long"
                    "id.token.claim"       = "true"
                    "access.token.claim"   = "true"
                    "userinfo.token.claim" = "false"
                }
            }
        )
    } | ConvertTo-Json -Depth 6 -Compress

    $createRes = Invoke-Http -Method "POST" -Url "$httpsBase/admin/realms/platform/clients" -HostHeader $kcHost -BearerToken $MasterToken -BodyJson $clientPayload
    if ($createRes.Status -lt 200 -or $createRes.Status -ge 300) {
        throw "Failed to create E2E admin client $ClientId (HTTP $($createRes.Status)): $($createRes.RawBody)"
    }

    $tokResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=client_credentials" `
        --data-urlencode "client_id=$ClientId" `
        --data-urlencode "client_secret=$ClientSecret" `
        "$httpsBase/realms/platform/protocol/openid-connect/token" | ConvertFrom-Json

    if (-not $tokResp.access_token) {
        throw "Failed to acquire client_credentials token for $ClientId"
    }

    $payload = Decode-JwtPart ($tokResp.access_token.Split(".")[1])
    $iss = [string]$payload.iss
    $sub = [string]$payload.sub

    $bindingId = [guid]::NewGuid().ToString()
    Invoke-MgmtSql @"
DELETE FROM admin_bindings WHERE email = '$Email' OR (issuer = '$iss' AND subject = '$sub');
INSERT INTO admin_bindings (id, issuer, subject, email, role, tenant_id, active, created_at)
VALUES ('$bindingId', '$iss', '$sub', '$Email', 'GLOBAL_ADMIN', NULL, TRUE, NOW());
"@ | Out-Null

    return @{ Token = [string]$tokResp.access_token; Issuer = $iss; Subject = $sub; Email = $Email }
}

function Mint-RealKeycloakSignedJwt {
    param(
        [string]$MasterToken,
        [string]$Realm,
        [string]$HelperClientId,
        [string]$TargetAudience,
        [string]$Subject,
        [string]$SessionId = "",
        [switch]$AsBackchannelLogoutToken
    )
    Remove-KcClientByClientId -MasterToken $MasterToken -Realm $Realm -ClientId $HelperClientId
    $secret = "e2e-p3-tok-" + ([guid]::NewGuid().ToString("N"))

    $mappers = @(
        @{
            name            = "e2e-aud"
            protocol        = "openid-connect"
            protocolMapper  = "oidc-audience-mapper"
            consentRequired = $false
            config          = @{
                "included.custom.audience" = $TargetAudience
                "id.token.claim"           = "false"
                "access.token.claim"       = "true"
            }
        },
        @{
            name            = "e2e-sub"
            protocol        = "openid-connect"
            protocolMapper  = "oidc-hardcoded-claim-mapper"
            consentRequired = $false
            config          = @{
                "claim.name"           = "sub"
                "claim.value"          = $Subject
                "jsonType.label"       = "String"
                "id.token.claim"       = "false"
                "access.token.claim"   = "true"
                "userinfo.token.claim" = "false"
            }
        }
    )

    if ($SessionId) {
        $mappers += @{
            name            = "e2e-sid"
            protocol        = "openid-connect"
            protocolMapper  = "oidc-hardcoded-claim-mapper"
            consentRequired = $false
            config          = @{
                "claim.name"           = "sid"
                "claim.value"          = $SessionId
                "jsonType.label"       = "String"
                "id.token.claim"       = "false"
                "access.token.claim"   = "true"
                "userinfo.token.claim" = "false"
            }
        }
    }

    if ($AsBackchannelLogoutToken) {
        $mappers += @{
            name            = "e2e-logout-events"
            protocol        = "openid-connect"
            protocolMapper  = "oidc-hardcoded-claim-mapper"
            consentRequired = $false
            config          = @{
                "claim.name"           = "events"
                "claim.value"          = '{"http://schemas.openid.net/event/backchannel-logout":{}}'
                "jsonType.label"       = "JSON"
                "id.token.claim"       = "false"
                "access.token.claim"   = "true"
                "userinfo.token.claim" = "false"
            }
        }
    }

    # Omit 'basic' scope so built-in sub mapper doesn't clobber our hardcoded subject, and keep zero roles!
    $clientPayload = @{
        clientId                  = $HelperClientId
        name                      = "Phase 3 E2E Real RS256 Token Helper ($HelperClientId)"
        enabled                   = $true
        protocol                  = "openid-connect"
        publicClient              = $false
        secret                    = $secret
        standardFlowEnabled       = $false
        implicitFlowEnabled       = $false
        directAccessGrantsEnabled = $false
        serviceAccountsEnabled    = $true
        fullScopeAllowed          = $false
        defaultClientScopes       = @()
        optionalClientScopes      = @()
        protocolMappers           = $mappers
    } | ConvertTo-Json -Depth 6 -Compress

    $createRes = Invoke-Http -Method "POST" -Url "$httpsBase/admin/realms/$Realm/clients" -HostHeader $kcHost -BearerToken $MasterToken -BodyJson $clientPayload
    if ($createRes.Status -lt 200 -or $createRes.Status -ge 300) {
        throw "Failed to create token helper client $HelperClientId (HTTP $($createRes.Status)): $($createRes.RawBody)"
    }

    $tokResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=client_credentials" `
        --data-urlencode "client_id=$HelperClientId" `
        --data-urlencode "client_secret=$secret" `
        "$httpsBase/realms/$Realm/protocol/openid-connect/token" | ConvertFrom-Json

    if (-not $tokResp.access_token) {
        throw "Failed to mint RS256 token via $HelperClientId"
    }
    return [string]$tokResp.access_token
}

function Register-And-Activate-App {
    param(
        [string]$TenantId,
        [string]$AppCode,
        [string]$ClientId,
        [string]$DisplayName,
        [string]$OwnerEmail,
        [string]$Fqdn,
        [string[]]$RedirectUris,
        [string]$BackchannelLogoutUri,
        [string[]]$ServiceCidrs,
        [string]$HealthPath,
        [string]$OpSuffix,
        [hashtable]$MakerAdmin,
        [hashtable]$CheckerAdmin,
        [string]$MasterToken
    )
    $regBody = @{
        tenantId             = $TenantId
        appCode              = $AppCode
        environment          = "DEV"
        clientId             = $ClientId
        displayName          = $DisplayName
        ownerEmail           = $OwnerEmail
        fqdn                 = $Fqdn
        redirectUris         = $RedirectUris
        backchannelLogoutUri = $BackchannelLogoutUri
        probeExemptNa        = $true
        serviceCidrs         = $ServiceCidrs
        port                 = 443
        healthPath           = $HealthPath
        operationId          = "e2e-p3-reg-$AppCode-$OpSuffix"
    } | ConvertTo-Json -Depth 4 -Compress

    $regRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps" -HostHeader $adminHost -BearerToken $MakerAdmin.Token -BodyJson $regBody
    Assert-Equal "[$ClientId] POST /api/v1/admin/apps returns 202 Accepted" $regRes.Status 202
    $appId = [string]$regRes.Json.app.id
    $approvalId = [string]$regRes.Json.approvalRequestId
    $approvalVer = [long]$regRes.Json.approvalVersion

    $approveBody = @{ expectedVersion = $approvalVer; reason = "Approve $ClientId for Phase 3 E2E" } | ConvertTo-Json -Compress
    $approveRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/approvals/$approvalId/approve" -HostHeader $adminHost -BearerToken $CheckerAdmin.Token -BodyJson $approveBody
    Assert-Equal "[$ClientId] Peer approval of APP_REGISTER returns 200" $approveRes.Status 200

    # Verify REGISTERED & disabled in Keycloak with directAccessGrantsEnabled=false
    $kcClientRes = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/clients?clientId=$ClientId" -HostHeader $kcHost -BearerToken $MasterToken
    $kcClient = @($kcClientRes.Json)[0]
    Assert-True "[$ClientId] Keycloak client provisioned in cty-b" ($null -ne $kcClient) "Missing Keycloak client"
    Assert-Equal "[$ClientId] Initial Keycloak client enabled=false" $kcClient.enabled $false
    Assert-Equal "[$ClientId] Keycloak directAccessGrantsEnabled=false" $kcClient.directAccessGrantsEnabled $false

    # One-time Vault secret handoff
    $handoffRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$appId/secret-handoff" -HostHeader $adminHost -BearerToken $MakerAdmin.Token
    Assert-Equal "[$ClientId] Vault secret-handoff returns 200" $handoffRes.Status 200
    $clientSecret = [string]$handoffRes.Json.clientSecret
    Assert-True "[$ClientId] Vault secret-handoff returned non-empty clientSecret" (-not [string]::IsNullOrEmpty($clientSecret)) "Empty clientSecret"

    # Reload version -> promote PILOT -> activate ACTIVE
    $appsRes = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/admin/apps?tenantId=$TenantId" -HostHeader $adminHost -BearerToken $MakerAdmin.Token
    $appObj = @($appsRes.Json) | Where-Object { $_.id -eq $appId } | Select-Object -First 1
    Assert-Equal "[$ClientId] App status before pilot is REGISTERED" $appObj.status "REGISTERED"

    $pilotBody = @{ expectedVersion = [long]$appObj.version } | ConvertTo-Json -Compress
    $pilotRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$appId/promote-pilot" -HostHeader $adminHost -BearerToken $MakerAdmin.Token -BodyJson $pilotBody
    Assert-Equal "[$ClientId] Promote to PILOT returns 200" $pilotRes.Status 200
    Assert-Equal "[$ClientId] App status is PILOT" $pilotRes.Json.status "PILOT"

    $actBody = @{ expectedVersion = [long]$pilotRes.Json.version } | ConvertTo-Json -Compress
    $actRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$appId/activate" -HostHeader $adminHost -BearerToken $MakerAdmin.Token -BodyJson $actBody
    Assert-Equal "[$ClientId] Activate to ACTIVE returns 200" $actRes.Status 200
    Assert-Equal "[$ClientId] App status is ACTIVE" $actRes.Json.status "ACTIVE"

    $kcActiveRes = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/clients?clientId=$ClientId" -HostHeader $kcHost -BearerToken $MasterToken
    $kcActive = @($kcActiveRes.Json)[0]
    Assert-Equal "[$ClientId] Active Keycloak client enabled=true" $kcActive.enabled $true
    Assert-Equal "[$ClientId] Active Keycloak client directAccessGrantsEnabled=false" $kcActive.directAccessGrantsEnabled $false

    return @{ AppId = $appId; ClientSecret = $clientSecret }
}

Write-Host "=== Phase 3 Live Acceptance Matrix E2E Verification (Enterprise SSO + demo-crm + QSystem) ==="

$runRand = ([guid]::NewGuid().ToString("N")).Substring(0, 6)
$e2eEmployeeCode = "NV-P3-001"
$e2eAdmin1ClientId = "e2e-p3-admin-1"
$e2eAdmin2ClientId = "e2e-p3-admin-2"
$demoCrmClientId = "demo-crm"
$qsystemClientId = "qsystem-pilot"
$helperClients = @(
    "e2e-p3-tok-crm",
    "e2e-p3-tok-qsys",
    "e2e-p3-tok-crm-admin",
    "e2e-p3-tok-crm-bcl",
    "e2e-p3-tok-qsys-bcl",
    "e2e-p3-logout-crm",
    "e2e-p3-logout-qsys"
)
$qsystemPidFile = Join-Path $env:TEMP "qsystem-pilot-e2e-$runRand.pid"
$masterToken = $null
$qsystemStarted = $false
$demoCrmAppId = $null
$qsystemAppId = $null
$userSub = $null
$qsystemUserId = "e2e-p3-qsys-user-$runRand"

try {
    # ------------------------------------------------------------------
    # 1. Live Stack, TLS Ingress Health, App Registration & QSystem Pilot Startup
    # ------------------------------------------------------------------
    Write-Host "`n--- 1. Live Stack & TLS Ingress Health + App Registration ---"
    $crmDirectHealth = Invoke-Http -Method "GET" -Url "http://127.0.0.1:8083/actuator/health"
    Assert-Equal "demo-crm direct /actuator/health HTTP status" $crmDirectHealth.Status 200
    Assert-Equal "demo-crm direct /actuator/health status" $crmDirectHealth.Json.status "UP"

    $crmIngressHealth = Invoke-Http -Method "GET" -Url "$httpsBase/actuator/health" -HostHeader $crmHost
    Assert-Equal "https://crm.sso.local/actuator/health via Nginx HTTP status" $crmIngressHealth.Status 200
    Assert-Equal "https://crm.sso.local/actuator/health status" $crmIngressHealth.Json.status "UP"

    $erpPlaceholder = Invoke-Http -Method "GET" -Url "$httpsBase/" -HostHeader "erp.sso.local"
    Assert-Equal "https://erp.sso.local/ remains 503 placeholder" $erpPlaceholder.Status 503

    $masterToken = Get-KeycloakMasterToken

    # Ensure cty-b tenant exists in management DB
    $ctyBSeedId = [guid]::NewGuid().ToString()
    Invoke-MgmtSql @"
INSERT INTO tenants (id, slug, display_name, isolation_mode, issuer_url, keycloak_endpoint, vault_secret_path, status, legal_hold, version, created_at, updated_at)
VALUES ('$ctyBSeedId', 'cty-b', 'Cong ty B', 'LOGICAL_REALM', 'https://login.sso.local/realms/cty-b', 'http://sso-keycloak:8080', 'sso/tenants/cty-b/clients/admin-portal', 'ACTIVE', FALSE, 0, NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;
"@ | Out-Null
    $ctyBTenantId = Invoke-MgmtSql "SELECT id FROM tenants WHERE slug = 'cty-b';"
    Assert-True "cty-b tenant exists in management DB" (-not [string]::IsNullOrEmpty($ctyBTenantId)) "Missing cty-b tenant"

    # Clean stale leftovers from any prior interrupted run
    Remove-KcUserByUsername -MasterToken $masterToken -Realm "cty-b" -Username $e2eEmployeeCode
    Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $demoCrmClientId
    Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $qsystemClientId
    foreach ($hc in $helperClients) {
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $hc
    }
    Invoke-MgmtSql @"
DELETE FROM event_deliveries WHERE application_id IN (SELECT id FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId'));
DELETE FROM app_ip_configs WHERE application_id IN (SELECT id FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId'));
DELETE FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId');
DELETE FROM identity_records WHERE employee_code = '$e2eEmployeeCode';
"@ | Out-Null
    Invoke-CrmSql @"
DELETE FROM crm_grant_requests;
DELETE FROM crm_grants;
DELETE FROM crm_revoked_sessions;
DELETE FROM crm_processed_events;
DELETE FROM crm_local_users;
UPDATE crm_customers SET status = 'PENDING', approved_by = NULL WHERE code IN ('CUST-B01-20M', 'CUST-B01-60M', 'CUST-B02-10M');
"@ | Out-Null

    $admin1 = Provision-E2eServiceAccountAdmin -MasterToken $masterToken -ClientId $e2eAdmin1ClientId -ClientSecret "e2e-p3-admin1-$runRand" -Email "e2e-p3-admin-1@sso.local"
    $admin2 = Provision-E2eServiceAccountAdmin -MasterToken $masterToken -ClientId $e2eAdmin2ClientId -ClientSecret "e2e-p3-admin2-$runRand" -Email "e2e-p3-admin-2@sso.local"

    $crmReg = Register-And-Activate-App `
        -TenantId $ctyBTenantId `
        -AppCode "demo-crm" `
        -ClientId $demoCrmClientId `
        -DisplayName "Demo CRM Pilot" `
        -OwnerEmail "crm-owner@cty-b.local" `
        -Fqdn "crm.sso.local" `
        -RedirectUris @("https://crm.sso.local/login/oauth2/code/sso") `
        -BackchannelLogoutUri "https://crm.sso.local/api/sso/backchannel-logout" `
        -ServiceCidrs @("10.20.20.10/32") `
        -HealthPath "/actuator/health" `
        -OpSuffix $runRand `
        -MakerAdmin $admin1 `
        -CheckerAdmin $admin2 `
        -MasterToken $masterToken
    $demoCrmAppId = $crmReg.AppId

    $qsysReg = Register-And-Activate-App `
        -TenantId $ctyBTenantId `
        -AppCode "qsystem" `
        -ClientId $qsystemClientId `
        -DisplayName "QSystem ERP Pilot" `
        -OwnerEmail "qsystem-owner@cty-b.local" `
        -Fqdn "qsystem.sso.local" `
        -RedirectUris @("https://qsystem.sso.local/api/v1/auth/sso/callback") `
        -BackchannelLogoutUri "https://qsystem.sso.local/api/v1/auth/sso/backchannel-logout" `
        -ServiceCidrs @("10.20.20.20/32") `
        -HealthPath "/health/live" `
        -OpSuffix $runRand `
        -MakerAdmin $admin1 `
        -CheckerAdmin $admin2 `
        -MasterToken $masterToken
    $qsystemAppId = $qsysReg.AppId
    $qsystemSecret = $qsysReg.ClientSecret

    # Align sso-demo-crm container's CRM_SSO_APPLICATION_ID with registered applications.id UUID
    Write-Host "[INFO] Recreating sso-demo-crm with registered CRM_SSO_APPLICATION_ID=$demoCrmAppId..."
    $prevDemoCrmAppId = $env:DEMO_CRM_APP_ID
    try {
        $env:DEMO_CRM_APP_ID = $demoCrmAppId
        & docker compose -f $composeFile up -d --no-deps --wait demo-crm
        if ($LASTEXITCODE -ne 0) {
            throw "Failed to recreate sso-demo-crm with registered application ID"
        }
    } finally {
        if ($null -eq $prevDemoCrmAppId) { Remove-Item Env:DEMO_CRM_APP_ID -ErrorAction SilentlyContinue }
        else { $env:DEMO_CRM_APP_ID = $prevDemoCrmAppId }
    }

    $crmSyncedHealth = Invoke-Http -Method "GET" -Url "$httpsBase/actuator/health" -HostHeader $crmHost
    Assert-Equal "https://crm.sso.local/actuator/health after UUID sync" $crmSyncedHealth.Status 200

    # Launch live QSystem API with registered SSO_APP_ID and Vault OIDC_CLIENT_SECRET
    & $startQSystemScript `
        -SsoAppId $qsystemAppId `
        -OidcClientId $qsystemClientId `
        -OidcClientSecret $qsystemSecret `
        -TenantSlug "cty-b" `
        -PidFile $qsystemPidFile `
        -RestartIfRunning
    if ($LASTEXITCODE -ne 0) {
        throw "start-qsystem-pilot.ps1 failed with exit code $LASTEXITCODE"
    }
    $qsystemStarted = $true

    $qsysHealth = Invoke-Http -Method "GET" -Url "$httpsBase/health/live" -HostHeader $qsystemHost
    Assert-Equal "https://qsystem.sso.local/health/live via Nginx HTTP status" $qsysHealth.Status 200
    Assert-Equal "https://qsystem.sso.local/health/live status" $qsysHealth.Json.status "live"

    $qsysProviders = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/auth/sso/providers" -HostHeader $qsystemHost
    Assert-Equal "https://qsystem.sso.local/api/v1/auth/sso/providers HTTP status" $qsysProviders.Status 200
    Assert-True "QSystem SSO providers lists https://login.sso.local/realms/cty-b" `
        (@($qsysProviders.Json.providers | Where-Object { $_.issuer -eq "https://login.sso.local/realms/cty-b" }).Count -gt 0) `
        "providers=$($qsysProviders.RawBody)"

    # Verify RabbitMQ queues for BOTH QSystem and demo-crm are active with consumers
    # (RabbitMQ Management API updates queue stats on a 5s interval for newly declared queues)
    $rmqAuth = "${rmqUser}:${rmqPass}"
    $qsysQueue = $null
    $qsysConsumers = 0
    for ($i = 0; $i -lt 12; $i++) {
        $qsysQueue = Invoke-Http -Method "GET" -Url "http://127.0.0.1:15672/api/queues/%2F/sso.app.qsystem.events" -BasicAuth $rmqAuth
        if ($qsysQueue.Status -eq 200 -and $null -ne $qsysQueue.Json.consumers -and [int]$qsysQueue.Json.consumers -ge 1) {
            $qsysConsumers = [int]$qsysQueue.Json.consumers
            break
        }
        Start-Sleep -Seconds 1
    }
    Assert-Equal "RabbitMQ sso.app.qsystem.events queue exists" $qsysQueue.Status 200
    Assert-True "RabbitMQ sso.app.qsystem.events has active consumer" ($qsysConsumers -ge 1) "consumers=$qsysConsumers"

    $crmQueue = $null
    $crmConsumers = 0
    for ($i = 0; $i -lt 12; $i++) {
        $crmQueue = Invoke-Http -Method "GET" -Url "http://127.0.0.1:15672/api/queues/%2F/sso.app.crm.events" -BasicAuth $rmqAuth
        if ($crmQueue.Status -eq 200 -and $null -ne $crmQueue.Json.consumers -and [int]$crmQueue.Json.consumers -ge 1) {
            $crmConsumers = [int]$crmQueue.Json.consumers
            break
        }
        Start-Sleep -Seconds 1
    }
    Assert-Equal "RabbitMQ sso.app.crm.events queue exists" $crmQueue.Status 200
    Assert-True "RabbitMQ sso.app.crm.events has active consumer" ($crmConsumers -ge 1) "consumers=$crmConsumers"

    # ------------------------------------------------------------------
    # 2. HRM User Creation & Zero Default Grants (H07, H15)
    # ------------------------------------------------------------------
    Write-Host "`n--- 2. HRM User Creation & Zero Default Grants (H07, H15) ---"
    $hrmClientSecretJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json secret/sso/platform/hrm-sync | ConvertFrom-Json
    $hrmHmacJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json secret/sso/hrm/hmac | ConvertFrom-Json
    $hrmSigningKey = [string]$hrmHmacJson.data.data.signing_key

    $hrmTokenResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=client_credentials" `
        --data-urlencode "client_id=$($hrmClientSecretJson.data.data.client_id)" `
        --data-urlencode "client_secret=$($hrmClientSecretJson.data.data.client_secret)" `
        --data-urlencode "scope=hrm:sync" `
        "$httpsBase/realms/platform/protocol/openid-connect/token" | ConvertFrom-Json
    $hrmToken = [string]$hrmTokenResp.access_token
    Assert-True "HRM client_credentials token acquired" (-not [string]::IsNullOrEmpty($hrmToken)) "Empty HRM token"

    function Send-HrmEvent {
        param([hashtable]$PayloadObj, [string]$IdempotencyKey)
        $json = $PayloadObj | ConvertTo-Json -Depth 4 -Compress
        $bytes = (New-Object System.Text.UTF8Encoding($false)).GetBytes($json)
        $sig = "sha256=$(Compute-HmacSha256Hex -SecretKey $hrmSigningKey -PayloadBytes $bytes)"
        return Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/hrm/identity-events" -HostHeader $adminHost -BearerToken $hrmToken `
            -Headers @{ "X-HRM-Signature" = $sig; "Idempotency-Key" = $IdempotencyKey } -BodyJson $json
    }

    $createHrmRes = Send-HrmEvent -IdempotencyKey "e2e-p3-create-$runRand" -PayloadObj @{
        operationId   = "e2e-p3-create-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 1
        eventType     = "USER_CREATED"
        email         = "nv.p3.001@cty-b.local"
        firstName     = "Nguyen"
        lastName      = "Phase Three"
    }
    Assert-Equal "HRM USER_CREATED for NV-P3-001 HTTP status" $createHrmRes.Status 200
    Assert-Equal "HRM USER_CREATED outcome" $createHrmRes.Json.outcome "PROCESSED"
    $userIss = [string]$createHrmRes.Json.issuer
    $userSub = [string]$createHrmRes.Json.subject
    $createEventId = [string]$createHrmRes.Json.outboxEventId
    Assert-Equal "HRM USER_CREATED issuer" $userIss "https://login.sso.local/realms/cty-b"
    Assert-True "HRM USER_CREATED returned Keycloak subject" (-not [string]::IsNullOrEmpty($userSub)) "Empty subject"

    # Wait for initial USER_CREATED event to be published and ACKed by both demo-crm and QSystem
    $createAcked = $false
    for ($i = 0; $i -lt 20; $i++) {
        $pendingCnt = Invoke-MgmtSql "SELECT COUNT(*) FROM event_deliveries WHERE event_id = '$createEventId' AND status <> 'ACKED';"
        if ($pendingCnt -eq "0") { $createAcked = $true; break }
        Start-Sleep -Seconds 1
    }
    Assert-True "USER_CREATED outbox event ACKed by both demo-crm and QSystem" $createAcked "event_id=$createEventId still pending"

    # Mint real Keycloak-signed RS256 Access Tokens for NV-P3-001 (directAccessGrantsEnabled=false preserved on both apps!)
    $e2eSid = "sid-p3-$runRand"
    $crmAdminSub = "crm-admin-sub-$runRand"

    $crmUserToken = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p3-tok-crm" -TargetAudience "demo-crm" -Subject $userSub -SessionId $e2eSid
    $qsysUserToken = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p3-tok-qsys" -TargetAudience "qsystem-pilot" -Subject $userSub -SessionId $e2eSid
    $crmAdminToken = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p3-tok-crm-admin" -TargetAudience "demo-crm" -Subject $crmAdminSub -SessionId "sid-crm-admin-$runRand"

    $crmHdr = Decode-JwtPart ($crmUserToken.Split(".")[0])
    $crmPay = Decode-JwtPart ($crmUserToken.Split(".")[1])
    $qsysPay = Decode-JwtPart ($qsysUserToken.Split(".")[1])

    Assert-Equal "demo-crm Access Token alg is RS256" $crmHdr.alg "RS256"
    Assert-Equal "demo-crm Access Token sub matches NV-P3-001" $crmPay.sub $userSub
    Assert-True "demo-crm Access Token aud includes demo-crm" ($crmPay.aud -contains "demo-crm" -or $crmPay.aud -eq "demo-crm") "aud=$($crmPay.aud)"
    Assert-True "demo-crm Access Token carries ZERO business roles" ($null -eq $crmPay.realm_access -and $null -eq $crmPay.resource_access) "Unexpected role claims"

    Assert-Equal "qsystem-pilot Access Token sub matches NV-P3-001" $qsysPay.sub $userSub
    Assert-True "qsystem-pilot Access Token aud includes qsystem-pilot" ($qsysPay.aud -contains "qsystem-pilot" -or $qsysPay.aud -eq "qsystem-pilot") "aud=$($qsysPay.aud)"
    Assert-True "qsystem-pilot Access Token carries ZERO business roles" ($null -eq $qsysPay.realm_access -and $null -eq $qsysPay.resource_access) "Unexpected role claims"

    # Zero default permissions on BOTH apps before local grant / link (H07, H15)
    $crmZeroRes = Invoke-Http -Method "GET" -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "demo-crm GET /api/customers returns 403 before local grant (zero default permissions)" $crmZeroRes.Status 403

    $qsysZeroRes = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysUserToken
    Assert-Equal "QSystem GET /api/v1/auth/sso/verify-bearer returns 403 before local link (zero default permissions)" $qsysZeroRes.Status 403

    # ------------------------------------------------------------------
    # 3. Cross-App Audience Isolation (H16)
    # ------------------------------------------------------------------
    Write-Host "`n--- 3. Cross-App Audience Isolation (H16) ---"
    $crossCrmRes = Invoke-Http -Method "GET" -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $qsysUserToken
    Assert-Equal "demo-crm rejects qsystem-pilot token with 401 (cross-app aud isolation)" $crossCrmRes.Status 401

    $crossQsysRes = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $crmUserToken
    Assert-Equal "QSystem rejects demo-crm token with 401 (cross-app aud isolation)" $crossQsysRes.Status 401

    # ------------------------------------------------------------------
    # 4. Local RBAC/ABAC & Grant TTL Independence on demo-crm (H15, H17)
    # ------------------------------------------------------------------
    Write-Host "`n--- 4. Local RBAC/ABAC & Grant TTL Independence on demo-crm (H15, H17) ---"
    # Bootstrap local CRM admin in dev profile
    $adminSeedBody = @{
        subject    = $crmAdminSub
        isCrmAdmin = $true
    } | ConvertTo-Json -Compress
    $adminSeedRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/grants/direct" -HostHeader $crmHost -BearerToken $crmAdminToken -BodyJson $adminSeedBody
    Assert-Equal "demo-crm bootstrap local CRM admin returns 201" $adminSeedRes.Status 201

    # Seed customer.read (1h) + customer.approve (branch=B01, maxAmount=50M, validUntil=now+4s)
    $readValidUntil = [DateTimeOffset]::UtcNow.AddHours(1).ToString("o")
    $readGrantBody = @{
        subject    = $userSub
        permission = "customer.read"
        validUntil = $readValidUntil
    } | ConvertTo-Json -Compress
    $readGrantRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/grants/direct" -HostHeader $crmHost -BearerToken $crmAdminToken -BodyJson $readGrantBody
    Assert-Equal "demo-crm seed customer.read grant returns 201" $readGrantRes.Status 201

    $shortValidUntil = [DateTimeOffset]::UtcNow.AddSeconds(4).ToString("o")
    $approveGrantBody = @{
        subject    = $userSub
        permission = "customer.approve"
        branch     = "B01"
        maxAmount  = 50000000
        validUntil = $shortValidUntil
    } | ConvertTo-Json -Compress
    $approveGrantRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/grants/direct" -HostHeader $crmHost -BearerToken $crmAdminToken -BodyJson $approveGrantBody
    Assert-Equal "demo-crm seed ABAC customer.approve grant (TTL=4s) returns 201" $approveGrantRes.Status 201
    $approveGrantId = [string]$approveGrantRes.Json.id

    $approveOkRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/customers/CUST-B01-20M/approve" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "demo-crm ABAC approve CUST-B01-20M (branch=B01, 20M<=50M) returns 200" $approveOkRes.Status 200

    $approveBranchDeny = Invoke-Http -Method "POST" -Url "$httpsBase/api/customers/CUST-B02-10M/approve" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "demo-crm ABAC deny CUST-B02-10M (wrong branch B02) returns 403" $approveBranchDeny.Status 403

    $approveAmtDeny = Invoke-Http -Method "POST" -Url "$httpsBase/api/customers/CUST-B01-60M/approve" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "demo-crm ABAC deny CUST-B01-60M (60M > 50M limit) returns 403" $approveAmtDeny.Status 403

    Write-Host "[INFO] Waiting 5s for customer.approve grant TTL to expire while JWT remains valid..."
    Start-Sleep -Seconds 5
    $approveExpiredRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/customers/CUST-B01-20M/approve" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "demo-crm expired grant denied with 403 while JWT is still valid (H17)" $approveExpiredRes.Status 403

    # Extend expired grant -> SAME JWT immediately returns 200
    $extendedUntil = [DateTimeOffset]::UtcNow.AddHours(1).ToString("o")
    $extendBody = @{ validUntil = $extendedUntil } | ConvertTo-Json -Compress
    $extendRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/grants/$approveGrantId/extend" -HostHeader $crmHost -BearerToken $crmAdminToken -BodyJson $extendBody
    Assert-Equal "demo-crm extend grant returns 200" $extendRes.Status 200

    $approveAfterExtend = Invoke-Http -Method "POST" -Url "$httpsBase/api/customers/CUST-B01-20M/approve" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "demo-crm SAME JWT succeeds with 200 immediately after grant extend" $approveAfterExtend.Status 200

    # Revoke grant -> SAME JWT immediately returns 403, and extending revoked grant returns 409
    $revokeRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/grants/$approveGrantId/revoke" -HostHeader $crmHost -BearerToken $crmAdminToken
    Assert-Equal "demo-crm revoke grant returns 200" $revokeRes.Status 200

    $approveAfterRevoke = Invoke-Http -Method "POST" -Url "$httpsBase/api/customers/CUST-B01-20M/approve" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "demo-crm SAME JWT denied with 403 immediately after grant revoke" $approveAfterRevoke.Status 403

    $extendRevokedRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/grants/$approveGrantId/extend" -HostHeader $crmHost -BearerToken $crmAdminToken -BodyJson $extendBody
    Assert-Equal "demo-crm extending revoked grant rejected with 409 Conflict (H17)" $extendRevokedRes.Status 409

    # ------------------------------------------------------------------
    # 5. QSystem Active Link & Offline demo-crm Lifecycle Convergence (H08, H20)
    # ------------------------------------------------------------------
    Write-Host "`n--- 5. QSystem Active Link & Offline demo-crm Lifecycle Convergence (H08, H20) ---"
    # Pre-provision local QSystem user + link (iss, sub) in QSystem Postgres
    Invoke-QSystemSql @"
DELETE FROM sso_identity_links WHERE issuer = '$userIss' AND subject = '$userSub';
DELETE FROM users WHERE id = '$qsystemUserId' OR email IN ('nv.p3.001@cty-b.local', 'nv.p3.001.renamed@cty-b.local');
INSERT INTO users (id, email, name, password_hash, role, status, created_at, updated_at)
VALUES ('$qsystemUserId', 'nv.p3.001@cty-b.local', 'Nguyen Phase Three', 'sso-only-no-local-password', 'EMPLOYEE', 'ACTIVE', NOW(), NOW());
INSERT INTO sso_identity_links (id, issuer, subject, user_id, tenant_slug, last_event_version, sso_disabled, created_at, updated_at)
VALUES ('link-p3-$runRand', '$userIss', '$userSub', '$qsystemUserId', 'cty-b', 1, FALSE, NOW(), NOW());
"@ | Out-Null

    $qsysLinkedRes = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysUserToken
    Assert-Equal "QSystem GET /api/v1/auth/sso/verify-bearer returns 200 after local link" $qsysLinkedRes.Status 200
    Assert-Equal "QSystem verified local role is EMPLOYEE" $qsysLinkedRes.Json.role "EMPLOYEE"

    $crmReadActiveRes = Invoke-Http -Method "GET" -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "demo-crm GET /api/customers returns 200 with customer.read grant" $crmReadActiveRes.Status 200

    # Simulate demo-crm offline
    $offlineOnRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/dev/simulate-offline?offline=true" -HostHeader $crmHost
    Assert-Equal "demo-crm simulate-offline=true returns 200" $offlineOnRes.Status 200

    # Send HRM USER_DISABLED while demo-crm is offline and QSystem is online
    $disableRes = Send-HrmEvent -IdempotencyKey "e2e-p3-disable-$runRand" -PayloadObj @{
        operationId   = "e2e-p3-disable-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 2
        eventType     = "USER_DISABLED"
    }
    Assert-Equal "HRM USER_DISABLED returns 200" $disableRes.Status 200
    $disableEventId = [string]$disableRes.Json.outboxEventId

    # Poll until QSystem delivery is ACKED while demo-crm remains PENDING
    $qsysDisableAcked = $false
    for ($i = 0; $i -lt 20; $i++) {
        $qsysDelStatus = Invoke-MgmtSql "SELECT status FROM event_deliveries WHERE event_id = '$disableEventId' AND application_id = '$qsystemAppId';"
        if ($qsysDelStatus -eq "ACKED") { $qsysDisableAcked = $true; break }
        Start-Sleep -Seconds 1
    }
    Assert-True "QSystem event_delivery for USER_DISABLED is ACKED" $qsysDisableAcked "QSystem delivery not ACKED"

    $qsysDisabledCheck = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysUserToken
    Assert-Equal "QSystem verify-bearer immediately returns 403 after USER_DISABLED" $qsysDisabledCheck.Status 403
    Assert-Equal "QSystem error code is SSO_USER_DISABLED" $qsysDisabledCheck.Json.code "SSO_USER_DISABLED"

    $crmPendingStatus = Invoke-MgmtSql "SELECT status FROM event_deliveries WHERE event_id = '$disableEventId' AND application_id = '$demoCrmAppId';"
    Assert-Equal "demo-crm event_delivery remains PENDING while offline (H20)" $crmPendingStatus "PENDING"

    # Bring demo-crm back online -> converges to ACKED and immediately denies unexpired JWT
    $offlineOffRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/dev/simulate-offline?offline=false" -HostHeader $crmHost
    Assert-Equal "demo-crm simulate-offline=false returns 200" $offlineOffRes.Status 200

    $crmDisableAcked = $false
    for ($i = 0; $i -lt 20; $i++) {
        $crmDelStatus = Invoke-MgmtSql "SELECT status FROM event_deliveries WHERE event_id = '$disableEventId' AND application_id = '$demoCrmAppId';"
        if ($crmDelStatus -eq "ACKED") { $crmDisableAcked = $true; break }
        Start-Sleep -Seconds 1
    }
    Assert-True "demo-crm event_delivery converges to ACKED after returning online (H20)" $crmDisableAcked "demo-crm delivery not ACKED"

    $crmDisabledCheck = Invoke-Http -Method "GET" -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "demo-crm GET /api/customers immediately returns 403 after convergence with unexpired JWT" $crmDisabledCheck.Status 403

    # HRM USER_UPDATED (email change) -> QSystem DB email updated while preserving immutable (iss, sub) link
    $updateRes = Send-HrmEvent -IdempotencyKey "e2e-p3-update-$runRand" -PayloadObj @{
        operationId   = "e2e-p3-update-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 3
        eventType     = "USER_UPDATED"
        email         = "nv.p3.001.renamed@cty-b.local"
        firstName     = "Nguyen"
        lastName      = "Phase3 Renamed"
    }
    Assert-Equal "HRM USER_UPDATED (email rename) returns 200" $updateRes.Status 200
    $updateEventId = [string]$updateRes.Json.outboxEventId

    $updateAcked = $false
    for ($i = 0; $i -lt 20; $i++) {
        $rem = Invoke-MgmtSql "SELECT COUNT(*) FROM event_deliveries WHERE event_id = '$updateEventId' AND status <> 'ACKED';"
        if ($rem -eq "0") { $updateAcked = $true; break }
        Start-Sleep -Seconds 1
    }
    Assert-True "USER_UPDATED outbox event ACKed by both demo-crm and QSystem" $updateAcked "USER_UPDATED deliveries still pending"

    $qsysUpdatedRow = Invoke-QSystemSql "SELECT u.email || '|' || l.issuer || '|' || l.subject FROM sso_identity_links l JOIN users u ON u.id = l.user_id WHERE l.issuer = '$userIss' AND l.subject = '$userSub';"
    Assert-Equal "QSystem DB updated email while preserving immutable (iss, sub) link" $qsysUpdatedRow "nv.p3.001.renamed@cty-b.local|$userIss|$userSub"

    # Re-enable NV-P3-001 via HRM USER_ENABLED so Scenario 6 can verify active -> Back-Channel Logout -> 401
    $enableRes = Send-HrmEvent -IdempotencyKey "e2e-p3-enable-$runRand" -PayloadObj @{
        operationId   = "e2e-p3-enable-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 4
        eventType     = "USER_ENABLED"
    }
    Assert-Equal "HRM USER_ENABLED returns 200" $enableRes.Status 200
    $enableEventId = [string]$enableRes.Json.outboxEventId
    $enableAcked = $false
    for ($i = 0; $i -lt 20; $i++) {
        $rem = Invoke-MgmtSql "SELECT COUNT(*) FROM event_deliveries WHERE event_id = '$enableEventId' AND status <> 'ACKED';"
        if ($rem -eq "0") { $enableAcked = $true; break }
        Start-Sleep -Seconds 1
    }
    Assert-True "USER_ENABLED outbox event ACKed by both demo-crm and QSystem" $enableAcked "USER_ENABLED deliveries still pending"

    # ------------------------------------------------------------------
    # 6. Back-Channel Logout RFC 8962 Across BOTH QSystem & demo-crm (H19)
    # ------------------------------------------------------------------
    Write-Host "`n--- 6. Back-Channel Logout RFC 8962 Across BOTH QSystem & demo-crm (H19) ---"
    # Verify 503 when demo-crm is offline, then restore online
    Invoke-Http -Method "POST" -Url "$httpsBase/api/dev/simulate-offline?offline=true" -HostHeader $crmHost | Out-Null
    $bclOfflineRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/sso/backchannel-logout" -HostHeader $crmHost -FormFields @{ logout_token = "offline-check" }
    Assert-Equal "demo-crm Back-Channel Logout returns 503 when offline=true" $bclOfflineRes.Status 503
    Invoke-Http -Method "POST" -Url "$httpsBase/api/dev/simulate-offline?offline=false" -HostHeader $crmHost | Out-Null

    # Verify pre-disable RS256 tokens stay permanently revoked (401) on BOTH demo-crm and QSystem even after USER_ENABLED
    $preDisableCrmAfterEnable = Invoke-Http -Method "GET" -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "demo-crm rejects pre-disable Bearer token with 401 even after USER_ENABLED" $preDisableCrmAfterEnable.Status 401
    $preDisableQsysAfterEnable = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysUserToken
    Assert-Equal "QSystem rejects pre-disable Bearer token with 401 even after USER_ENABLED" $preDisableQsysAfterEnable.Status 401

    # Refresh Keycloak master admin token (default master access token TTL is 60s)
    $masterToken = Get-KeycloakMasterToken

    # Mint fresh post-enable RS256 sessions for Back-Channel Logout verification
    # (pre-disable tokens remain permanently revoked by sessionsRevokedBefore / user-revoked-before watermarks)
    Start-Sleep -Seconds 2
    $e2eBclSid = "sid-p3-bcl-$runRand"
    $crmBclUserToken = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p3-tok-crm-bcl" -TargetAudience "demo-crm" -Subject $userSub -SessionId $e2eBclSid
    $qsysBclUserToken = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p3-tok-qsys-bcl" -TargetAudience "qsystem-pilot" -Subject $userSub -SessionId $e2eBclSid

    # Confirm both fresh Bearer tokens work before Back-Channel Logout
    $preBclCrm = Invoke-Http -Method "GET" -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmBclUserToken
    Assert-Equal "demo-crm GET /api/customers returns 200 before Back-Channel Logout" $preBclCrm.Status 200
    $preBclQsys = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysBclUserToken
    Assert-Equal "QSystem verify-bearer returns 200 before Back-Channel Logout" $preBclQsys.Status 200

    # Mint real Keycloak-signed RS256 RFC 8962 logout_tokens (no nonce, no email, events claim present)
    $crmLogoutToken = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p3-logout-crm" -TargetAudience "demo-crm" -Subject $userSub -SessionId $e2eBclSid -AsBackchannelLogoutToken
    $qsysLogoutToken = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p3-logout-qsys" -TargetAudience "qsystem-pilot" -Subject $userSub -SessionId $e2eBclSid -AsBackchannelLogoutToken

    # Validate logout_token structure
    $crmLogoutPay = Decode-JwtPart ($crmLogoutToken.Split(".")[1])
    Assert-True "logout_token contains RFC 8962 events claim and NO nonce/email" `
        ($null -ne $crmLogoutPay.events -and $null -eq $crmLogoutPay.nonce -and $null -eq $crmLogoutPay.email -and -not [string]::IsNullOrEmpty($crmLogoutPay.jti)) `
        "payload=$($crmLogoutPay | ConvertTo-Json -Compress)"

    # Verify presenting real RS256 logout_token as Authorization: Bearer is rejected with 401 on BOTH demo-crm and QSystem
    $crmLogoutAsBearer = Invoke-Http -Method "GET" -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmLogoutToken
    Assert-Equal "demo-crm rejects RS256 logout_token presented as Bearer Access Token with 401" $crmLogoutAsBearer.Status 401
    $qsysLogoutAsBearer = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysLogoutToken
    Assert-Equal "QSystem rejects RS256 logout_token presented as Bearer Access Token with 401" $qsysLogoutAsBearer.Status 401

    # 6a. demo-crm Back-Channel Logout + session revocation + grant preservation + jti replay rejection
    $crmBclRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/sso/backchannel-logout" -HostHeader $crmHost -FormFields @{ logout_token = $crmLogoutToken }
    Assert-Equal "demo-crm POST /api/sso/backchannel-logout returns 200" $crmBclRes.Status 200

    $crmPostBcl = Invoke-Http -Method "GET" -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmBclUserToken
    Assert-Equal "demo-crm revokes sid -> Bearer token returns 401 after Back-Channel Logout" $crmPostBcl.Status 401

    $crmGrantCnt = Invoke-CrmSql "SELECT COUNT(*) FROM crm_grants g JOIN crm_local_users u ON u.id = g.local_user_id WHERE u.subject = '$userSub' AND g.permission = 'customer.read' AND g.revoked = FALSE;"
    Assert-True "demo-crm local grants preserved after Back-Channel Logout" ([int]$crmGrantCnt -ge 1) "grantCnt=$crmGrantCnt"

    $crmBclReplay = Invoke-Http -Method "POST" -Url "$httpsBase/api/sso/backchannel-logout" -HostHeader $crmHost -FormFields @{ logout_token = $crmLogoutToken }
    Assert-Equal "demo-crm rejects replayed logout_token jti with 400" $crmBclReplay.Status 400

    # 6b. QSystem Back-Channel Logout + session revocation + role preservation + jti replay rejection
    $qsysBclRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/auth/sso/backchannel-logout" -HostHeader $qsystemHost -FormFields @{ logout_token = $qsysLogoutToken }
    Assert-Equal "QSystem POST /api/v1/auth/sso/backchannel-logout returns 200" $qsysBclRes.Status 200

    $qsysPostBcl = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysBclUserToken
    Assert-Equal "QSystem revokes sid -> Bearer token returns 401 after Back-Channel Logout" $qsysPostBcl.Status 401

    $qsysRoleAfterBcl = Invoke-QSystemSql "SELECT role FROM users WHERE id = '$qsystemUserId';"
    Assert-Equal "QSystem local role preserved after Back-Channel Logout" $qsysRoleAfterBcl "EMPLOYEE"

    $qsysBclReplay = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/auth/sso/backchannel-logout" -HostHeader $qsystemHost -FormFields @{ logout_token = $qsysLogoutToken }
    Assert-Equal "QSystem rejects replayed logout_token jti with 400" $qsysBclReplay.Status 400
}
finally {
    Write-Host "`n--- 7. Cleanup Temporary Phase 3 E2E Resources ---"
    try {
        # Ensure demo-crm is not left offline
        try { Invoke-Http -Method "POST" -Url "$httpsBase/api/dev/simulate-offline?offline=false" -HostHeader $crmHost | Out-Null } catch {}

        # Stop background QSystem API process cleanly
        if (Test-Path $qsystemPidFile) {
            $pidText = (Get-Content $qsystemPidFile -Raw).Trim()
            if ($pidText -match '^\d+$') {
                Stop-Process -Id ([int]$pidText) -Force -ErrorAction SilentlyContinue
                Write-Host "[PASS] Stopped background QSystem API process (PID=$pidText)."
            }
            Remove-Item $qsystemPidFile -Force -ErrorAction SilentlyContinue
        }

        $masterToken = Get-KeycloakMasterToken

        # Remove temporary Keycloak clients & user
        Remove-KcUserByUsername -MasterToken $masterToken -Realm "cty-b" -Username $e2eEmployeeCode
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $demoCrmClientId
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $qsystemClientId
        foreach ($hc in $helperClients) {
            Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $hc
        }
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "platform" -ClientId $e2eAdmin1ClientId
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "platform" -ClientId $e2eAdmin2ClientId

        # Delete temporary Vault secrets
        $prevErr = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv metadata delete "secret/sso/tenants/cty-b/clients/$demoCrmClientId" 2>$null | Out-Null
        docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv metadata delete "secret/sso/tenants/cty-b/clients/$qsystemClientId" 2>$null | Out-Null
        $ErrorActionPreference = $prevErr

        # Clean temporary management DB rows (preserve cty-b tenant!)
        Invoke-MgmtSql @"
DELETE FROM event_deliveries WHERE application_id IN (SELECT id FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId')) OR event_id IN (SELECT event_id FROM outbox_events WHERE payload_json LIKE '%$e2eEmployeeCode%');
DELETE FROM outbox_events WHERE payload_json LIKE '%$e2eEmployeeCode%';
DELETE FROM identity_records WHERE employee_code = '$e2eEmployeeCode';
DELETE FROM app_ip_configs WHERE application_id IN (SELECT id FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId'));
DELETE FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId');
DELETE FROM admin_bindings WHERE email IN ('e2e-p3-admin-1@sso.local', 'e2e-p3-admin-2@sso.local');
DELETE FROM approval_requests WHERE operation_id LIKE 'e2e-p3-%-$runRand';
DELETE FROM operations WHERE operation_id LIKE 'e2e-p3-%-$runRand';
"@ | Out-Null

        # Clean demo_crm DB rows and reset seeded customers
        Invoke-CrmSql @"
DELETE FROM crm_grant_requests;
DELETE FROM crm_grants;
DELETE FROM crm_revoked_sessions;
DELETE FROM crm_processed_events;
DELETE FROM crm_local_users;
UPDATE crm_customers SET status = 'PENDING', approved_by = NULL WHERE code IN ('CUST-B01-20M', 'CUST-B01-60M', 'CUST-B02-10M');
"@ | Out-Null

        # Clean QSystem pilot DB rows if container is running
        if ($qsystemStarted) {
            try {
                Invoke-QSystemSql @"
DELETE FROM sso_identity_links WHERE user_id = '$qsystemUserId' OR subject = '$userSub';
DELETE FROM sso_processed_events WHERE subject = '$userSub';
DELETE FROM users WHERE id = '$qsystemUserId' OR email IN ('nv.p3.001@cty-b.local', 'nv.p3.001.renamed@cty-b.local');
"@ | Out-Null
            } catch {}
        }

        Write-Host "[PASS] Temporary Phase 3 E2E clients, users, Vault secrets, and DB records cleaned up."
    } catch {
        Write-Host "[WARN] Cleanup encountered an error: $($_.Exception.Message)" -ForegroundColor Yellow
    }
}

Write-Host ""
if ($failures.Count -gt 0) {
    Write-Host "=== PHASE 3 VERIFICATION FAILED ($($failures.Count) failures) ===" -ForegroundColor Red
    $failures | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}

Write-Host "=== ALL PHASE 3 ACCEPTANCE MATRIX CHECKS PASSED ===" -ForegroundColor Green
exit 0
