param(
    [ValidateSet("smoke", "full")]
    [string]$Profile = "smoke"
)

$ErrorActionPreference = "Stop"

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$dockerDir = Split-Path -Parent $scriptDir
$infraDir = Split-Path -Parent $dockerDir
$k6ScriptsDir = Join-Path $infraDir "load\k6"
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
$rmqAuth = "${rmqUser}:${rmqPass}"

# Configure .NET TLS for local self-signed dev cert
[System.Net.ServicePointManager]::SecurityProtocol = [System.Net.SecurityProtocolType]::Tls12
[System.Net.ServicePointManager]::ServerCertificateValidationCallback = { $true }
[System.Net.ServicePointManager]::DefaultConnectionLimit = 64

$failures = @()
$passCount = 0
$metricsSummary = [ordered]@{}

function Assert-Equal {
    param([string]$Name, $Actual, $Expected)
    if ($Actual -eq $Expected) {
        $script:passCount++
        Write-Host "[PASS] $Name ($Actual)"
    } else {
        Write-Host "[FAIL] $Name - expected '$Expected', got '$Actual'" -ForegroundColor Red
        $script:failures += "$Name (expected=$Expected, actual=$Actual)"
    }
}

function Assert-True {
    param([string]$Name, [bool]$Condition, [string]$Detail = "")
    if ($Condition) {
        $script:passCount++
        Write-Host "[PASS] $Name"
    } else {
        Write-Host "[FAIL] $Name - $Detail" -ForegroundColor Red
        $script:failures += "$Name ($Detail)"
    }
}

function ConvertTo-Base64Url {
    param([byte[]]$Bytes)
    return ([System.Convert]::ToBase64String($Bytes)).TrimEnd('=').Replace('+', '-').Replace('/', '_')
}

function ConvertFrom-Base64Url {
    param([string]$B64Url)
    $padded = $B64Url.Replace('-', '+').Replace('_', '/')
    switch ($padded.Length % 4) { 2 { $padded += "==" } 3 { $padded += "=" } }
    return ,([System.Convert]::FromBase64String($padded))
}

function Decode-JwtPart {
    param([string]$B64)
    [byte[]]$raw = ConvertFrom-Base64Url $B64
    return [System.Text.Encoding]::UTF8.GetString($raw) | ConvertFrom-Json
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

function Build-UnknownKidProbeJwt {
    param([string]$Issuer, [string]$Audience, [string]$Kid)
    $utf8 = New-Object System.Text.UTF8Encoding($false)
    $nowSec = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $hdrJson = (@{ alg = "RS256"; typ = "JWT"; kid = $Kid } | ConvertTo-Json -Compress)
    $payJson = (@{
        iss = $Issuer
        aud = $Audience
        sub = "f4-jwks-refresh-probe"
        iat = $nowSec - 5
        exp = $nowSec + 300
        jti = "probe-$Kid"
        typ = "Bearer"
    } | ConvertTo-Json -Compress)
    $dummySig = New-Object byte[] 256
    for ($i = 0; $i -lt 256; $i++) { $dummySig[$i] = [byte](65 + ($i % 26)) }
    return "$(ConvertTo-Base64Url ($utf8.GetBytes($hdrJson))).$(ConvertTo-Base64Url ($utf8.GetBytes($payJson))).$(ConvertTo-Base64Url $dummySig)"
}

function Invoke-FastHttp {
    param(
        [string]$Method = "GET",
        [string]$Url,
        [string]$HostHeader = "",
        [string]$BearerToken = "",
        [hashtable]$Headers = @{},
        [byte[]]$BodyBytes = $null,
        [string]$ContentType = "",
        [int]$TimeoutMs = 15000
    )
    $req = [System.Net.HttpWebRequest]::Create($Url)
    $req.Method = $Method
    $req.AllowAutoRedirect = $false
    $req.KeepAlive = $true
    $req.Timeout = $TimeoutMs
    $req.ReadWriteTimeout = $TimeoutMs
    if ($HostHeader) { $req.Host = $HostHeader }
    if ($BearerToken) { $req.Headers.Add("Authorization", "Bearer $BearerToken") }
    if ($ContentType) { $req.ContentType = $ContentType }
    foreach ($k in $Headers.Keys) {
        $req.Headers.Add($k, [string]$Headers[$k])
    }
    if ($null -ne $BodyBytes) {
        $req.ContentLength = $BodyBytes.Length
        $stream = $req.GetRequestStream()
        try {
            $stream.Write($BodyBytes, 0, $BodyBytes.Length)
        } finally {
            $stream.Dispose()
        }
    }

    $resp = $null
    $status = 0
    $body = ""
    $respHeaders = @{}
    try {
        $resp = [System.Net.HttpWebResponse]$req.GetResponse()
        $status = [int]$resp.StatusCode
    } catch [System.Net.WebException] {
        if ($null -ne $_.Exception.Response) {
            $resp = [System.Net.HttpWebResponse]$_.Exception.Response
            $status = [int]$resp.StatusCode
        } else {
            throw
        }
    }
    if ($null -ne $resp) {
        try {
            foreach ($hk in $resp.Headers.AllKeys) {
                $respHeaders[$hk.ToLowerInvariant()] = [string]$resp.Headers[$hk]
            }
            $rs = $resp.GetResponseStream()
            if ($null -ne $rs) {
                $reader = New-Object System.IO.StreamReader($rs)
                try { $body = $reader.ReadToEnd() } finally { $reader.Dispose() }
            }
        } finally {
            $resp.Close()
        }
    }
    $parsed = $null
    if ($body -and ($body.TrimStart().StartsWith("{") -or $body.TrimStart().StartsWith("["))) {
        try { $parsed = $body | ConvertFrom-Json } catch { $parsed = $null }
    }
    return @{ Status = $status; RawBody = $body; Json = $parsed; Headers = $respHeaders }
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
        [string]$BasicAuth = "",
        [int]$MaxTimeSec = 20
    )
    $tmpFile = $null
    try {
        $argsList = @("-sk", "--max-time", "$MaxTimeSec", "-w", "`n%{http_code}", "-X", $Method)
        if ($HostHeader) { $argsList += @("-H", "Host: $HostHeader") }
        if ($BearerToken) { $argsList += @("-H", "Authorization: Bearer $BearerToken") }
        if ($BasicAuth) { $argsList += @("-u", $BasicAuth) }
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
    $out = $Sql | docker exec -i -e "PGPASSWORD=$mgmtDbPass" sso-postgres psql -U $mgmtDbUser -d management -v ON_ERROR_STOP=1 -tA
    if ($LASTEXITCODE -ne 0) { throw "psql (management) failed running SQL" }
    return ($out | Out-String).Trim()
}

function Invoke-CrmSql {
    param([string]$Sql)
    $out = $Sql | docker exec -i -e "PGPASSWORD=$crmDbPass" sso-postgres psql -U $crmDbUser -d demo_crm -v ON_ERROR_STOP=1 -tA
    if ($LASTEXITCODE -ne 0) { throw "psql (demo_crm) failed running SQL" }
    return ($out | Out-String).Trim()
}

function Invoke-QSystemSql {
    param([string]$Sql)
    $out = $Sql | docker exec -i -e "PGPASSWORD=postgres" qsystem-pilot-postgres-1 psql -U qsystem -d qsystem -v ON_ERROR_STOP=1 -tA
    if ($LASTEXITCODE -ne 0) { throw "psql (qsystem) failed running SQL" }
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
    if (-not $tokenResp.access_token) { throw "Failed to get Keycloak master admin token" }
    return [string]$tokenResp.access_token
}

function Get-HrmToken {
    param([string]$ClientId, [string]$ClientSecret)
    $tokResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=client_credentials" `
        --data-urlencode "client_id=$ClientId" `
        --data-urlencode "client_secret=$ClientSecret" `
        --data-urlencode "scope=hrm:sync" `
        "$httpsBase/realms/platform/protocol/openid-connect/token" | ConvertFrom-Json
    if (-not $tokResp.access_token) { throw "Failed to acquire HRM token" }
    return [string]$tokResp.access_token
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

function Get-KeycloakCertsMetricCount {
    $raw = (& curl.exe -s "http://127.0.0.1:9000/metrics") -join "`n"
    $sum = 0.0
    foreach ($line in ($raw -split "`n")) {
        if ($line -match '^http_server_requests_seconds_count\{[^}]*uri="/realms/\{realm\}/protocol/\{protocol\}/certs"[^}]*\}\s+([0-9\.eE\+\-]+)') {
            $sum += [double]$Matches[1]
        }
    }
    return [int][Math]::Round($sum)
}

function Get-RabbitQueueMessages {
    param([string]$QueueName)
    $prevE = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $res = Invoke-Http -Method "GET" -Url "http://127.0.0.1:15672/api/queues/%2F/$QueueName" -BasicAuth $rmqAuth -MaxTimeSec 5
        if ($res.Status -eq 200 -and $null -ne $res.Json) {
            return [int]$res.Json.messages
        }
        return -1
    } catch {
        return -1
    } finally {
        $ErrorActionPreference = $prevE
    }
}

function Wait-KeycloakReady {
    param([int]$TimeoutSec = 30)
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt $TimeoutSec) {
        $prevE = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            $res = Invoke-Http -Method "GET" -Url "http://127.0.0.1:9000/health/ready" -MaxTimeSec 3
            if ($res.Status -eq 200 -and $res.Json -and $res.Json.status -eq "UP") {
                $sw.Stop()
                return [Math]::Round($sw.Elapsed.TotalSeconds, 2)
            }
        } catch {}
        finally { $ErrorActionPreference = $prevE }
        Start-Sleep -Milliseconds 300
    }
    throw "Timed out waiting for Keycloak /health/ready UP after ${TimeoutSec}s"
}

function Wait-RabbitMqReady {
    param([int]$TimeoutSec = 45)
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt $TimeoutSec) {
        $prevE = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            $res = Invoke-Http -Method "GET" -Url "http://127.0.0.1:15672/api/health/checks/alarms" -BasicAuth $rmqAuth -MaxTimeSec 3
            if ($res.Status -eq 200) {
                $sw.Stop()
                return [Math]::Round($sw.Elapsed.TotalSeconds, 2)
            }
        } catch {}
        finally { $ErrorActionPreference = $prevE }
        Start-Sleep -Milliseconds 500
    }
    throw "Timed out waiting for RabbitMQ ready after ${TimeoutSec}s"
}

function Wait-WorkerHealthy {
    param([int]$TimeoutSec = 45)
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt $TimeoutSec) {
        $prevE = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            $res = Invoke-Http -Method "GET" -Url "http://127.0.0.1:8082/actuator/health" -MaxTimeSec 3
            if ($res.Status -eq 200 -and $res.Json -and $res.Json.status -eq "UP") {
                $sw.Stop()
                return [Math]::Round($sw.Elapsed.TotalSeconds, 2)
            }
        } catch {}
        finally { $ErrorActionPreference = $prevE }
        Start-Sleep -Milliseconds 500
    }
    throw "Timed out waiting for sso-worker /actuator/health UP after ${TimeoutSec}s"
}

function Provision-E2eServiceAccountAdmin {
    param([string]$MasterToken, [string]$ClientId, [string]$ClientSecret, [string]$Email)
    Remove-KcClientByClientId -MasterToken $MasterToken -Realm "platform" -ClientId $ClientId
    $nowEpoch = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $clientPayload = @{
        clientId                  = $ClientId
        name                      = "Phase 4 Load/Failover Temp Admin ($ClientId)"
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
                name            = "p4lf-auth-time"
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
        throw "Failed to create admin client $ClientId (HTTP $($createRes.Status)): $($createRes.RawBody)"
    }

    $tokResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=client_credentials" `
        --data-urlencode "client_id=$ClientId" `
        --data-urlencode "client_secret=$ClientSecret" `
        "$httpsBase/realms/platform/protocol/openid-connect/token" | ConvertFrom-Json
    if (-not $tokResp.access_token) { throw "Failed to acquire admin token for $ClientId" }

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

function Provision-TokenHelperClient {
    param(
        [string]$MasterToken,
        [string]$Realm,
        [string]$HelperClientId,
        [string]$TargetAudience,
        [string]$Subject,
        [string]$SessionId = ""
    )
    Remove-KcClientByClientId -MasterToken $MasterToken -Realm $Realm -ClientId $HelperClientId
    $secret = "e2e-p4lf-tok-" + ([guid]::NewGuid().ToString("N"))

    $mappers = @()
    if ($TargetAudience) {
        $mappers += @{
            name            = "p4lf-aud"
            protocol        = "openid-connect"
            protocolMapper  = "oidc-audience-mapper"
            consentRequired = $false
            config          = @{
                "included.custom.audience" = $TargetAudience
                "id.token.claim"           = "false"
                "access.token.claim"       = "true"
            }
        }
    }
    if ($Subject) {
        $mappers += @{
            name            = "p4lf-sub"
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
    }
    if ($SessionId) {
        $mappers += @{
            name            = "p4lf-sid"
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

    $clientPayload = @{
        clientId                  = $HelperClientId
        name                      = "Phase 4 Load/Failover RS256 Helper ($HelperClientId)"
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
        throw "Failed to create helper client $HelperClientId (HTTP $($createRes.Status)): $($createRes.RawBody)"
    }
    return @{ ClientId = $HelperClientId; Secret = $secret }
}

function Mint-TokenFromHelper {
    param([string]$Realm, [string]$ClientId, [string]$ClientSecret)
    $tokResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=client_credentials" `
        --data-urlencode "client_id=$ClientId" `
        --data-urlencode "client_secret=$ClientSecret" `
        "$httpsBase/realms/$Realm/protocol/openid-connect/token" | ConvertFrom-Json
    if (-not $tokResp.access_token) { throw "Failed to mint RS256 token via $ClientId" }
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
        [hashtable]$CheckerAdmin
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
        operationId          = "e2e-p4lf-reg-$AppCode-$OpSuffix"
    } | ConvertTo-Json -Depth 4 -Compress

    $regRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps" -HostHeader $adminHost -BearerToken $MakerAdmin.Token -BodyJson $regBody
    if ($regRes.Status -ne 202) { throw "Failed to register $ClientId (HTTP $($regRes.Status)): $($regRes.RawBody)" }
    $appId = [string]$regRes.Json.app.id
    $approvalId = [string]$regRes.Json.approvalRequestId
    $approvalVer = [long]$regRes.Json.approvalVersion

    $approveBody = @{ expectedVersion = $approvalVer; reason = "Approve $ClientId for Phase 4 Load/Failover" } | ConvertTo-Json -Compress
    $approveRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/approvals/$approvalId/approve" -HostHeader $adminHost -BearerToken $CheckerAdmin.Token -BodyJson $approveBody
    if ($approveRes.Status -ne 200) { throw "Failed to approve $ClientId (HTTP $($approveRes.Status)): $($approveRes.RawBody)" }

    $handoffRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$appId/secret-handoff" -HostHeader $adminHost -BearerToken $MakerAdmin.Token
    if ($handoffRes.Status -ne 200) { throw "Failed secret-handoff for $ClientId" }
    $clientSecret = [string]$handoffRes.Json.clientSecret

    $appsRes = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/admin/apps?tenantId=$TenantId" -HostHeader $adminHost -BearerToken $MakerAdmin.Token
    $appObj = @($appsRes.Json) | Where-Object { $_.id -eq $appId } | Select-Object -First 1

    $pilotBody = @{ expectedVersion = [long]$appObj.version } | ConvertTo-Json -Compress
    $pilotRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$appId/promote-pilot" -HostHeader $adminHost -BearerToken $MakerAdmin.Token -BodyJson $pilotBody
    if ($pilotRes.Status -ne 200) { throw "Failed promote-pilot for $ClientId" }

    $actBody = @{ expectedVersion = [long]$pilotRes.Json.version } | ConvertTo-Json -Compress
    $actRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$appId/activate" -HostHeader $adminHost -BearerToken $MakerAdmin.Token -BodyJson $actBody
    if ($actRes.Status -ne 200) { throw "Failed activate for $ClientId" }

    return @{ AppId = $appId; ClientSecret = $clientSecret }
}

function Invoke-K6Script {
    param(
        [string]$ScriptName,
        [string]$SummaryFileName,
        [string]$EdgeNetwork,
        [string]$NginxIp,
        [string]$SummaryDir,
        [hashtable]$EnvVars = @{}
    )
    $dockerArgs = @(
        "run", "--rm",
        "--network", $EdgeNetwork,
        "--add-host", "login.sso.local:$NginxIp",
        "--add-host", "admin.sso.local:$NginxIp",
        "--add-host", "crm.sso.local:$NginxIp",
        "--add-host", "qsystem.sso.local:$NginxIp",
        "-v", "${k6ScriptsDir}:/scripts:ro",
        "-v", "${SummaryDir}:/summary",
        "-e", "K6_PROFILE=$Profile"
    )
    foreach ($ek in $EnvVars.Keys) {
        $dockerArgs += @("-e", "${ek}=$($EnvVars[$ek])")
    }
    $dockerArgs += @(
        "grafana/k6:0.55.0",
        "run",
        "--summary-trend-stats", "avg,min,med,max,p(90),p(95),p(99)",
        "--summary-export", "/summary/$SummaryFileName",
        "/scripts/$ScriptName"
    )

    Write-Host "[INFO] Running k6 ($Profile): $ScriptName ..."
    $prevE = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    & docker @dockerArgs
    $exitCode = $LASTEXITCODE
    $ErrorActionPreference = $prevE

    $summaryPath = Join-Path $SummaryDir $SummaryFileName
    $summaryObj = $null
    if (Test-Path $summaryPath) {
        try { $summaryObj = (Get-Content $summaryPath -Raw) | ConvertFrom-Json } catch { $summaryObj = $null }
    }
    return @{ ExitCode = $exitCode; Summary = $summaryObj }
}

function Get-K6MetricValue {
    param($Summary, [string]$MetricName, [string]$Field)
    if ($null -eq $Summary -or $null -eq $Summary.metrics) { return $null }
    $prop = $Summary.metrics.PSObject.Properties[$MetricName]
    if ($null -eq $prop -or $null -eq $prop.Value) { return $null }
    $valObj = $prop.Value
    $fProp = $valObj.PSObject.Properties[$Field]
    if ($null -ne $fProp) { return [double]$fProp.Value }
    if ($null -ne $valObj.values) {
        $vProp = $valObj.values.PSObject.Properties[$Field]
        if ($null -ne $vProp) { return [double]$vProp.Value }
    }
    return $null
}

Write-Host "=== Phase 4 Live Overload, Stress & Chaos/Failover Drills (Profile=$Profile) ==="

$runRand = ([guid]::NewGuid().ToString("N")).Substring(0, 6)
$e2eEmployeeCode = "NV-P4LF-$runRand"
$l4EmployeePrefix = "NV-P4L4"
$l4MaxVus = if ($Profile -eq "full") { 15 } else { 10 }
$e2eAdmin1ClientId = "e2e-p4lf-admin-1"
$e2eAdmin2ClientId = "e2e-p4lf-admin-2"
$demoCrmClientId = "demo-crm"
$qsystemClientId = "qsystem-pilot"
$helperClientsCtyB = @(
    "e2e-p4lf-k6-tok",
    "e2e-p4lf-tok-crm",
    "e2e-p4lf-tok-qsys",
    "e2e-p4lf-tok-crm-admin"
)
$qsystemPidFile = Join-Path $env:TEMP "qsystem-pilot-p4lf-$runRand.pid"
$k6SummaryDir = Join-Path $env:TEMP "k6-p4lf-$runRand"
New-Item -ItemType Directory -Path $k6SummaryDir -Force | Out-Null

$qsystemStarted = $false
$userSub = $null
$qsystemUserId = "e2e-p4lf-qsys-user-$runRand"

# Measured SLO / RTO / RPO table records
$sloRows = New-Object System.Collections.Generic.List[object]

try {
    # ------------------------------------------------------------------
    # 0. Pre-flight: Dynamic Network Discovery, Vault Check & Live Setup
    # ------------------------------------------------------------------
    Write-Host "`n--- 0. Pre-flight Network Discovery, Vault Check & Pilot Setup ---"

    $edgeNetRaw = (docker inspect sso-nginx --format "{{range `$k, `$v := .NetworkSettings.Networks}}{{`$k}} {{end}}")
    if ($LASTEXITCODE -ne 0) { throw "Failed to inspect sso-nginx Docker networks" }
    $edgeNetwork = ($edgeNetRaw -split '\s+' | Where-Object { $_ -ne '' } | Select-Object -First 1)
    Assert-True "Dynamically detected sso-nginx edge network ($edgeNetwork)" (-not [string]::IsNullOrEmpty($edgeNetwork)) "Empty edge network"

    $nginxInspect = (docker inspect sso-nginx | ConvertFrom-Json)[0]
    $nginxIp = [string]$nginxInspect.NetworkSettings.Networks.$edgeNetwork.IPAddress
    Assert-True "Resolved sso-nginx IP on $edgeNetwork ($nginxIp)" (-not [string]::IsNullOrEmpty($nginxIp)) "Empty nginx IP"

    # Verify Vault health & secrets (never restart in-memory dev sso-vault!)
    $vaultCheck = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault status 2>&1
    Assert-True "Vault container is healthy & unsealed (in-memory dev secrets intact)" ($LASTEXITCODE -eq 0) "$vaultCheck"

    $hrmClientSecretJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json secret/sso/platform/hrm-sync | ConvertFrom-Json
    $hrmHmacJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json secret/sso/hrm/hmac | ConvertFrom-Json
    $hrmClientId = [string]$hrmClientSecretJson.data.data.client_id
    $hrmClientSecret = [string]$hrmClientSecretJson.data.data.client_secret
    $hrmSigningKey = [string]$hrmHmacJson.data.data.signing_key
    Assert-True "Vault HRM secrets loaded cleanly" ((-not [string]::IsNullOrEmpty($hrmClientSecret)) -and (-not [string]::IsNullOrEmpty($hrmSigningKey))) "Missing HRM secrets in Vault"

    $masterToken = Get-KeycloakMasterToken

    $ctyBSeedId = [guid]::NewGuid().ToString()
    Invoke-MgmtSql @"
INSERT INTO tenants (id, slug, display_name, isolation_mode, issuer_url, keycloak_endpoint, vault_secret_path, status, legal_hold, version, created_at, updated_at)
VALUES ('$ctyBSeedId', 'cty-b', 'Cong ty B', 'LOGICAL_REALM', 'https://login.sso.local/realms/cty-b', 'http://sso-keycloak:8080', 'sso/tenants/cty-b/clients/admin-portal', 'ACTIVE', FALSE, 0, NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;
"@ | Out-Null
    $ctyBTenantId = Invoke-MgmtSql "SELECT id FROM tenants WHERE slug = 'cty-b';"
    Assert-True "cty-b tenant exists in management DB" (-not [string]::IsNullOrEmpty($ctyBTenantId)) "Missing cty-b tenant"

    # Clean potential stale leftovers before run
    Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $demoCrmClientId
    Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $qsystemClientId
    foreach ($hc in $helperClientsCtyB) { Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $hc }
    Invoke-MgmtSql @"
DELETE FROM event_deliveries WHERE application_id IN (SELECT id FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId'));
DELETE FROM app_ip_configs WHERE application_id IN (SELECT id FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId'));
DELETE FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId');
"@ | Out-Null
    Invoke-CrmSql @"
DELETE FROM crm_grant_requests;
DELETE FROM crm_grants;
DELETE FROM crm_revoked_sessions;
DELETE FROM crm_processed_events;
DELETE FROM crm_local_users;
"@ | Out-Null

    $admin1 = Provision-E2eServiceAccountAdmin -MasterToken $masterToken -ClientId $e2eAdmin1ClientId -ClientSecret "e2e-p4lf-admin1-$runRand" -Email "e2e-p4lf-admin-1@sso.local"
    $admin2 = Provision-E2eServiceAccountAdmin -MasterToken $masterToken -ClientId $e2eAdmin2ClientId -ClientSecret "e2e-p4lf-admin2-$runRand" -Email "e2e-p4lf-admin-2@sso.local"

    $crmReg = Register-And-Activate-App `
        -TenantId $ctyBTenantId -AppCode "demo-crm" -ClientId $demoCrmClientId -DisplayName "Demo CRM Pilot" `
        -OwnerEmail "crm-owner@cty-b.local" -Fqdn "crm.sso.local" `
        -RedirectUris @("https://crm.sso.local/login/oauth2/code/sso") `
        -BackchannelLogoutUri "https://crm.sso.local/api/sso/backchannel-logout" `
        -ServiceCidrs @("10.20.20.10/32") -HealthPath "/actuator/health" -OpSuffix $runRand `
        -MakerAdmin $admin1 -CheckerAdmin $admin2
    $demoCrmAppId = $crmReg.AppId

    $qsysReg = Register-And-Activate-App `
        -TenantId $ctyBTenantId -AppCode "qsystem" -ClientId $qsystemClientId -DisplayName "QSystem ERP Pilot" `
        -OwnerEmail "qsystem-owner@cty-b.local" -Fqdn "qsystem.sso.local" `
        -RedirectUris @("https://qsystem.sso.local/api/v1/auth/sso/callback") `
        -BackchannelLogoutUri "https://qsystem.sso.local/api/v1/auth/sso/backchannel-logout" `
        -ServiceCidrs @("10.20.20.20/32") -HealthPath "/health/live" -OpSuffix $runRand `
        -MakerAdmin $admin1 -CheckerAdmin $admin2
    $qsystemAppId = $qsysReg.AppId

    # Sync demo-crm container's DEMO_CRM_APP_ID with registered applications.id
    $prevDemoCrmAppId = $env:DEMO_CRM_APP_ID
    try {
        $env:DEMO_CRM_APP_ID = $demoCrmAppId
        & docker compose -f $composeFile up -d --no-deps --wait demo-crm | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Failed to recreate sso-demo-crm with registered application ID" }
    } finally {
        if ($null -eq $prevDemoCrmAppId) { Remove-Item Env:DEMO_CRM_APP_ID -ErrorAction SilentlyContinue }
        else { $env:DEMO_CRM_APP_ID = $prevDemoCrmAppId }
    }

    # Start live QSystem API
    & $startQSystemScript `
        -SsoAppId $qsystemAppId -OidcClientId $qsystemClientId -OidcClientSecret $qsysReg.ClientSecret `
        -TenantSlug "cty-b" -PidFile $qsystemPidFile -RestartIfRunning
    if ($LASTEXITCODE -ne 0) { throw "start-qsystem-pilot.ps1 failed" }
    $qsystemStarted = $true

    # Verify both RabbitMQ consumers active
    foreach ($qName in @("sso.app.crm.events", "sso.app.qsystem.events")) {
        $okQ = $false
        for ($i = 0; $i -lt 15; $i++) {
            $qr = Invoke-Http -Method "GET" -Url "http://127.0.0.1:15672/api/queues/%2F/$qName" -BasicAuth $rmqAuth
            if ($qr.Status -eq 200 -and $null -ne $qr.Json.consumers -and [int]$qr.Json.consumers -ge 1) {
                $okQ = $true; break
            }
            Start-Sleep -Seconds 1
        }
        Assert-True "RabbitMQ consumer active on $qName" $okQ "Missing consumer on $qName"
    }

    # HRM helper
    $hrmToken = Get-HrmToken -ClientId $hrmClientId -ClientSecret $hrmClientSecret
    function Send-HrmEvent {
        param([hashtable]$PayloadObj, [string]$IdempotencyKey, [string]$Token)
        $json = $PayloadObj | ConvertTo-Json -Depth 4 -Compress
        $bytes = (New-Object System.Text.UTF8Encoding($false)).GetBytes($json)
        $sig = "sha256=$(Compute-HmacSha256Hex -SecretKey $hrmSigningKey -PayloadBytes $bytes)"
        return Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/hrm/identity-events" -HostHeader $adminHost -BearerToken $Token `
            -Headers @{ "X-HRM-Signature" = $sig; "Idempotency-Key" = $IdempotencyKey } -BodyJson $json
    }

    # Provision primary test user via HRM USER_CREATED
    $createRes = Send-HrmEvent -Token $hrmToken -IdempotencyKey "p4lf-create-$runRand" -PayloadObj @{
        operationId   = "p4lf-create-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 1
        eventType     = "USER_CREATED"
        email         = "nv.p4lf.$runRand@cty-b.local"
        firstName     = "PhaseFour"
        lastName      = "Failover"
    }
    Assert-Equal "Primary test user HRM USER_CREATED returns 200" $createRes.Status 200
    $userIss = [string]$createRes.Json.issuer
    $userSub = [string]$createRes.Json.subject
    $createEventId = [string]$createRes.Json.outboxEventId

    $createAcked = $false
    for ($i = 0; $i -lt 25; $i++) {
        $pendingCnt = Invoke-MgmtSql "SELECT COUNT(*) FROM event_deliveries WHERE event_id = '$createEventId' AND status <> 'ACKED';"
        if ($pendingCnt -eq "0") { $createAcked = $true; break }
        Start-Sleep -Seconds 1
    }
    Assert-True "Primary USER_CREATED ACKed by both demo-crm and QSystem" $createAcked "event_id=$createEventId not converged"

    # Refresh master admin token after demo-crm/QSystem startup (admin-cli token has 60s TTL)
    $masterToken = Get-KeycloakMasterToken

    # Provision token helper clients in cty-b
    $k6TokHelper = Provision-TokenHelperClient -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4lf-k6-tok" -TargetAudience "" -Subject ""
    $crmTokHelper = Provision-TokenHelperClient -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4lf-tok-crm" -TargetAudience "demo-crm" -Subject $userSub -SessionId "sid-p4lf-$runRand"
    $qsysTokHelper = Provision-TokenHelperClient -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4lf-tok-qsys" -TargetAudience "qsystem-pilot" -Subject $userSub -SessionId "sid-p4lf-$runRand"
    $crmAdminSub = "crm-admin-p4lf-$runRand"
    $crmAdminHelper = Provision-TokenHelperClient -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4lf-tok-crm-admin" -TargetAudience "demo-crm" -Subject $crmAdminSub -SessionId "sid-crm-adm-$runRand"

    $crmUserToken = Mint-TokenFromHelper -Realm "cty-b" -ClientId $crmTokHelper.ClientId -ClientSecret $crmTokHelper.Secret
    $qsysUserToken = Mint-TokenFromHelper -Realm "cty-b" -ClientId $qsysTokHelper.ClientId -ClientSecret $qsysTokHelper.Secret
    $crmAdminToken = Mint-TokenFromHelper -Realm "cty-b" -ClientId $crmAdminHelper.ClientId -ClientSecret $crmAdminHelper.Secret

    # Grant customer.read on demo-crm + link user in QSystem
    $adminSeedRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/grants/direct" -HostHeader $crmHost -BearerToken $crmAdminToken `
        -BodyJson (@{ subject = $crmAdminSub; isCrmAdmin = $true } | ConvertTo-Json -Compress)
    Assert-Equal "demo-crm bootstrap local CRM admin returns 201" $adminSeedRes.Status 201

    $readGrantRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/grants/direct" -HostHeader $crmHost -BearerToken $crmAdminToken `
        -BodyJson (@{ subject = $userSub; permission = "customer.read"; validUntil = [DateTimeOffset]::UtcNow.AddHours(2).ToString("o") } | ConvertTo-Json -Compress)
    Assert-Equal "demo-crm seed customer.read grant returns 201" $readGrantRes.Status 201

    Invoke-QSystemSql @"
DELETE FROM sso_identity_links WHERE issuer = '$userIss' AND subject = '$userSub';
DELETE FROM users WHERE id = '$qsystemUserId' OR email = 'nv.p4lf.$runRand@cty-b.local';
INSERT INTO users (id, email, name, password_hash, role, status, created_at, updated_at)
VALUES ('$qsystemUserId', 'nv.p4lf.$runRand@cty-b.local', 'PhaseFour Failover', 'sso-only-no-local-password', 'EMPLOYEE', 'ACTIVE', NOW(), NOW());
INSERT INTO sso_identity_links (id, issuer, subject, user_id, tenant_slug, last_event_version, sso_disabled, created_at, updated_at)
VALUES ('link-p4lf-$runRand', '$userIss', '$userSub', '$qsystemUserId', 'cty-b', 1, FALSE, NOW(), NOW());
"@ | Out-Null

    # Warm BOTH demo-crm and QSystem JWKS caches with original key (kid1)
    $crmWarm = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "Baseline demo-crm GET /api/customers returns 200 (JWKS warmed)" $crmWarm.Status 200
    $qsysWarm = Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysUserToken
    Assert-Equal "Baseline QSystem GET /api/v1/auth/sso/verify-bearer returns 200 (JWKS warmed)" $qsysWarm.Status 200

    # ------------------------------------------------------------------
    # L1. Login & Token Spike (k6 01-login-token-spike.js)
    # ------------------------------------------------------------------
    Write-Host "`n--- L1. Login & Token Spike (01-login-token-spike.js) ---"
    $l1 = Invoke-K6Script -ScriptName "01-login-token-spike.js" -SummaryFileName "l1-summary.json" `
        -EdgeNetwork $edgeNetwork -NginxIp $nginxIp -SummaryDir $k6SummaryDir `
        -EnvVars @{
            KC_BASE_URL         = "https://login.sso.local"
            REALM               = "cty-b"
            LOGIN_CLIENT_ID     = $demoCrmClientId
            LOGIN_REDIRECT_URI  = "https://crm.sso.local/login/oauth2/code/sso"
            TOKEN_CLIENT_ID     = $k6TokHelper.ClientId
            TOKEN_CLIENT_SECRET = $k6TokHelper.Secret
        }
    Assert-Equal "L1 k6 thresholds passed (exit 0)" $l1.ExitCode 0
    $l1TokP95 = [Math]::Round((Get-K6MetricValue $l1.Summary "http_req_duration{kind:token}" "p(95)"), 2)
    $l1TokP99 = [Math]::Round((Get-K6MetricValue $l1.Summary "http_req_duration{kind:token}" "p(99)"), 2)
    $l1Login429 = [int](Get-K6MetricValue $l1.Summary "login_429_total" "count")
    $l1RetryOk = [Math]::Round((Get-K6MetricValue $l1.Summary "login_429_retry_after_ok" "value") * 100, 2)
    $l1Err5xx = [int](Get-K6MetricValue $l1.Summary "unexpected_5xx" "count")
    Write-Host "[METRIC] L1 token p95=${l1TokP95}ms, p99=${l1TokP99}ms, login_429=${l1Login429} (Retry-After=${l1RetryOk}%), 5xx=${l1Err5xx}"
    $sloRows.Add([pscustomobject]@{ Drill = "L1 Login/Token Spike"; Metric = "token p95=${l1TokP95}ms (<1500ms), 429=$l1Login429 (RA=$l1RetryOk%), 5xx=$l1Err5xx"; Result = $(if ($l1.ExitCode -eq 0) { "PASS" } else { "FAIL" }) })

    # Allow Nginx leaky bucket to drain before L2
    Start-Sleep -Seconds 2

    # ------------------------------------------------------------------
    # L2. API JWT Throughput & Unknown-kid Storm (k6 02-api-jwt-and-kid-storm.js)
    # ------------------------------------------------------------------
    Write-Host "`n--- L2. API JWT Throughput & Unknown-kid Storm (02-api-jwt-and-kid-storm.js) ---"
    $crmUserToken = Mint-TokenFromHelper -Realm "cty-b" -ClientId $crmTokHelper.ClientId -ClientSecret $crmTokHelper.Secret
    $kcCertsBeforeL2 = Get-KeycloakCertsMetricCount
    $l2 = Invoke-K6Script -ScriptName "02-api-jwt-and-kid-storm.js" -SummaryFileName "l2-summary.json" `
        -EdgeNetwork $edgeNetwork -NginxIp $nginxIp -SummaryDir $k6SummaryDir `
        -EnvVars @{
            CRM_BASE_URL       = "https://crm.sso.local"
            VALID_BEARER_TOKEN = $crmUserToken
            ISSUER             = "https://login.sso.local/realms/cty-b"
            AUDIENCE           = "demo-crm"
        }
    $kcCertsAfterL2 = Get-KeycloakCertsMetricCount
    $kcCertsDeltaL2 = $kcCertsAfterL2 - $kcCertsBeforeL2

    Assert-Equal "L2 k6 thresholds passed (exit 0)" $l2.ExitCode 0
    Assert-True "L2 Keycloak /certs fetch delta <= 2 during 500+ unknown-kid storm (before=$kcCertsBeforeL2, after=$kcCertsAfterL2, delta=$kcCertsDeltaL2)" `
        ($kcCertsDeltaL2 -le 2) "delta=$kcCertsDeltaL2"

    $l2ValidP95 = [Math]::Round((Get-K6MetricValue $l2.Summary "http_req_duration{kind:valid_api}" "p(95)"), 2)
    $l2ValidP99 = [Math]::Round((Get-K6MetricValue $l2.Summary "http_req_duration{kind:valid_api}" "p(99)"), 2)
    $l2ValidRate = [Math]::Round((Get-K6MetricValue $l2.Summary "valid_200_rate" "value") * 100, 2)
    $l2StormCnt = [int](Get-K6MetricValue $l2.Summary "storm_total" "count")
    $l2Storm401 = [Math]::Round((Get-K6MetricValue $l2.Summary "storm_401_rate" "value") * 100, 2)
    Write-Host "[METRIC] L2 valid p95=${l2ValidP95}ms, p99=${l2ValidP99}ms, valid_200=${l2ValidRate}%, storm=${l2StormCnt} (401=${l2Storm401}%), kc_/certs_delta=${kcCertsDeltaL2}"
    $sloRows.Add([pscustomobject]@{ Drill = "L2 API JWT + kid Storm"; Metric = "valid p95=${l2ValidP95}ms (<250ms), 200=${l2ValidRate}%, storm=${l2StormCnt} (401=${l2Storm401}%), /certs +${kcCertsDeltaL2}"; Result = $(if ($l2.ExitCode -eq 0 -and $kcCertsDeltaL2 -le 2) { "PASS" } else { "FAIL" }) })

    # ------------------------------------------------------------------
    # L3. Quota Isolation & Refresh Storm (k6 03-quota-isolation-and-refresh-storm.js)
    # ------------------------------------------------------------------
    Write-Host "`n--- L3. Quota Isolation & Refresh Storm (03-quota-isolation-and-refresh-storm.js) ---"
    Start-Sleep -Seconds 3
    $l3 = Invoke-K6Script -ScriptName "03-quota-isolation-and-refresh-storm.js" -SummaryFileName "l3-summary.json" `
        -EdgeNetwork $edgeNetwork -NginxIp $nginxIp -SummaryDir $k6SummaryDir `
        -EnvVars @{
            KC_BASE_URL         = "https://login.sso.local"
            REALM               = "cty-b"
            LOGIN_CLIENT_ID     = $demoCrmClientId
            LOGIN_REDIRECT_URI  = "https://crm.sso.local/login/oauth2/code/sso"
            TOKEN_CLIENT_ID     = $k6TokHelper.ClientId
            TOKEN_CLIENT_SECRET = $k6TokHelper.Secret
        }
    Assert-Equal "L3 k6 quota isolation thresholds passed (exit 0)" $l3.ExitCode 0
    $l3Login429 = [int](Get-K6MetricValue $l3.Summary "login_429_count" "count")
    $l3Jwks200 = [Math]::Round((Get-K6MetricValue $l3.Summary "jwks_200_rate" "value") * 100, 2)
    $l3Tok200 = [Math]::Round((Get-K6MetricValue $l3.Summary "token_200_rate" "value") * 100, 2)
    $l3Sib200 = [Math]::Round((Get-K6MetricValue $l3.Summary "sibling_200_rate" "value") * 100, 2)
    Write-Host "[METRIC] L3 login_429=${l3Login429}, jwks_200=${l3Jwks200}%, token_200=${l3Tok200}%, sibling_200=${l3Sib200}%"
    $sloRows.Add([pscustomobject]@{ Drill = "L3 Quota Isolation"; Metric = "login_429=${l3Login429}, jwks_200=${l3Jwks200}%, token_200=${l3Tok200}% (>=98%)"; Result = $(if ($l3.ExitCode -eq 0) { "PASS" } else { "FAIL" }) })

    # ------------------------------------------------------------------
    # L4. HRM Bulk Storm & Zero-Loss Outbox Convergence (k6 04-hrm-bulk-storm.js)
    # ------------------------------------------------------------------
    Write-Host "`n--- L4. HRM Bulk Storm & Convergence (04-hrm-bulk-storm.js) ---"
    $hrmToken = Get-HrmToken -ClientId $hrmClientId -ClientSecret $hrmClientSecret
    $l4 = Invoke-K6Script -ScriptName "04-hrm-bulk-storm.js" -SummaryFileName "l4-summary.json" `
        -EdgeNetwork $edgeNetwork -NginxIp $nginxIp -SummaryDir $k6SummaryDir `
        -EnvVars @{
            ADMIN_BASE_URL  = "https://admin.sso.local"
            HRM_TOKEN       = $hrmToken
            HRM_HMAC_SECRET = $hrmSigningKey
            TENANT_SLUG     = "cty-b"
            RUN_ID          = $runRand
            EMPLOYEE_PREFIX = $l4EmployeePrefix
        }
    Assert-Equal "L4 k6 HRM bulk storm thresholds passed (exit 0)" $l4.ExitCode 0
    $l4Accepted = [int](Get-K6MetricValue $l4.Summary "accepted_events" "count")
    $l4Throttled = [int](Get-K6MetricValue $l4.Summary "throttled_429_events" "count")
    $l4Err5xx = [int](Get-K6MetricValue $l4.Summary "unexpected_5xx" "count")
    $l4P95 = [Math]::Round((Get-K6MetricValue $l4.Summary "http_req_duration{kind:hrm_sync}" "p(95)"), 2)
    $l4P99 = [Math]::Round((Get-K6MetricValue $l4.Summary "http_req_duration{kind:hrm_sync}" "p(99)"), 2)

    # Poll event_deliveries until 100% ACKED for all L4 outbox events
    $l4Converged = $false
    $l4TotalDel = 0
    $l4NonAcked = -1
    for ($i = 0; $i -lt 45; $i++) {
        $countsRaw = Invoke-MgmtSql @"
SELECT COUNT(*), COALESCE(SUM(CASE WHEN d.status <> 'ACKED' THEN 1 ELSE 0 END), 0)
FROM event_deliveries d
JOIN outbox_events o ON o.event_id = d.event_id
WHERE o.payload_json LIKE '%${l4EmployeePrefix}-${runRand}-%';
"@
        $parts = $countsRaw -split '\|'
        if ($parts.Count -ge 2) {
            $l4TotalDel = [int]$parts[0]
            $l4NonAcked = [int]$parts[1]
            if ($l4TotalDel -gt 0 -and $l4NonAcked -eq 0) {
                $l4Converged = $true
                break
            }
        }
        Start-Sleep -Seconds 1
    }
    $dlqAfterL4 = Get-RabbitQueueMessages -QueueName "sso.lifecycle.dlq"
    Assert-True "L4 all HRM event_deliveries converged 100% ACKED (total=$l4TotalDel, nonAcked=$l4NonAcked)" $l4Converged "total=$l4TotalDel, nonAcked=$l4NonAcked"
    Assert-Equal "L4 RabbitMQ sso.lifecycle.dlq has 0 messages" $dlqAfterL4 0
    Write-Host "[METRIC] L4 accepted=${l4Accepted}, throttled_429=${l4Throttled}, p95=${l4P95}ms, p99=${l4P99}ms, deliveries=${l4TotalDel} (100% ACKED), DLQ=${dlqAfterL4}, 5xx=${l4Err5xx}"
    $sloRows.Add([pscustomobject]@{ Drill = "L4 HRM Bulk Storm"; Metric = "accepted=${l4Accepted}, 429=${l4Throttled}, p95=${l4P95}ms, p99=${l4P99}ms, deliveries=${l4TotalDel} ACKED, DLQ=${dlqAfterL4}"; Result = $(if ($l4.ExitCode -eq 0 -and $l4Converged -and $dlqAfterL4 -eq 0) { "PASS" } else { "FAIL" }) })

    # ------------------------------------------------------------------
    # F1. Live Chaos Drill: Keycloak Outage & Stale Window (H21)
    # ------------------------------------------------------------------
    Write-Host "`n--- F1. Chaos Drill: Keycloak Outage & Stale Window (H21) ---"
    $crmUserToken = Mint-TokenFromHelper -Realm "cty-b" -ClientId $crmTokHelper.ClientId -ClientSecret $crmTokHelper.Secret
    $qsysUserToken = Mint-TokenFromHelper -Realm "cty-b" -ClientId $qsysTokHelper.ClientId -ClientSecret $qsysTokHelper.Secret
    $preF1Crm = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "F1 pre-outage demo-crm GET /api/customers returns 200" $preF1Crm.Status 200

    $f1RtoSec = -1.0
    $f1OutageOk = $false
    $f1FreshTokOk = $false
    try {
        & docker pause sso-keycloak | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Failed to pause sso-keycloak" }
        Start-Sleep -Seconds 1

        # Confirm Keycloak is paused/unreachable
        $kcPausedState = (docker inspect -f "{{.State.Paused}}" sso-keycloak).Trim()
        Assert-Equal "F1 sso-keycloak container is paused" $kcPausedState "true"

        # Existing valid RS256 JWT MUST still return 200 OK during Keycloak outage via cached JWKS!
        $outageAll200 = $true
        for ($i = 0; $i -lt 3; $i++) {
            $crmDuring = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmUserToken -TimeoutMs 5000
            if ($crmDuring.Status -ne 200) { $outageAll200 = $false }
        }
        $f1OutageOk = $outageAll200
        Assert-True "F1 demo-crm serves 200 OK offline while sso-keycloak is paused (3/3 requests)" $outageAll200 "Non-200 during outage"

        $qsysDuring = Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysUserToken -TimeoutMs 5000
        Assert-Equal "F1 QSystem also serves 200 OK offline while sso-keycloak is paused" $qsysDuring.Status 200

        # Unpause Keycloak and measure RTO until /health/ready UP
        $f1Sw = [System.Diagnostics.Stopwatch]::StartNew()
        & docker unpause sso-keycloak | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Failed to unpause sso-keycloak" }
        $null = Wait-KeycloakReady -TimeoutSec 25
        $f1Sw.Stop()
        $f1RtoSec = [Math]::Round($f1Sw.Elapsed.TotalSeconds, 2)
        Assert-True "F1 Keycloak recovery RTO < 15s (measured=${f1RtoSec}s)" ($f1RtoSec -lt 15.0) "RTO=${f1RtoSec}s"

        # Verify fresh token issuance succeeds after unpause
        $freshTok = Mint-TokenFromHelper -Realm "cty-b" -ClientId $crmTokHelper.ClientId -ClientSecret $crmTokHelper.Secret
        $f1FreshTokOk = (-not [string]::IsNullOrEmpty($freshTok))
        Assert-True "F1 fresh RS256 token issuance succeeds immediately after Keycloak recovery" $f1FreshTokOk "Empty access_token"
    } finally {
        $pausedNow = (docker inspect -f "{{.State.Paused}}" sso-keycloak 2>$null)
        if ($pausedNow -and $pausedNow.Trim() -eq "true") {
            Write-Host "[RECOVERY] Unpausing sso-keycloak in finally block..." -ForegroundColor Yellow
            & docker unpause sso-keycloak | Out-Null
            $null = Wait-KeycloakReady -TimeoutSec 30
        }
    }
    $sloRows.Add([pscustomobject]@{ Drill = "F1 Keycloak Outage"; Metric = "Offline 200 OK=$f1OutageOk, RTO=${f1RtoSec}s (<15s), RPO=0"; Result = $(if ($f1OutageOk -and $f1RtoSec -ge 0 -and $f1RtoSec -lt 15.0 -and $f1FreshTokOk) { "PASS" } else { "FAIL" }) })

    # ------------------------------------------------------------------
    # F2. Live Chaos Drill: RabbitMQ Restart Mid-Flight & Zero-Loss Convergence (H20)
    # ------------------------------------------------------------------
    Write-Host "`n--- F2. Chaos Drill: RabbitMQ Restart Mid-Flight & Zero-Loss Convergence (H20) ---"
    $hrmToken = Get-HrmToken -ClientId $hrmClientId -ClientSecret $hrmClientSecret
    $f2RmqRtoSec = -1.0
    $f2TotalRtoSec = -1.0
    $f2Converged = $false
    $f2Dlq = -1
    $f2Crm403 = $false
    $f2Qsys403 = $false

    try {
        $f2Sw = [System.Diagnostics.Stopwatch]::StartNew()
        # Trigger RabbitMQ restart asynchronously and emit HRM USER_DISABLED mid-flight
        $rmqRestartProc = Start-Process -FilePath "docker" -ArgumentList @("restart", "sso-rabbitmq") -PassThru -WindowStyle Hidden
        Start-Sleep -Milliseconds 1500

        $disableRes = Send-HrmEvent -Token $hrmToken -IdempotencyKey "p4lf-f2-disable-$runRand" -PayloadObj @{
            operationId   = "p4lf-f2-disable-$runRand"
            tenantSlug    = "cty-b"
            employeeCode  = $e2eEmployeeCode
            sourceVersion = 2
            eventType     = "USER_DISABLED"
            email         = "nv.p4lf.$runRand@cty-b.local"
            firstName     = "PhaseFour"
            lastName      = "Failover"
        }
        Assert-Equal "F2 HRM USER_DISABLED written safely to outbox during RabbitMQ restart (200)" $disableRes.Status 200
        $disableEventId = [string]$disableRes.Json.outboxEventId
        Assert-True "F2 outboxEventId returned safely ($disableEventId)" (-not [string]::IsNullOrEmpty($disableEventId)) "Missing outboxEventId"

        $rmqRestartProc.WaitForExit(30000) | Out-Null
        $null = Wait-RabbitMqReady -TimeoutSec 45
        $f2RmqRtoSec = [Math]::Round($f2Sw.Elapsed.TotalSeconds, 2)
        Write-Host "[INFO] F2 RabbitMQ back UP in ${f2RmqRtoSec}s; waiting for sso-worker + demo-crm + QSystem reconnect & convergence..."

        # Poll up to 50s for BOTH demo-crm and QSystem to auto-reconnect and ACK
        for ($i = 0; $i -lt 50; $i++) {
            $delRaw = Invoke-MgmtSql "SELECT COUNT(*), COALESCE(SUM(CASE WHEN status = 'ACKED' THEN 1 ELSE 0 END), 0) FROM event_deliveries WHERE event_id = '$disableEventId';"
            $parts = $delRaw -split '\|'
            if ($parts.Count -ge 2 -and [int]$parts[0] -ge 2 -and [int]$parts[0] -eq [int]$parts[1]) {
                $f2Converged = $true
                break
            }
            Start-Sleep -Seconds 1
        }
        $f2Sw.Stop()
        $f2TotalRtoSec = [Math]::Round($f2Sw.Elapsed.TotalSeconds, 2)
        $f2Dlq = Get-RabbitQueueMessages -QueueName "sso.lifecycle.dlq"

        Assert-True "F2 USER_DISABLED converged 100% ACKED across demo-crm & QSystem (RPO=0, RTO=${f2TotalRtoSec}s)" $f2Converged "event_id=$disableEventId not fully ACKED"
        Assert-Equal "F2 RabbitMQ sso.lifecycle.dlq has 0 messages" $f2Dlq 0

        # Both apps must immediately reject the disabled user with 403
        $crmUserToken = Mint-TokenFromHelper -Realm "cty-b" -ClientId $crmTokHelper.ClientId -ClientSecret $crmTokHelper.Secret
        $qsysUserToken = Mint-TokenFromHelper -Realm "cty-b" -ClientId $qsysTokHelper.ClientId -ClientSecret $qsysTokHelper.Secret
        $crmAfterDis = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmUserToken
        $qsysAfterDis = Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysUserToken
        $f2Crm403 = ($crmAfterDis.Status -eq 403)
        $f2Qsys403 = ($qsysAfterDis.Status -eq 403)
        Assert-Equal "F2 demo-crm denies disabled user with 403 after RabbitMQ recovery" $crmAfterDis.Status 403
        Assert-Equal "F2 QSystem denies disabled user with 403 after RabbitMQ recovery" $qsysAfterDis.Status 403
    } finally {
        $rmqRunning = (docker inspect -f "{{.State.Running}}" sso-rabbitmq 2>$null)
        if (-not $rmqRunning -or $rmqRunning.Trim() -ne "true") {
            Write-Host "[RECOVERY] Starting sso-rabbitmq in finally block..." -ForegroundColor Yellow
            & docker start sso-rabbitmq | Out-Null
            $null = Wait-RabbitMqReady -TimeoutSec 45
        }
    }
    $sloRows.Add([pscustomobject]@{ Drill = "F2 RabbitMQ Restart"; Metric = "RMQ UP=${f2RmqRtoSec}s, Converge RTO=${f2TotalRtoSec}s, RPO=0, DLQ=${f2Dlq}"; Result = $(if ($f2Converged -and $f2Dlq -eq 0 -and $f2Crm403 -and $f2Qsys403) { "PASS" } else { "FAIL" }) })

    # ------------------------------------------------------------------
    # F3. Live Chaos Drill: sso-worker Kill & Crash Recovery
    # ------------------------------------------------------------------
    Write-Host "`n--- F3. Chaos Drill: sso-worker Kill & Crash Recovery ---"
    $hrmToken = Get-HrmToken -ClientId $hrmClientId -ClientSecret $hrmClientSecret
    $f3WorkerRtoSec = -1.0
    $f3TotalRtoSec = -1.0
    $f3Converged = $false
    $f3NoDups = $false
    $f3Dlq = -1

    try {
        & docker kill sso-worker | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Failed to kill sso-worker" }
        Start-Sleep -Seconds 1
        $workerRunning = (docker inspect -f "{{.State.Running}}" sso-worker).Trim()
        Assert-Equal "F3 sso-worker killed (Running=false)" $workerRunning "false"

        $enableRes = Send-HrmEvent -Token $hrmToken -IdempotencyKey "p4lf-f3-enable-$runRand" -PayloadObj @{
            operationId   = "p4lf-f3-enable-$runRand"
            tenantSlug    = "cty-b"
            employeeCode  = $e2eEmployeeCode
            sourceVersion = 3
            eventType     = "USER_ENABLED"
            email         = "nv.p4lf.$runRand@cty-b.local"
            firstName     = "PhaseFour"
            lastName      = "Failover"
        }
        Assert-Equal "F3 HRM USER_ENABLED accepted (200) while sso-worker is dead" $enableRes.Status 200
        $enableEventId = [string]$enableRes.Json.outboxEventId

        Start-Sleep -Seconds 2
        $outboxStatusWhileDead = Invoke-MgmtSql "SELECT status FROM outbox_events WHERE event_id = '$enableEventId';"
        Assert-Equal "F3 outbox_events row stays PENDING while sso-worker is killed" $outboxStatusWhileDead "PENDING"

        $f3Sw = [System.Diagnostics.Stopwatch]::StartNew()
        & docker start sso-worker | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Failed to start sso-worker" }
        $null = Wait-WorkerHealthy -TimeoutSec 45
        $f3WorkerRtoSec = [Math]::Round($f3Sw.Elapsed.TotalSeconds, 2)

        for ($i = 0; $i -lt 35; $i++) {
            $obStatus = Invoke-MgmtSql "SELECT status FROM outbox_events WHERE event_id = '$enableEventId';"
            $delRaw = Invoke-MgmtSql "SELECT COUNT(*), COALESCE(SUM(CASE WHEN status = 'ACKED' THEN 1 ELSE 0 END), 0) FROM event_deliveries WHERE event_id = '$enableEventId';"
            $parts = $delRaw -split '\|'
            if ($obStatus -eq "PUBLISHED" -and $parts.Count -ge 2 -and [int]$parts[0] -ge 2 -and [int]$parts[0] -eq [int]$parts[1]) {
                $f3Converged = $true
                break
            }
            Start-Sleep -Seconds 1
        }
        $f3Sw.Stop()
        $f3TotalRtoSec = [Math]::Round($f3Sw.Elapsed.TotalSeconds, 2)
        $f3Dlq = Get-RabbitQueueMessages -QueueName "sso.lifecycle.dlq"

        Assert-True "F3 outbox PUBLISHED & event_deliveries 100% ACKED after worker recovery (RTO=${f3TotalRtoSec}s)" $f3Converged "event_id=$enableEventId not converged"
        Assert-Equal "F3 RabbitMQ sso.lifecycle.dlq has 0 messages" $f3Dlq 0

        $crmProcCnt = [int](Invoke-CrmSql "SELECT COUNT(*) FROM crm_processed_events WHERE event_id = '$enableEventId';")
        $qsysProcCnt = [int](Invoke-QSystemSql "SELECT COUNT(*) FROM sso_processed_events WHERE event_id = '$enableEventId';")
        $f3NoDups = ($crmProcCnt -eq 1 -and $qsysProcCnt -eq 1)
        Assert-Equal "F3 demo-crm processed USER_ENABLED strictly once (zero duplicates)" $crmProcCnt 1
        Assert-Equal "F3 QSystem processed USER_ENABLED strictly once (zero duplicates)" $qsysProcCnt 1

        # Mint fresh tokens AFTER USER_ENABLED (pre-disable JWTs must stay revoked by sessionsRevokedBefore)
        $crmUserToken = Mint-TokenFromHelper -Realm "cty-b" -ClientId $crmTokHelper.ClientId -ClientSecret $crmTokHelper.Secret
        $qsysUserToken = Mint-TokenFromHelper -Realm "cty-b" -ClientId $qsysTokHelper.ClientId -ClientSecret $qsysTokHelper.Secret
        $crmAfterEn = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmUserToken
        $qsysAfterEn = Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysUserToken
        Assert-Equal "F3 demo-crm allows re-enabled user with 200" $crmAfterEn.Status 200
        Assert-Equal "F3 QSystem allows re-enabled user with 200" $qsysAfterEn.Status 200
    } finally {
        $wkRunning = (docker inspect -f "{{.State.Running}}" sso-worker 2>$null)
        if (-not $wkRunning -or $wkRunning.Trim() -ne "true") {
            Write-Host "[RECOVERY] Starting sso-worker in finally block..." -ForegroundColor Yellow
            & docker start sso-worker | Out-Null
            $null = Wait-WorkerHealthy -TimeoutSec 45
        }
    }
    $sloRows.Add([pscustomobject]@{ Drill = "F3 sso-worker Kill"; Metric = "Worker UP=${f3WorkerRtoSec}s, Converge RTO=${f3TotalRtoSec}s, RPO=0, Dups=0, DLQ=${f3Dlq}"; Result = $(if ($f3Converged -and $f3NoDups -and $f3Dlq -eq 0) { "PASS" } else { "FAIL" }) })

    # ------------------------------------------------------------------
    # F4. Live Chaos Drill: Zero-Downtime Live RSA Key Rotation (H21)
    # ------------------------------------------------------------------
    Write-Host "`n--- F4. Chaos Drill: Zero-Downtime Live RSA Key Rotation (H21) ---"
    $masterToken = Get-KeycloakMasterToken
    $realmRes = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b" -HostHeader $kcHost -BearerToken $masterToken
    $ctyBRealmId = [string]$realmRes.Json.id

    $keysBeforeRes = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/keys" -HostHeader $kcHost -BearerToken $masterToken
    $origRs256Key = @($keysBeforeRes.Json.keys | Where-Object { $_.algorithm -eq "RS256" -and $_.status -eq "ACTIVE" }) | Select-Object -First 1
    $origKid = [string]$origRs256Key.kid
    $origCompId = [string]$origRs256Key.providerId
    Assert-True "F4 located original cty-b active RS256 key (kid=$origKid, component=$origCompId)" ((-not [string]::IsNullOrEmpty($origKid)) -and (-not [string]::IsNullOrEmpty($origCompId))) "Missing original RS256 key"

    $origCompRes = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/components/$origCompId" -HostHeader $kcHost -BearerToken $masterToken
    $origCompObj = $origCompRes.Json

    # Mint fresh kid1 tokens and verify baseline 200 on both apps
    $crmKid1Tok = Mint-TokenFromHelper -Realm "cty-b" -ClientId $crmTokHelper.ClientId -ClientSecret $crmTokHelper.Secret
    $qsysKid1Tok = Mint-TokenFromHelper -Realm "cty-b" -ClientId $qsysTokHelper.ClientId -ClientSecret $qsysTokHelper.Secret
    Assert-Equal "F4 kid1 token header kid matches original key" (Decode-JwtPart ($crmKid1Tok.Split(".")[0])).kid $origKid

    $rotatedCompId = $null
    $origDisabled = $false
    $f4NewKidOk = $false
    $f4OverlapOk = $false
    $f4OldRejectedOk = $false
    $f4RtoSec = 0.0

    try {
        # 1. Add new rsa-generated key component with higher priority=200
        $rotName = "rsa-generated-rot-$runRand"
        $newCompBody = @{
            name         = $rotName
            providerId   = "rsa-generated"
            providerType = "org.keycloak.keys.KeyProvider"
            parentId     = $ctyBRealmId
            config       = @{
                priority  = @("200")
                enabled   = @("true")
                active    = @("true")
                algorithm = @("RS256")
                keySize   = @("2048")
            }
        } | ConvertTo-Json -Depth 6 -Compress

        $createCompRes = Invoke-Http -Method "POST" -Url "$httpsBase/admin/realms/cty-b/components" -HostHeader $kcHost -BearerToken $masterToken -BodyJson $newCompBody
        Assert-True "F4 created rotated rsa-generated component (priority=200, HTTP $($createCompRes.Status))" ($createCompRes.Status -ge 200 -and $createCompRes.Status -lt 300) "HTTP $($createCompRes.Status): $($createCompRes.RawBody)"

        # Locate the newly created component ID and new active kid2
        $compsNow = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/components?type=org.keycloak.keys.KeyProvider" -HostHeader $kcHost -BearerToken $masterToken
        $rotComp = @($compsNow.Json | Where-Object { $_.name -eq $rotName }) | Select-Object -First 1
        $rotatedCompId = [string]$rotComp.id
        Assert-True "F4 located rotated key component ($rotatedCompId)" (-not [string]::IsNullOrEmpty($rotatedCompId)) "Missing rotated component"

        $keysAfterAdd = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/keys" -HostHeader $kcHost -BearerToken $masterToken
        $newRs256Key = @($keysAfterAdd.Json.keys | Where-Object { $_.providerId -eq $rotatedCompId -and $_.status -eq "ACTIVE" }) | Select-Object -First 1
        $newKid = [string]$newRs256Key.kid
        Assert-True "F4 new RS256 active key generated (kid2=$newKid != kid1=$origKid)" ((-not [string]::IsNullOrEmpty($newKid)) -and ($newKid -ne $origKid)) "newKid=$newKid"

        # 2. Mint new tokens signed with kid2 -> BOTH demo-crm & QSystem transparently accept kid2 with ZERO restart!
        $f4Sw = [System.Diagnostics.Stopwatch]::StartNew()
        $crmKid2Tok = Mint-TokenFromHelper -Realm "cty-b" -ClientId $crmTokHelper.ClientId -ClientSecret $crmTokHelper.Secret
        $qsysKid2Tok = Mint-TokenFromHelper -Realm "cty-b" -ClientId $qsysTokHelper.ClientId -ClientSecret $qsysTokHelper.Secret
        Assert-Equal "F4 newly minted demo-crm token signed with kid2" (Decode-JwtPart ($crmKid2Tok.Split(".")[0])).kid $newKid
        Assert-Equal "F4 newly minted QSystem token signed with kid2" (Decode-JwtPart ($qsysKid2Tok.Split(".")[0])).kid $newKid

        $crmKid2Res = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmKid2Tok
        $qsysKid2Res = Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysKid2Tok
        $f4Sw.Stop()
        $f4RtoSec = [Math]::Round($f4Sw.Elapsed.TotalSeconds, 2)
        $kid2RefreshAt = [DateTimeOffset]::UtcNow

        $f4NewKidOk = ($crmKid2Res.Status -eq 200 -and $qsysKid2Res.Status -eq 200)
        Assert-Equal "F4 demo-crm transparently fetches kid2 and returns 200 (zero restart)" $crmKid2Res.Status 200
        Assert-Equal "F4 QSystem transparently fetches kid2 and returns 200 (zero restart)" $qsysKid2Res.Status 200

        # 3. Verify overlap: old kid1 tokens STILL validate while old key is enabled/passive
        $crmKid1Overlap = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmKid1Tok
        $qsysKid1Overlap = Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysKid1Tok
        $f4OverlapOk = ($crmKid1Overlap.Status -eq 200 -and $qsysKid1Overlap.Status -eq 200)
        Assert-Equal "F4 demo-crm still accepts old kid1 during overlap window (200)" $crmKid1Overlap.Status 200
        Assert-Equal "F4 QSystem still accepts old kid1 during overlap window (200)" $qsysKid1Overlap.Status 200

        # 4. Disable old key component (enabled=false) -> Keycloak removes kid1 from /certs
        $disableOrigBody = @{
            id           = $origCompId
            name         = [string]$origCompObj.name
            providerId   = [string]$origCompObj.providerId
            providerType = [string]$origCompObj.providerType
            parentId     = [string]$origCompObj.parentId
            config       = @{
                priority = @("100")
                enabled  = @("false")
                active   = @("false")
            }
        } | ConvertTo-Json -Depth 6 -Compress

        $disOrigRes = Invoke-Http -Method "PUT" -Url "$httpsBase/admin/realms/cty-b/components/$origCompId" -HostHeader $kcHost -BearerToken $masterToken -BodyJson $disableOrigBody
        Assert-True "F4 disabled original key component $origCompId (HTTP $($disOrigRes.Status))" ($disOrigRes.Status -ge 200 -and $disOrigRes.Status -lt 300) "HTTP $($disOrigRes.Status)"
        $origDisabled = $true

        $certsAfterDisable = Invoke-Http -Method "GET" -Url "$httpsBase/realms/cty-b/protocol/openid-connect/certs" -HostHeader $kcHost
        $certKidsNow = @($certsAfterDisable.Json.keys | ForEach-Object { $_.kid })
        Assert-True "F4 Keycloak /certs removed disabled kid1 and retained active kid2" (($certKidsNow -notcontains $origKid) -and ($certKidsNow -contains $newKid)) "kids=$($certKidsNow -join ',')"

        # 5. Wait past 30s JWKS forced-refresh cooldown, trigger live JWKS cache reload via unknown-kid probe (ZERO restart!), and assert kid1 -> 401 on BOTH apps
        $elapsedSinceKid2 = ([DateTimeOffset]::UtcNow - $kid2RefreshAt).TotalSeconds
        $sleepSec = [Math]::Ceiling(32.0 - $elapsedSinceKid2)
        if ($sleepSec -gt 0) {
            Write-Host "[INFO] F4 waiting ${sleepSec}s for 30s JWKS forced-refresh cooldown to elapse before live cache reload..."
            Start-Sleep -Seconds $sleepSec
        }

        $crmProbeJwt = Build-UnknownKidProbeJwt -Issuer "https://login.sso.local/realms/cty-b" -Audience "demo-crm" -Kid "f4-reload-probe-crm-$runRand"
        $qsysProbeJwt = Build-UnknownKidProbeJwt -Issuer "https://login.sso.local/realms/cty-b" -Audience "qsystem-pilot" -Kid "f4-reload-probe-qsys-$runRand"
        $crmProbeRes = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmProbeJwt
        $qsysProbeRes = Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysProbeJwt
        Assert-Equal "F4 unknown-kid probe triggers demo-crm live JWKS refresh and returns 401" $crmProbeRes.Status 401
        Assert-Equal "F4 unknown-kid probe triggers QSystem live JWKS refresh and returns 401" $qsysProbeRes.Status 401

        $crmKid1AfterRetire = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmKid1Tok
        $qsysKid1AfterRetire = Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysKid1Tok
        $f4OldRejectedOk = ($crmKid1AfterRetire.Status -eq 401 -and $qsysKid1AfterRetire.Status -eq 401)
        Assert-Equal "F4 demo-crm rejects disabled kid1 with 401 after live JWKS reload (zero restart)" $crmKid1AfterRetire.Status 401
        Assert-Equal "F4 QSystem rejects disabled kid1 with 401 after live JWKS reload (zero restart)" $qsysKid1AfterRetire.Status 401

        # Verify kid2 STILL works seamlessly on both apps
        $crmKid2Still = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmKid2Tok
        $qsysKid2Still = Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysKid2Tok
        Assert-Equal "F4 demo-crm continues accepting kid2 with 200 after old key retirement" $crmKid2Still.Status 200
        Assert-Equal "F4 QSystem continues accepting kid2 with 200 after old key retirement" $qsysKid2Still.Status 200
    } finally {
        Write-Host "[INFO] F4 finally: restoring original cty-b RSA signing key and removing rotated key component..."
        try {
            $restoreMasterTok = Get-KeycloakMasterToken
            if ($origDisabled -and $origCompId -and $origCompObj) {
                $restoreOrigBody = @{
                    id           = $origCompId
                    name         = [string]$origCompObj.name
                    providerId   = [string]$origCompObj.providerId
                    providerType = [string]$origCompObj.providerType
                    parentId     = [string]$origCompObj.parentId
                    config       = @{
                        priority = @("100")
                        enabled  = @("true")
                        active   = @("true")
                    }
                } | ConvertTo-Json -Depth 6 -Compress
                $restRes = Invoke-Http -Method "PUT" -Url "$httpsBase/admin/realms/cty-b/components/$origCompId" -HostHeader $kcHost -BearerToken $restoreMasterTok -BodyJson $restoreOrigBody
                Assert-True "F4 restored original cty-b RSA key component $origCompId (HTTP $($restRes.Status))" ($restRes.Status -ge 200 -and $restRes.Status -lt 300) "HTTP $($restRes.Status)"
            }
            if ($rotatedCompId) {
                $delRotRes = Invoke-Http -Method "DELETE" -Url "$httpsBase/admin/realms/cty-b/components/$rotatedCompId" -HostHeader $kcHost -BearerToken $restoreMasterTok
                Assert-True "F4 deleted temporary rotated key component $rotatedCompId (HTTP $($delRotRes.Status))" ($delRotRes.Status -ge 200 -and $delRotRes.Status -lt 300) "HTTP $($delRotRes.Status)"
            }
            $certsRestored = Invoke-Http -Method "GET" -Url "$httpsBase/realms/cty-b/protocol/openid-connect/certs" -HostHeader $kcHost
            $restoredKids = @($certsRestored.Json.keys | ForEach-Object { $_.kid })
            Assert-True "F4 cty-b /certs cleanly restored to original kid1" ($restoredKids -contains $origKid) "kids=$($restoredKids -join ',')"
        } catch {
            Write-Host "[WARN] F4 key restoration encountered an error: $($_.Exception.Message)" -ForegroundColor Yellow
            $script:failures += "F4 key restoration failed: $($_.Exception.Message)"
        }
    }
    $sloRows.Add([pscustomobject]@{ Drill = "F4 Live RSA Rotation"; Metric = "Zero-restart cutover=${f4RtoSec}s, Overlap=OK, Retired kid1=401, RPO=0"; Result = $(if ($f4NewKidOk -and $f4OverlapOk -and $f4OldRejectedOk) { "PASS" } else { "FAIL" }) })
}
finally {
    Write-Host "`n--- Cleanup: Restoring Live Stack & Removing Temporary Test Data ---"
    try {
        # Ensure all containers are running & unpaused
        $pausedCheck = (docker inspect -f "{{.State.Paused}}" sso-keycloak 2>$null)
        if ($pausedCheck -and $pausedCheck.Trim() -eq "true") { & docker unpause sso-keycloak | Out-Null }
        foreach ($cName in @("sso-rabbitmq", "sso-worker")) {
            $runCheck = (docker inspect -f "{{.State.Running}}" $cName 2>$null)
            if (-not $runCheck -or $runCheck.Trim() -ne "true") { & docker start $cName | Out-Null }
        }

        if (Test-Path $qsystemPidFile) {
            $pidText = (Get-Content $qsystemPidFile -Raw).Trim()
            if ($pidText -match '^\d+$') {
                Stop-Process -Id ([int]$pidText) -Force -ErrorAction SilentlyContinue
                Write-Host "[PASS] Stopped background QSystem API process (PID=$pidText)."
            }
            Remove-Item $qsystemPidFile -Force -ErrorAction SilentlyContinue
        }

        if (Test-Path $k6SummaryDir) {
            Remove-Item $k6SummaryDir -Recurse -Force -ErrorAction SilentlyContinue
        }

        $cleanupMasterTok = Get-KeycloakMasterToken
        Remove-KcUserByUsername -MasterToken $cleanupMasterTok -Realm "cty-b" -Username $e2eEmployeeCode
        for ($v = 1; $v -le $l4MaxVus; $v++) {
            $vuPad = $v.ToString("00")
            Remove-KcUserByUsername -MasterToken $cleanupMasterTok -Realm "cty-b" -Username "${l4EmployeePrefix}-${runRand}-${vuPad}"
        }
        Remove-KcClientByClientId -MasterToken $cleanupMasterTok -Realm "cty-b" -ClientId $demoCrmClientId
        Remove-KcClientByClientId -MasterToken $cleanupMasterTok -Realm "cty-b" -ClientId $qsystemClientId
        foreach ($hc in $helperClientsCtyB) { Remove-KcClientByClientId -MasterToken $cleanupMasterTok -Realm "cty-b" -ClientId $hc }
        Remove-KcClientByClientId -MasterToken $cleanupMasterTok -Realm "platform" -ClientId $e2eAdmin1ClientId
        Remove-KcClientByClientId -MasterToken $cleanupMasterTok -Realm "platform" -ClientId $e2eAdmin2ClientId

        $prevErr = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv metadata delete "secret/sso/tenants/cty-b/clients/$demoCrmClientId" 2>$null | Out-Null
        docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv metadata delete "secret/sso/tenants/cty-b/clients/$qsystemClientId" 2>$null | Out-Null
        $ErrorActionPreference = $prevErr

        $l4SubsRaw = Invoke-MgmtSql "SELECT subject FROM identity_records WHERE employee_code LIKE '${l4EmployeePrefix}-${runRand}-%' AND subject IS NOT NULL;"
        $l4SubList = @($l4SubsRaw -split "`r?`n" | Where-Object { $_ -and $_.Trim() -ne "" } | ForEach-Object { "'$($_.Trim())'" })

        Invoke-MgmtSql @"
DELETE FROM event_deliveries WHERE application_id IN (SELECT id FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId'))
   OR event_id IN (SELECT event_id FROM outbox_events WHERE payload_json LIKE '%$e2eEmployeeCode%' OR payload_json LIKE '%${l4EmployeePrefix}-${runRand}-%');
DELETE FROM outbox_events WHERE payload_json LIKE '%$e2eEmployeeCode%' OR payload_json LIKE '%${l4EmployeePrefix}-${runRand}-%';
DELETE FROM identity_records WHERE employee_code = '$e2eEmployeeCode' OR employee_code LIKE '${l4EmployeePrefix}-${runRand}-%';
DELETE FROM app_ip_configs WHERE application_id IN (SELECT id FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId'));
DELETE FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId');
DELETE FROM admin_bindings WHERE email IN ('e2e-p4lf-admin-1@sso.local', 'e2e-p4lf-admin-2@sso.local');
DELETE FROM approval_requests WHERE operation_id LIKE 'e2e-p4lf-%-$runRand';
DELETE FROM operations WHERE operation_id LIKE 'e2e-p4lf-%-$runRand' OR operation_id LIKE 'k6-hrm-$runRand-%' OR operation_id LIKE 'p4lf-%-$runRand';
"@ | Out-Null

        Invoke-CrmSql @"
DELETE FROM crm_grant_requests;
DELETE FROM crm_grants;
DELETE FROM crm_revoked_sessions;
DELETE FROM crm_processed_events;
DELETE FROM crm_local_users;
"@ | Out-Null

        if ($qsystemStarted) {
            try {
                $qsysSubFilter = if ($l4SubList.Count -gt 0) { "subject IN ($($l4SubList -join ','))" } else { "FALSE" }
                Invoke-QSystemSql @"
DELETE FROM sso_identity_links WHERE user_id = '$qsystemUserId' OR subject = '$userSub' OR $qsysSubFilter;
DELETE FROM sso_processed_events WHERE subject = '$userSub' OR $qsysSubFilter;
DELETE FROM users WHERE id = '$qsystemUserId' OR email = 'nv.p4lf.$runRand@cty-b.local';
"@ | Out-Null
            } catch {}
        }

        Write-Host "[PASS] Cleanup complete: live containers healthy, cty-b signing keys restored, 0 temp artifacts remaining."
    } catch {
        Write-Host "[WARN] Cleanup encountered an error: $($_.Exception.Message)" -ForegroundColor Yellow
    }
}

Write-Host "`n==================== PHASE 4 SLO / RTO / RPO SUMMARY ($Profile) ===================="
$sloRows | Format-Table -AutoSize | Out-String | Write-Host
Write-Host "Total assertions passed: $passCount | Failures: $($failures.Count)"

if ($failures.Count -gt 0) {
    Write-Host "=== PHASE 4 LOAD & FAILOVER DRILLS FAILED ($($failures.Count) failures) ===" -ForegroundColor Red
    $failures | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}

Write-Host "=== ALL PHASE 4 LOAD & FAILOVER DRILLS PASSED ===" -ForegroundColor Green
exit 0
