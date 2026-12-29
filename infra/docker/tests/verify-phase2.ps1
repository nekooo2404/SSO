$ErrorActionPreference = "Stop"

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$httpsBase = "https://localhost"
$kcHost = "login.sso.local"
$adminHost = "admin.sso.local"
$vaultToken = if ($env:VAULT_DEV_ROOT_TOKEN) { $env:VAULT_DEV_ROOT_TOKEN } else { "dev-root-token-change-me" }
$mgmtDbUser = if ($env:MGMT_DB_USER) { $env:MGMT_DB_USER } else { "mgmt_user" }
$mgmtDbPass = if ($env:MGMT_DB_PASSWORD) { $env:MGMT_DB_PASSWORD } else { "dev_mgmt_db_change_me" }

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
        [string]$BodyJson = ""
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
        foreach ($key in $Headers.Keys) {
            $argsList += @("-H", "${key}: $($Headers[$key])")
        }
        if ($BodyJson -ne "") {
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
        throw "psql failed running SQL: $Sql"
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
        name                      = "Phase 2 E2E Temporary Global Admin ($ClientId)"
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
        throw "Failed to create E2E client $ClientId (HTTP $($createRes.Status)): $($createRes.RawBody)"
    }

    $tokResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=client_credentials" `
        --data-urlencode "client_id=$ClientId" `
        --data-urlencode "client_secret=$ClientSecret" `
        "$httpsBase/realms/platform/protocol/openid-connect/token" | ConvertFrom-Json

    if (-not $tokResp.access_token) {
        throw "Failed to acquire client_credentials token for $ClientId"
    }

    $jwtParts = $tokResp.access_token.Split(".")
    $payload = Decode-JwtPart $jwtParts[1]
    $iss = [string]$payload.iss
    $sub = [string]$payload.sub
    $authTime = $payload.auth_time

    Assert-Equal "[$ClientId] JWT iss" $iss "https://login.sso.local/realms/platform"
    Assert-True "[$ClientId] JWT sub present" (-not [string]::IsNullOrEmpty($sub)) "Missing sub"
    Assert-True "[$ClientId] JWT auth_time emitted" ($null -ne $authTime -and [long]$authTime -gt 0) "Missing auth_time"

    $bindingId = [guid]::NewGuid().ToString()
    Invoke-MgmtSql @"
DELETE FROM admin_bindings WHERE email = '$Email' OR (issuer = '$iss' AND subject = '$sub');
INSERT INTO admin_bindings (id, issuer, subject, email, role, tenant_id, active, created_at)
VALUES ('$bindingId', '$iss', '$sub', '$Email', 'GLOBAL_ADMIN', NULL, TRUE, NOW());
"@ | Out-Null

    return @{ Token = [string]$tokResp.access_token; Issuer = $iss; Subject = $sub; Email = $Email }
}

Write-Host "=== Phase 2 End-to-End Acceptance Verification ==="

$runRand = ([guid]::NewGuid().ToString("N")).Substring(0, 6)
$e2eTenantSlug = "cty-e2e-$runRand"
$e2eEmployeeCode = "NV-E2E-001"
$e2eAppClientId = "demo-erp-e2e"
$e2eAdmin1ClientId = "e2e-global-admin-1"
$e2eAdmin2ClientId = "e2e-global-admin-2"
$e2eTenantId = $null
$e2eAppId = $null
$masterToken = $null

try {
    # ------------------------------------------------------------------
    # 1. Health Checks & Admin Portal via Nginx HTTPS
    # ------------------------------------------------------------------
    Write-Host "`n--- 1. Health Checks & Admin Portal ---"
    $mgmtHealth = Invoke-Http -Method "GET" -Url "http://127.0.0.1:8081/actuator/health"
    Assert-Equal "management-api /actuator/health HTTP status" $mgmtHealth.Status 200
    Assert-Equal "management-api /actuator/health status" $mgmtHealth.Json.status "UP"

    $workerHealth = Invoke-Http -Method "GET" -Url "http://127.0.0.1:8082/actuator/health"
    Assert-Equal "sso-worker /actuator/health HTTP status" $workerHealth.Status 200
    Assert-Equal "sso-worker /actuator/health status" $workerHealth.Json.status "UP"

    $portalRes = Invoke-Http -Method "GET" -Url "$httpsBase/" -HostHeader $adminHost
    Assert-Equal "https://admin.sso.local/ HTTP status" $portalRes.Status 200
    Assert-True "https://admin.sso.local/ serves Admin Portal HTML" `
        ($portalRes.RawBody -match "Enterprise SSO" -and $portalRes.RawBody -match '<div id="root">') `
        "Unexpected HTML body"

    $unauthApiRes = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/auth/me" -HostHeader $adminHost
    Assert-Equal "https://admin.sso.local/api/v1/auth/me without token returns 401" $unauthApiRes.Status 401

    # BFF OIDC Authorization Code + PKCE S256 redirect check (no -L)
    $bffHeaders = (& curl.exe -sk -D - -o NUL -H "Host: $adminHost" "$httpsBase/oauth2/authorization/platform?max_age=900") -join "`n"
    $bffStatusMatch = [regex]::Match($bffHeaders, '^HTTP/\S+\s+(\d{3})')
    $bffStatus = if ($bffStatusMatch.Success) { [int]$bffStatusMatch.Groups[1].Value } else { 0 }
    $bffLocMatch = [regex]::Match($bffHeaders, '(?im)^Location:\s*(.+?)\r?$')
    $bffLocation = if ($bffLocMatch.Success) { $bffLocMatch.Groups[1].Value.Trim() } else { "" }
    Assert-Equal "BFF /oauth2/authorization/platform returns 302 redirect" $bffStatus 302
    $bffDecodedLoc = [System.Uri]::UnescapeDataString($bffLocation)
    Assert-True "BFF Location redirects to Keycloak platform /auth with PKCE S256, max_age=900 & exact redirect_uri" `
        ($bffLocation.StartsWith("https://login.sso.local/realms/platform/protocol/openid-connect/auth") `
            -and $bffLocation -match "code_challenge_method=S256" `
            -and $bffLocation -match "max_age=900" `
            -and $bffDecodedLoc -match "redirect_uri=https://admin\.sso\.local/login/oauth2/code/platform") `
        "Location=$bffLocation"

    $erpPlaceholder = Invoke-Http -Method "GET" -Url "$httpsBase/" -HostHeader "erp.sso.local"
    Assert-Equal "https://erp.sso.local/ remains 503 placeholder until Phase 3" $erpPlaceholder.Status 503

    # ------------------------------------------------------------------
    # 2. sso-worker Isolation Audit
    # ------------------------------------------------------------------
    Write-Host "`n--- 2. sso-worker Isolation Audit ---"
    $workerEnvLines = docker inspect sso-worker --format '{{range .Config.Env}}{{println .}}{{end}}'
    $vaultVars = @($workerEnvLines | Where-Object { $_ -match '(?i)VAULT' })
    $kcVars = @($workerEnvLines | Where-Object { $_ -match '(?i)KEYCLOAK' })
    $secretVars = @($workerEnvLines | Where-Object { $_ -match '(?i)SECRET' })
    Assert-Equal "sso-worker has ZERO VAULT env vars" $vaultVars.Count 0
    Assert-Equal "sso-worker has ZERO KEYCLOAK env vars" $kcVars.Count 0
    Assert-Equal "sso-worker has ZERO SECRET env vars" $secretVars.Count 0

    $workerNetworks = (docker inspect sso-worker --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}').Trim()
    Assert-True "sso-worker is attached ONLY to sso-internal (not sso-edge)" `
        ($workerNetworks -match "sso-internal" -and $workerNetworks -notmatch "sso-edge") `
        "networks=$workerNetworks"

    # ------------------------------------------------------------------
    # 3. Seed cty-b tenant + temporary E2E Global Admins (no password grant!)
    # ------------------------------------------------------------------
    Write-Host "`n--- 3. Seed cty-b & Temporary E2E Global Admins ---"
    $masterToken = Get-KeycloakMasterToken

    # Confirm admin-portal clients still have directAccessGrantsEnabled=false
    foreach ($realm in @("platform", "cty-b")) {
        $apRes = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/$realm/clients?clientId=admin-portal" -HostHeader $kcHost -BearerToken $masterToken
        $apClient = @($apRes.Json)[0]
        Assert-Equal "[$realm] admin-portal directAccessGrantsEnabled remains false" $apClient.directAccessGrantsEnabled $false
    }

    $ctyBSeedId = [guid]::NewGuid().ToString()
    Invoke-MgmtSql @"
INSERT INTO tenants (id, slug, display_name, isolation_mode, issuer_url, keycloak_endpoint, vault_secret_path, status, legal_hold, version, created_at, updated_at)
VALUES ('$ctyBSeedId', 'cty-b', 'Cong ty B', 'LOGICAL_REALM', 'https://login.sso.local/realms/cty-b', 'http://sso-keycloak:8080', 'sso/tenants/cty-b/clients/admin-portal', 'ACTIVE', FALSE, 0, NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;
"@ | Out-Null
    $ctyBTenantId = Invoke-MgmtSql "SELECT id FROM tenants WHERE slug = 'cty-b';"
    Assert-True "cty-b tenant exists in management DB" (-not [string]::IsNullOrEmpty($ctyBTenantId)) "Missing cty-b tenant"

    # Clean any stale E2E leftovers from an interrupted prior run
    Remove-KcUserByUsername -MasterToken $masterToken -Realm "cty-b" -Username $e2eEmployeeCode
    Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $e2eAppClientId
    Invoke-MgmtSql @"
DELETE FROM identity_records WHERE employee_code = '$e2eEmployeeCode';
DELETE FROM app_ip_configs WHERE application_id IN (SELECT id FROM applications WHERE client_id = '$e2eAppClientId');
DELETE FROM applications WHERE client_id = '$e2eAppClientId';
"@ | Out-Null

    $admin1 = Provision-E2eServiceAccountAdmin -MasterToken $masterToken -ClientId $e2eAdmin1ClientId -ClientSecret "e2e-admin-1-secret-$runRand" -Email "e2e-admin-1@sso.local"
    $admin2 = Provision-E2eServiceAccountAdmin -MasterToken $masterToken -ClientId $e2eAdmin2ClientId -ClientSecret "e2e-admin-2-secret-$runRand" -Email "e2e-admin-2@sso.local"

    $meRes = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/admin/me" -HostHeader $adminHost -BearerToken $admin1.Token
    Assert-Equal "GET /api/v1/admin/me with real Keycloak RS256 admin-scoped JWT (TLS verified)" $meRes.Status 200
    Assert-Equal "GET /api/v1/admin/me role" $meRes.Json.role "GLOBAL_ADMIN"

    # ------------------------------------------------------------------
    # 4. HRM Inbound Sync API E2E + Outbox Relay via sso-worker
    # ------------------------------------------------------------------
    Write-Host "`n--- 4. HRM Inbound Sync API & sso-worker Outbox Relay E2E ---"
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
        param([hashtable]$PayloadObj, [string]$IdempotencyKey, [string]$OverrideSignature = "")
        $json = $PayloadObj | ConvertTo-Json -Depth 4 -Compress
        $bytes = (New-Object System.Text.UTF8Encoding($false)).GetBytes($json)
        $sig = if ($OverrideSignature) { $OverrideSignature } else { "sha256=$(Compute-HmacSha256Hex -SecretKey $hrmSigningKey -PayloadBytes $bytes)" }
        return Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/hrm/identity-events" -HostHeader $adminHost -BearerToken $hrmToken `
            -Headers @{ "X-HRM-Signature" = $sig; "Idempotency-Key" = $IdempotencyKey } -BodyJson $json
    }

    # 4a. USER_CREATED
    $createHrmRes = Send-HrmEvent -IdempotencyKey "e2e-hrm-create-$runRand" -PayloadObj @{
        operationId   = "e2e-hrm-create-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 1
        eventType     = "USER_CREATED"
        email         = "nv.e2e.001@cty-b.local"
        firstName     = "Nguyen"
        lastName      = "Van E2E"
    }
    Assert-Equal "HRM USER_CREATED HTTP status" $createHrmRes.Status 200
    Assert-Equal "HRM USER_CREATED outcome" $createHrmRes.Json.outcome "PROCESSED"
    $origIss = [string]$createHrmRes.Json.issuer
    $origSub = [string]$createHrmRes.Json.subject
    Assert-True "HRM USER_CREATED returned non-empty subject" (-not [string]::IsNullOrEmpty($origSub)) "Missing subject"

    $kcUserRes = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/users/$origSub" -HostHeader $kcHost -BearerToken $masterToken
    Assert-Equal "Keycloak cty-b user created (HTTP 200)" $kcUserRes.Status 200
    Assert-Equal "Keycloak cty-b user enabled=true" $kcUserRes.Json.enabled $true

    # 4b. Stale USER_UPDATED (sourceVersion <= current)
    $staleHrmRes = Send-HrmEvent -IdempotencyKey "e2e-hrm-stale-$runRand" -PayloadObj @{
        operationId   = "e2e-hrm-stale-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 1
        eventType     = "USER_UPDATED"
        email         = "stale@cty-b.local"
        firstName     = "Stale"
        lastName      = "Update"
    }
    Assert-Equal "HRM stale USER_UPDATED HTTP status" $staleHrmRes.Status 200
    Assert-Equal "HRM stale USER_UPDATED outcome" $staleHrmRes.Json.outcome "IGNORED_STALE"

    # 4c. Valid USER_UPDATED changing email -> immutable (iss, sub) preserved
    $updateHrmRes = Send-HrmEvent -IdempotencyKey "e2e-hrm-update-$runRand" -PayloadObj @{
        operationId   = "e2e-hrm-update-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 2
        eventType     = "USER_UPDATED"
        email         = "nv.e2e.001.updated@cty-b.local"
        firstName     = "Nguyen"
        lastName      = "Van Updated"
    }
    Assert-Equal "HRM valid USER_UPDATED HTTP status" $updateHrmRes.Status 200
    Assert-Equal "HRM valid USER_UPDATED outcome" $updateHrmRes.Json.outcome "PROCESSED"
    Assert-Equal "HRM USER_UPDATED preserves immutable issuer" $updateHrmRes.Json.issuer $origIss
    Assert-Equal "HRM USER_UPDATED preserves immutable subject" $updateHrmRes.Json.subject $origSub

    $kcUserUpdated = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/users/$origSub" -HostHeader $kcHost -BearerToken $masterToken
    Assert-Equal "Keycloak cty-b user email updated" $kcUserUpdated.Json.email "nv.e2e.001.updated@cty-b.local"

    # 4d. USER_DISABLED -> disabled in Keycloak + sso-worker publishes outbox event
    $disableHrmRes = Send-HrmEvent -IdempotencyKey "e2e-hrm-disable-$runRand" -PayloadObj @{
        operationId   = "e2e-hrm-disable-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 3
        eventType     = "USER_DISABLED"
    }
    Assert-Equal "HRM USER_DISABLED HTTP status" $disableHrmRes.Status 200
    Assert-Equal "HRM USER_DISABLED outcome" $disableHrmRes.Json.outcome "PROCESSED"
    $disableOutboxEventId = [string]$disableHrmRes.Json.outboxEventId
    Assert-True "HRM USER_DISABLED enqueued outbox event" (-not [string]::IsNullOrEmpty($disableOutboxEventId)) "Missing outboxEventId"

    $kcUserDisabled = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/users/$origSub" -HostHeader $kcHost -BearerToken $masterToken
    Assert-Equal "Keycloak cty-b user disabled (enabled=false)" $kcUserDisabled.Json.enabled $false

    $outboxStatus = ""
    for ($i = 0; $i -lt 15; $i++) {
        $outboxStatus = Invoke-MgmtSql "SELECT status FROM outbox_events WHERE event_id = '$disableOutboxEventId';"
        if ($outboxStatus -eq "PUBLISHED") { break }
        Start-Sleep -Seconds 1
    }
    Assert-Equal "sso-worker published USER_DISABLED outbox event" $outboxStatus "PUBLISHED"

    # 4e. Tampered HMAC signature -> 401
    $tamperedRes = Send-HrmEvent -IdempotencyKey "e2e-hrm-tamper-$runRand" -OverrideSignature "sha256=deadbeef00000000000000000000000000000000000000000000000000000000" -PayloadObj @{
        operationId   = "e2e-hrm-tamper-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 4
        eventType     = "USER_ENABLED"
    }
    Assert-Equal "HRM tampered HMAC signature returns 401" $tamperedRes.Status 401

    # ------------------------------------------------------------------
    # 5. Maker-Checker SoD & Live Tenant Creation E2E
    # ------------------------------------------------------------------
    Write-Host "`n--- 5. Maker-Checker SoD & Live Tenant Creation E2E ---"
    $createTenantBody = @{
        slug                 = $e2eTenantSlug
        displayName          = "Cong ty E2E $runRand"
        isolationMode        = "LOGICAL_REALM"
        initialAdminUsername = "tenantadmin-$runRand"
        initialAdminEmail    = "admin@$e2eTenantSlug.local"
        operationId          = "e2e-tenant-create-$runRand"
    } | ConvertTo-Json -Compress

    $tenantReqRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/tenants" -HostHeader $adminHost -BearerToken $admin1.Token -BodyJson $createTenantBody
    Assert-Equal "POST /api/v1/admin/tenants returns 202 Accepted" $tenantReqRes.Status 202
    $e2eTenantId = [string]$tenantReqRes.Json.tenant.id
    $tenantApprovalId = [string]$tenantReqRes.Json.approvalRequestId
    $tenantApprovalVer = [long]$tenantReqRes.Json.approvalVersion

    # Self-approval MUST fail with 403 (SoD)
    $selfApproveBody = @{ expectedVersion = $tenantApprovalVer; reason = "Self approval attempt" } | ConvertTo-Json -Compress
    $selfApproveRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/approvals/$tenantApprovalId/approve" -HostHeader $adminHost -BearerToken $admin1.Token -BodyJson $selfApproveBody
    Assert-Equal "Self-approval of TENANT_CREATE rejected with 403 (SoD)" $selfApproveRes.Status 403

    # Second Global Admin approves -> live Keycloak realm provisioned + Vault secret stored
    $peerApproveBody = @{ expectedVersion = $tenantApprovalVer; reason = "Approved by peer global admin" } | ConvertTo-Json -Compress
    $peerApproveRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/approvals/$tenantApprovalId/approve" -HostHeader $adminHost -BearerToken $admin2.Token -BodyJson $peerApproveBody
    Assert-Equal "Peer GLOBAL_ADMIN approval of TENANT_CREATE returns 200" $peerApproveRes.Status 200
    Assert-Equal "TENANT_CREATE approval status" $peerApproveRes.Json.status "EXECUTED"

    $newRealmRes = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/$e2eTenantSlug" -HostHeader $kcHost -BearerToken $masterToken
    Assert-Equal "Live Keycloak realm '$e2eTenantSlug' created" $newRealmRes.Status 200
    Assert-Equal "New realm browserFlow enforces mandatory MFA" $newRealmRes.Json.browserFlow "browser-mandatory-mfa"

    $newRealmScopesRes = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/$e2eTenantSlug/default-default-client-scopes" -HostHeader $kcHost -BearerToken $masterToken
    $newRealmScopeNames = @($newRealmScopesRes.Json | ForEach-Object { $_.name })
    Assert-True "New realm default-default-client-scopes EXCLUDE 'roles'" (-not ($newRealmScopeNames -contains "roles")) "found=$($newRealmScopeNames -join ',')"

    $tenantVaultJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json "secret/sso/tenants/$e2eTenantSlug/clients/admin-portal" | ConvertFrom-Json
    Assert-True "New realm admin-portal secret stored in Vault" (-not [string]::IsNullOrEmpty($tenantVaultJson.data.data.client_secret)) "Missing Vault secret"

    # ------------------------------------------------------------------
    # 6. App Registry, Disabled Client, One-Time Secret Handoff & IP Cutover/Rollback E2E
    # ------------------------------------------------------------------
    Write-Host "`n--- 6. App Registry, Secret Handoff & IP Change/Rollback E2E ---"
    $regAppBody = @{
        tenantId      = $ctyBTenantId
        appCode       = "demo-erp-e2e"
        environment   = "DEV"
        clientId      = $e2eAppClientId
        displayName   = "Demo ERP E2E"
        ownerEmail    = "erp-owner@cty-b.local"
        fqdn          = "erp-e2e.cty-b.sso.local"
        redirectUris  = @("https://erp-e2e.cty-b.sso.local/login/oauth2/code/sso")
        probeExemptNa = $true
        serviceCidrs  = @("10.20.10.15/32")
        port          = 443
        healthPath    = "/actuator/health"
        operationId   = "e2e-app-reg-$runRand"
    } | ConvertTo-Json -Depth 4 -Compress

    $regAppRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps" -HostHeader $adminHost -BearerToken $admin1.Token -BodyJson $regAppBody
    Assert-Equal "POST /api/v1/admin/apps returns 202 Accepted" $regAppRes.Status 202
    $e2eAppId = [string]$regAppRes.Json.app.id
    $appApprovalId = [string]$regAppRes.Json.approvalRequestId
    $appApprovalVer = [long]$regAppRes.Json.approvalVersion

    $appApproveBody = @{ expectedVersion = $appApprovalVer; reason = "Approve E2E app registration" } | ConvertTo-Json -Compress
    $appApproveRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/approvals/$appApprovalId/approve" -HostHeader $adminHost -BearerToken $admin2.Token -BodyJson $appApproveBody
    Assert-Equal "Peer GLOBAL_ADMIN approval of APP_REGISTER returns 200" $appApproveRes.Status 200

    $appsListRes = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/admin/apps?tenantId=$ctyBTenantId" -HostHeader $adminHost -BearerToken $admin1.Token
    $e2eApp = @($appsListRes.Json) | Where-Object { $_.id -eq $e2eAppId } | Select-Object -First 1
    Assert-Equal "Registered app status is REGISTERED" $e2eApp.status "REGISTERED"

    $kcClientRes = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/clients?clientId=$e2eAppClientId" -HostHeader $kcHost -BearerToken $masterToken
    $kcAppClient = @($kcClientRes.Json)[0]
    Assert-True "Keycloak client '$e2eAppClientId' provisioned in cty-b" ($null -ne $kcAppClient) "Client not found"
    Assert-Equal "Keycloak client provisioned in DISABLED state (enabled=false)" $kcAppClient.enabled $false

    $appVaultJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json "secret/sso/tenants/cty-b/clients/$e2eAppClientId" | ConvertFrom-Json
    Assert-True "App client secret stored in Vault" (-not [string]::IsNullOrEmpty($appVaultJson.data.data.client_secret)) "Missing app secret in Vault"

    # One-time secret handoff
    $handoff1 = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$e2eAppId/secret-handoff" -HostHeader $adminHost -BearerToken $admin1.Token
    Assert-Equal "First secret-handoff returns HTTP 200" $handoff1.Status 200
    Assert-True "First secret-handoff returns non-empty clientSecret" (-not [string]::IsNullOrEmpty($handoff1.Json.clientSecret)) "Empty clientSecret"

    $handoff2 = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$e2eAppId/secret-handoff" -HostHeader $adminHost -BearerToken $admin1.Token
    Assert-Equal "Second secret-handoff returns HTTP 409 Conflict" $handoff2.Status 409
    Assert-Equal "Second secret-handoff error message is SECRET_ALREADY_HANDED_OFF" $handoff2.Json.message "SECRET_ALREADY_HANDED_OFF"

    # Re-fetch app to obtain latest optimistic lock version
    $appsAfterHandoff = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/admin/apps?tenantId=$ctyBTenantId" -HostHeader $adminHost -BearerToken $admin1.Token
    $e2eApp = @($appsAfterHandoff.Json) | Where-Object { $_.id -eq $e2eAppId } | Select-Object -First 1

    # Submit APP_IP_CHANGE (10.20.10.25/32)
    $ipChangeBody = @{
        serviceCidrs    = @("10.20.10.25/32")
        port            = 443
        healthPath      = "/actuator/health"
        expectedVersion = [long]$e2eApp.version
        operationId     = "e2e-ip-change-$runRand"
    } | ConvertTo-Json -Depth 4 -Compress

    $ipChangeRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$e2eAppId/ip-changes" -HostHeader $adminHost -BearerToken $admin1.Token -BodyJson $ipChangeBody
    Assert-Equal "POST /api/v1/admin/apps/{id}/ip-changes returns 202 Accepted" $ipChangeRes.Status 202
    $ipApprovalId = [string]$ipChangeRes.Json.approvalRequestId
    $ipApprovalVer = [long]$ipChangeRes.Json.approvalVersion

    $ipApproveBody = @{ expectedVersion = $ipApprovalVer; reason = "Approve staged IP change" } | ConvertTo-Json -Compress
    $ipApproveRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/approvals/$ipApprovalId/approve" -HostHeader $adminHost -BearerToken $admin2.Token -BodyJson $ipApproveBody
    Assert-Equal "Peer GLOBAL_ADMIN approval of APP_IP_CHANGE returns 200" $ipApproveRes.Status 200

    $appsAfterIpStage = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/admin/apps?tenantId=$ctyBTenantId" -HostHeader $adminHost -BearerToken $admin1.Token
    $e2eAppStaged = @($appsAfterIpStage.Json) | Where-Object { $_.id -eq $e2eAppId } | Select-Object -First 1
    Assert-True "STAGED IP config created with 10.20.10.25/32" `
        ($null -ne $e2eAppStaged.stagedIpConfig -and $e2eAppStaged.stagedIpConfig.status -eq "STAGED" -and ($e2eAppStaged.stagedIpConfig.serviceCidrs -contains "10.20.10.25/32")) `
        "Missing/invalid stagedIpConfig"
    Assert-True "ACTIVE IP config remains untouched at 10.20.10.15/32" `
        ($null -ne $e2eAppStaged.activeIpConfig -and ($e2eAppStaged.activeIpConfig.serviceCidrs -contains "10.20.10.15/32")) `
        "ACTIVE IP changed unexpectedly"
    Assert-Equal "App clientId remains unchanged after IP change staging" $e2eAppStaged.clientId $e2eAppClientId

    $stagedConfigId = [string]$e2eAppStaged.stagedIpConfig.id
    $rollbackRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$e2eAppId/ip-changes/$stagedConfigId/rollback" -HostHeader $adminHost -BearerToken $admin1.Token
    Assert-Equal "POST /ip-changes/{configId}/rollback returns 200" $rollbackRes.Status 200
    $rolledBackCfg = @($rollbackRes.Json.ipConfigs) | Where-Object { $_.id -eq $stagedConfigId } | Select-Object -First 1
    Assert-Equal "Rolled-back IP config status is ROLLED_BACK" $rolledBackCfg.status "ROLLED_BACK"
    Assert-True "Original ACTIVE IP 10.20.10.15/32 remains intact after rollback" `
        ($null -ne $rollbackRes.Json.activeIpConfig -and ($rollbackRes.Json.activeIpConfig.serviceCidrs -contains "10.20.10.15/32")) `
        "ACTIVE IP lost after rollback"

    # Live Keycloak 26 GET-modify-PUT check: promote demo-erp-e2e to PILOT (setClientEnabled(true))
    $promotePilotBody = @{ expectedVersion = [long]$rollbackRes.Json.version } | ConvertTo-Json -Compress
    $promotePilotRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$e2eAppId/promote-pilot" -HostHeader $adminHost -BearerToken $admin1.Token -BodyJson $promotePilotBody
    Assert-Equal "POST /api/v1/admin/apps/{id}/promote-pilot returns 200" $promotePilotRes.Status 200
    Assert-Equal "Promoted app status is PILOT" $promotePilotRes.Json.status "PILOT"

    $kcPromotedRes = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/clients?clientId=$e2eAppClientId" -HostHeader $kcHost -BearerToken $masterToken
    $kcPromoted = @($kcPromotedRes.Json)[0]
    Assert-Equal "Keycloak 26 promoted client enabled=true" $kcPromoted.enabled $true
    Assert-True "Keycloak 26 promoted client preserved redirectUris" `
        (@($kcPromoted.redirectUris) -contains "https://erp-e2e.cty-b.sso.local/login/oauth2/code/sso") `
        "redirectUris=$($kcPromoted.redirectUris -join ',')"
    Assert-Equal "Keycloak 26 promoted client preserved pkce.code.challenge.method=S256" `
        $kcPromoted.attributes.'pkce.code.challenge.method' "S256"
    $audMapper = @($kcPromoted.protocolMappers) | Where-Object { $_.name -eq "$e2eAppClientId-audience" } | Select-Object -First 1
    Assert-True "Keycloak 26 promoted client preserved audience protocolMapper" `
        ($null -ne $audMapper -and $audMapper.config.'included.custom.audience' -eq $e2eAppClientId) `
        "protocolMappers=$($kcPromoted.protocolMappers | ConvertTo-Json -Compress)"
}
finally {
    Write-Host "`n--- 7. Cleanup Temporary Phase 2 E2E Resources ---"
    try {
        if (-not $masterToken) { $masterToken = Get-KeycloakMasterToken }
        # Delete temporary Keycloak realm, clients, and user
        Invoke-Http -Method "DELETE" -Url "$httpsBase/admin/realms/$e2eTenantSlug" -HostHeader $kcHost -BearerToken $masterToken | Out-Null
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $e2eAppClientId
        Remove-KcUserByUsername -MasterToken $masterToken -Realm "cty-b" -Username $e2eEmployeeCode
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "platform" -ClientId $e2eAdmin1ClientId
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "platform" -ClientId $e2eAdmin2ClientId

        # Delete temporary Vault secrets
        $prevErr = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv metadata delete "secret/sso/tenants/$e2eTenantSlug/clients/admin-portal" 2>$null | Out-Null
        docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv metadata delete "secret/sso/tenants/cty-b/clients/$e2eAppClientId" 2>$null | Out-Null
        $ErrorActionPreference = $prevErr

        # Delete temporary DB rows (preserve cty-b tenant!)
        Invoke-MgmtSql @"
DELETE FROM identity_records WHERE employee_code = '$e2eEmployeeCode';
DELETE FROM app_ip_configs WHERE application_id IN (SELECT id FROM applications WHERE client_id = '$e2eAppClientId');
DELETE FROM applications WHERE client_id = '$e2eAppClientId';
DELETE FROM admin_bindings WHERE email IN ('e2e-admin-1@sso.local', 'e2e-admin-2@sso.local') OR tenant_id IN (SELECT id FROM tenants WHERE slug = '$e2eTenantSlug');
DELETE FROM approval_requests WHERE operation_id LIKE 'e2e-%-$runRand';
DELETE FROM operations WHERE operation_id LIKE 'e2e-%-$runRand';
DELETE FROM outbox_events WHERE tenant_slug = '$e2eTenantSlug' OR payload_json LIKE '%$e2eEmployeeCode%';
DELETE FROM tenants WHERE slug = '$e2eTenantSlug';
"@ | Out-Null
        Write-Host "[PASS] Temporary E2E realm, clients, Vault secrets, and DB records cleaned up."
    } catch {
        Write-Host "[WARN] Cleanup encountered an error: $($_.Exception.Message)" -ForegroundColor Yellow
    }
}

# Run Phase 1 regression suite
Write-Host "`n--- Phase 1 Regression Check ---"
& (Join-Path $scriptDir "verify-phase1.ps1")
$phase1Exit = $LASTEXITCODE
Assert-Equal "Phase 1 regression script (verify-phase1.ps1) exit code" $phase1Exit 0

Write-Host ""
if ($failures.Count -gt 0) {
    Write-Host "=== PHASE 2 VERIFICATION FAILED ($($failures.Count) failures) ===" -ForegroundColor Red
    $failures | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}

Write-Host "=== ALL PHASE 2 ACCEPTANCE CHECKS PASSED ===" -ForegroundColor Green
exit 0
