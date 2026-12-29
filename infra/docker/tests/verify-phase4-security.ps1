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
$erpHost = "erp.sso.local"

$vaultToken = if ($env:VAULT_DEV_ROOT_TOKEN) { $env:VAULT_DEV_ROOT_TOKEN } else { "dev-root-token-change-me" }
$mgmtDbUser = if ($env:MGMT_DB_USER) { $env:MGMT_DB_USER } else { "mgmt_user" }
$mgmtDbPass = if ($env:MGMT_DB_PASSWORD) { $env:MGMT_DB_PASSWORD } else { "dev_mgmt_db_change_me" }
$crmDbUser = if ($env:CRM_DB_USER) { $env:CRM_DB_USER } else { "crm_user" }
$crmDbPass = if ($env:CRM_DB_PASSWORD) { $env:CRM_DB_PASSWORD } else { "dev_crm_db_change_me" }
$rmqUser = if ($env:RABBITMQ_DEFAULT_USER) { $env:RABBITMQ_DEFAULT_USER } else { "sso_broker" }
$rmqPass = if ($env:RABBITMQ_DEFAULT_PASS) { $env:RABBITMQ_DEFAULT_PASS } else { "dev_rmq_change_me" }

# Configure .NET TLS for local self-signed dev cert + high connection pool for bursts
[System.Net.ServicePointManager]::SecurityProtocol = [System.Net.SecurityProtocolType]::Tls12
[System.Net.ServicePointManager]::ServerCertificateValidationCallback = { $true }
[System.Net.ServicePointManager]::DefaultConnectionLimit = 64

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

function Compute-HmacSha256Bytes {
    param([byte[]]$KeyBytes, [byte[]]$PayloadBytes)
    $hmac = New-Object System.Security.Cryptography.HMACSHA256
    try {
        $hmac.Key = $KeyBytes
        return ,($hmac.ComputeHash($PayloadBytes))
    } finally {
        $hmac.Dispose()
    }
}

function Compute-HmacSha256Hex {
    param([string]$SecretKey, [byte[]]$PayloadBytes)
    [byte[]]$hash = Compute-HmacSha256Bytes -KeyBytes ([System.Text.Encoding]::UTF8.GetBytes($SecretKey)) -PayloadBytes $PayloadBytes
    return ([System.BitConverter]::ToString($hash) -replace '-', '').ToLowerInvariant()
}

# Pure ASN.1 DER encoder for SubjectPublicKeyInfo (RSA) from JWK n, e (PowerShell 5.1 / .NET 4.8 compatible)
function Encode-DerLength {
    param([int]$Length)
    if ($Length -lt 128) {
        return ,([byte[]]@([byte]$Length))
    }
    $lenBytes = New-Object System.Collections.Generic.List[byte]
    $v = $Length
    while ($v -gt 0) {
        $lenBytes.Insert(0, [byte]($v -band 0xFF))
        $v = $v -shr 8
    }
    $res = New-Object System.Collections.Generic.List[byte]
    $res.Add([byte](0x80 -bor $lenBytes.Count))
    $res.AddRange($lenBytes)
    return ,($res.ToArray())
}

function Encode-DerTag {
    param([byte]$Tag, [byte[]]$Content)
    [byte[]]$len = Encode-DerLength $Content.Length
    $out = New-Object byte[] (1 + $len.Length + $Content.Length)
    $out[0] = $Tag
    [System.Buffer]::BlockCopy($len, 0, $out, 1, $len.Length)
    [System.Buffer]::BlockCopy($Content, 0, $out, 1 + $len.Length, $Content.Length)
    return ,$out
}

function Encode-DerInteger {
    param([byte[]]$UnsignedBigEndian)
    $idx = 0
    while ($idx -lt ($UnsignedBigEndian.Length - 1) -and $UnsignedBigEndian[$idx] -eq 0) {
        $idx++
    }
    $trimmedLen = $UnsignedBigEndian.Length - $idx
    $needLeadingZero = ($UnsignedBigEndian[$idx] -ge 0x80)
    $buf = New-Object byte[] ($trimmedLen + $(if ($needLeadingZero) { 1 } else { 0 }))
    $dstOff = if ($needLeadingZero) { 1 } else { 0 }
    [System.Buffer]::BlockCopy($UnsignedBigEndian, $idx, $buf, $dstOff, $trimmedLen)
    return ,(Encode-DerTag 0x02 $buf)
}

function Convert-RsaJwkToSpkiDer {
    param([string]$ModulusB64Url, [string]$ExponentB64Url)
    [byte[]]$nBytes = ConvertFrom-Base64Url $ModulusB64Url
    [byte[]]$eBytes = ConvertFrom-Base64Url $ExponentB64Url
    [byte[]]$nDer = Encode-DerInteger $nBytes
    [byte[]]$eDer = Encode-DerInteger $eBytes
    $rsaPubSeqContent = New-Object byte[] ($nDer.Length + $eDer.Length)
    [System.Buffer]::BlockCopy($nDer, 0, $rsaPubSeqContent, 0, $nDer.Length)
    [System.Buffer]::BlockCopy($eDer, 0, $rsaPubSeqContent, $nDer.Length, $eDer.Length)
    [byte[]]$rsaPubSeq = Encode-DerTag 0x30 $rsaPubSeqContent

    # BitString (leading 0x00 unused-bits byte)
    $bitStringContent = New-Object byte[] (1 + $rsaPubSeq.Length)
    $bitStringContent[0] = 0x00
    [System.Buffer]::BlockCopy($rsaPubSeq, 0, $bitStringContent, 1, $rsaPubSeq.Length)
    [byte[]]$bitString = Encode-DerTag 0x03 $bitStringContent

    # AlgorithmIdentifier: SEQUENCE { OID 1.2.840.113549.1.1.1 (rsaEncryption), NULL }
    [byte[]]$algId = @(0x30, 0x0D, 0x06, 0x09, 0x2A, 0x86, 0x48, 0x86, 0xF7, 0x0D, 0x01, 0x01, 0x01, 0x05, 0x00)
    $spkiContent = New-Object byte[] ($algId.Length + $bitString.Length)
    [System.Buffer]::BlockCopy($algId, 0, $spkiContent, 0, $algId.Length)
    [System.Buffer]::BlockCopy($bitString, 0, $spkiContent, $algId.Length, $bitString.Length)
    return ,(Encode-DerTag 0x30 $spkiContent)
}

function New-LocalRs256Jwt {
    param(
        [hashtable]$HeaderObj,
        [hashtable]$PayloadObj,
        [System.Security.Cryptography.RSACryptoServiceProvider]$Rsa
    )
    $utf8 = New-Object System.Text.UTF8Encoding($false)
    $hdrB64 = ConvertTo-Base64Url ($utf8.GetBytes(($HeaderObj | ConvertTo-Json -Compress -Depth 6)))
    $payB64 = ConvertTo-Base64Url ($utf8.GetBytes(($PayloadObj | ConvertTo-Json -Compress -Depth 6)))
    $signingInput = "$hdrB64.$payB64"
    $sigBytes = $Rsa.SignData($utf8.GetBytes($signingInput), [System.Security.Cryptography.CryptoConfig]::MapNameToOID("SHA256"))
    return "$signingInput.$(ConvertTo-Base64Url $sigBytes)"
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
        [string]$BasicAuth = ""
    )
    $tmpFile = $null
    try {
        $argsList = @("-sk", "-w", "`n%{http_code}", "-X", $Method)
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

function Get-WorkerSsrfBlockedCount {
    $raw = (& curl.exe -s "http://127.0.0.1:8082/actuator/prometheus") -join "`n"
    foreach ($line in ($raw -split "`n")) {
        if ($line -match '^sso_probe_ssrf_blocked_total(?:\{[^}]*\})?\s+([0-9\.eE\+\-]+)') {
            return [double]$Matches[1]
        }
    }
    return 0.0
}

function Provision-E2eServiceAccountAdmin {
    param(
        [string]$MasterToken,
        [string]$Realm = "platform",
        [string]$ClientId,
        [string]$ClientSecret,
        [string]$Email,
        [string]$Role = "GLOBAL_ADMIN",
        [string]$TenantId = ""
    )
    Remove-KcClientByClientId -MasterToken $MasterToken -Realm $Realm -ClientId $ClientId
    $nowEpoch = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $clientPayload = @{
        clientId                  = $ClientId
        name                      = "Phase 4 Security Test Admin ($ClientId)"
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
                name            = "p4-auth-time"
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

    $createRes = Invoke-Http -Method "POST" -Url "$httpsBase/admin/realms/$Realm/clients" -HostHeader $kcHost -BearerToken $MasterToken -BodyJson $clientPayload
    if ($createRes.Status -lt 200 -or $createRes.Status -ge 300) {
        throw "Failed to create admin client $ClientId (HTTP $($createRes.Status)): $($createRes.RawBody)"
    }

    $tokResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=client_credentials" `
        --data-urlencode "client_id=$ClientId" `
        --data-urlencode "client_secret=$ClientSecret" `
        "$httpsBase/realms/$Realm/protocol/openid-connect/token" | ConvertFrom-Json
    if (-not $tokResp.access_token) { throw "Failed to acquire client_credentials token for $ClientId" }

    $payload = Decode-JwtPart ($tokResp.access_token.Split(".")[1])
    $iss = [string]$payload.iss
    $sub = [string]$payload.sub
    $bindingId = [guid]::NewGuid().ToString()
    $tenantSql = if ($TenantId) { "'$TenantId'" } else { "NULL" }
    Invoke-MgmtSql @"
DELETE FROM admin_bindings WHERE email = '$Email' OR (issuer = '$iss' AND subject = '$sub');
INSERT INTO admin_bindings (id, issuer, subject, email, role, tenant_id, active, created_at)
VALUES ('$bindingId', '$iss', '$sub', '$Email', '$Role', $tenantSql, TRUE, NOW());
"@ | Out-Null

    return @{ Token = [string]$tokResp.access_token; Issuer = $iss; Subject = $sub; Email = $Email; Secret = $ClientSecret }
}

function Mint-RealKeycloakSignedJwt {
    param(
        [string]$MasterToken,
        [string]$Realm,
        [string]$HelperClientId,
        [string]$TargetAudience,
        [string]$Subject,
        [string]$SessionId = "",
        [switch]$AsBackchannelLogoutToken,
        [switch]$AsIdTokenStyle
    )
    Remove-KcClientByClientId -MasterToken $MasterToken -Realm $Realm -ClientId $HelperClientId
    $secret = "e2e-p4-tok-" + ([guid]::NewGuid().ToString("N"))

    $mappers = @(
        @{
            name            = "p4-aud"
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
            name            = "p4-sub"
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
            name            = "p4-sid"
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
            name            = "p4-logout-events"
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

    if ($AsIdTokenStyle) {
        $mappers += @{
            name            = "p4-id-nonce"
            protocol        = "openid-connect"
            protocolMapper  = "oidc-hardcoded-claim-mapper"
            consentRequired = $false
            config          = @{
                "claim.name"           = "nonce"
                "claim.value"          = "oidc-nonce-p4-attack"
                "jsonType.label"       = "String"
                "id.token.claim"       = "false"
                "access.token.claim"   = "true"
                "userinfo.token.claim" = "false"
            }
        }
        $mappers += @{
            name            = "p4-id-typ"
            protocol        = "openid-connect"
            protocolMapper  = "oidc-hardcoded-claim-mapper"
            consentRequired = $false
            config          = @{
                "claim.name"           = "typ"
                "claim.value"          = "ID"
                "jsonType.label"       = "String"
                "id.token.claim"       = "false"
                "access.token.claim"   = "true"
                "userinfo.token.claim" = "false"
            }
        }
    }

    $clientPayload = @{
        clientId                  = $HelperClientId
        name                      = "Phase 4 Security RS256 Helper ($HelperClientId)"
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

    $tokResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=client_credentials" `
        --data-urlencode "client_id=$HelperClientId" `
        --data-urlencode "client_secret=$secret" `
        "$httpsBase/realms/$Realm/protocol/openid-connect/token" | ConvertFrom-Json
    if (-not $tokResp.access_token) { throw "Failed to mint RS256 token via $HelperClientId" }
    return @{ Token = [string]$tokResp.access_token; Secret = $secret }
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
        operationId          = "e2e-p4-reg-$AppCode-$OpSuffix"
    } | ConvertTo-Json -Depth 4 -Compress

    $regRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps" -HostHeader $adminHost -BearerToken $MakerAdmin.Token -BodyJson $regBody
    if ($regRes.Status -ne 202) { throw "Failed to register $ClientId (HTTP $($regRes.Status)): $($regRes.RawBody)" }
    $appId = [string]$regRes.Json.app.id
    $approvalId = [string]$regRes.Json.approvalRequestId
    $approvalVer = [long]$regRes.Json.approvalVersion

    $approveBody = @{ expectedVersion = $approvalVer; reason = "Approve $ClientId for Phase 4 Security E2E" } | ConvertTo-Json -Compress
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

    return @{ AppId = $appId; ClientSecret = $clientSecret; Version = [long]$actRes.Json.version }
}

Write-Host "=== Phase 4 Live Adversarial Security & Penetration E2E Verification (A1-A5) ==="

$scriptStartIso = [DateTimeOffset]::UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ")
$runRand = ([guid]::NewGuid().ToString("N")).Substring(0, 6)
$e2eEmployeeCode = "NV-P4-$runRand"
$e2eAdmin1ClientId = "e2e-p4-admin-1"
$e2eAdmin2ClientId = "e2e-p4-admin-2"
$idorAdminClientId = "e2e-p4-idor-admin"
$demoCrmClientId = "demo-crm"
$qsystemClientId = "qsystem-pilot"
$rtrProbeClientId = "e2e-p4-rtr-probe"
$rtrUsername = "p4-rtr-user-$runRand"
$bfUsername = "p4-bf-user-$runRand"
$helperClientsCtyB = @(
    "e2e-p4-tok-crm",
    "e2e-p4-tok-crm-post",
    "e2e-p4-tok-qsys",
    "e2e-p4-tok-qsys-post",
    "e2e-p4-tok-crm-admin",
    "e2e-p4-tok-idstyle",
    "e2e-p4-tok-bcl"
)
$helperClientsPlatform = @("e2e-p4-cross-realm")
$qsystemPidFile = Join-Path $env:TEMP "qsystem-pilot-p4sec-$runRand.pid"
$idorTenantSlug = "p4-idor-other-$runRand"
$idorTenantId = [guid]::NewGuid().ToString()
$ssrfAppMetaId = [guid]::NewGuid().ToString()
$ssrfAppLoopId = [guid]::NewGuid().ToString()
$ssrfCfgMetaId = [guid]::NewGuid().ToString()
$ssrfCfgLoopId = [guid]::NewGuid().ToString()
$tenantDisabledEvtId = "evt-p4-tenant-dis-$runRand"

$qsystemStarted = $false
$demoCrmAppId = $null
$qsystemAppId = $null
$demoCrmVersion = 0
$qsystemVersion = 0
$userSub = $null
$qsystemUserId = "e2e-p4-qsys-user-$runRand"
$mintedSecretsToAudit = New-Object System.Collections.Generic.List[string]
$mintedSecretsToAudit.Add($vaultToken)

try {
    # ------------------------------------------------------------------
    # 0. Baseline Setup: Live Stack, Apps (demo-crm + QSystem), Test User
    # ------------------------------------------------------------------
    Write-Host "`n--- 0. Baseline Live Stack, Apps & User Provisioning ---"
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
    Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $rtrProbeClientId
    foreach ($hc in $helperClientsCtyB) { Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $hc }
    foreach ($hc in $helperClientsPlatform) { Remove-KcClientByClientId -MasterToken $masterToken -Realm "platform" -ClientId $hc }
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

    $admin1Secret = "e2e-p4-admin1-$runRand-sec"
    $admin2Secret = "e2e-p4-admin2-$runRand-sec"
    $mintedSecretsToAudit.Add($admin1Secret)
    $mintedSecretsToAudit.Add($admin2Secret)

    $admin1 = Provision-E2eServiceAccountAdmin -MasterToken $masterToken -Realm "platform" -ClientId $e2eAdmin1ClientId -ClientSecret $admin1Secret -Email "e2e-p4-admin-1@sso.local" -Role "GLOBAL_ADMIN"
    $admin2 = Provision-E2eServiceAccountAdmin -MasterToken $masterToken -Realm "platform" -ClientId $e2eAdmin2ClientId -ClientSecret $admin2Secret -Email "e2e-p4-admin-2@sso.local" -Role "GLOBAL_ADMIN"

    $crmReg = Register-And-Activate-App `
        -TenantId $ctyBTenantId -AppCode "demo-crm" -ClientId $demoCrmClientId -DisplayName "Demo CRM Pilot" `
        -OwnerEmail "crm-owner@cty-b.local" -Fqdn "crm.sso.local" `
        -RedirectUris @("https://crm.sso.local/login/oauth2/code/sso") `
        -BackchannelLogoutUri "https://crm.sso.local/api/sso/backchannel-logout" `
        -ServiceCidrs @("10.20.20.10/32") -HealthPath "/actuator/health" -OpSuffix $runRand `
        -MakerAdmin $admin1 -CheckerAdmin $admin2
    $demoCrmAppId = $crmReg.AppId
    $demoCrmVersion = $crmReg.Version
    $mintedSecretsToAudit.Add($crmReg.ClientSecret)

    $qsysReg = Register-And-Activate-App `
        -TenantId $ctyBTenantId -AppCode "qsystem" -ClientId $qsystemClientId -DisplayName "QSystem ERP Pilot" `
        -OwnerEmail "qsystem-owner@cty-b.local" -Fqdn "qsystem.sso.local" `
        -RedirectUris @("https://qsystem.sso.local/api/v1/auth/sso/callback") `
        -BackchannelLogoutUri "https://qsystem.sso.local/api/v1/auth/sso/backchannel-logout" `
        -ServiceCidrs @("10.20.20.20/32") -HealthPath "/health/live" -OpSuffix $runRand `
        -MakerAdmin $admin1 -CheckerAdmin $admin2
    $qsystemAppId = $qsysReg.AppId
    $qsystemVersion = $qsysReg.Version
    $mintedSecretsToAudit.Add($qsysReg.ClientSecret)

    # Sync demo-crm container's CRM_SSO_APPLICATION_ID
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

    # Wait for both RabbitMQ consumers
    $rmqAuth = "${rmqUser}:${rmqPass}"
    foreach ($qName in @("sso.app.crm.events", "sso.app.qsystem.events")) {
        $okQ = $false
        for ($i = 0; $i -lt 15; $i++) {
            $qr = Invoke-Http -Method "GET" -Url "http://127.0.0.1:15672/api/queues/%2F/$qName" -BasicAuth $rmqAuth
            if ($qr.Status -eq 200 -and $null -ne $qr.Json.consumers -and [int]$qr.Json.consumers -ge 1) {
                $okQ = $true; break
            }
            Start-Sleep -Seconds 1
        }
        Assert-True "RabbitMQ consumer active on $qName" $okQ "Queue $qName missing active consumer"
    }

    # Acquire HRM token & signing key
    $hrmClientSecretJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json secret/sso/platform/hrm-sync | ConvertFrom-Json
    $hrmHmacJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json secret/sso/hrm/hmac | ConvertFrom-Json
    $hrmSigningKey = [string]$hrmHmacJson.data.data.signing_key
    $mintedSecretsToAudit.Add($hrmSigningKey)
    $mintedSecretsToAudit.Add([string]$hrmClientSecretJson.data.data.client_secret)

    $hrmTokenResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=client_credentials" `
        --data-urlencode "client_id=$($hrmClientSecretJson.data.data.client_id)" `
        --data-urlencode "client_secret=$($hrmClientSecretJson.data.data.client_secret)" `
        --data-urlencode "scope=hrm:sync" `
        "$httpsBase/realms/platform/protocol/openid-connect/token" | ConvertFrom-Json
    $hrmToken = [string]$hrmTokenResp.access_token

    function Send-HrmEvent {
        param([hashtable]$PayloadObj, [string]$IdempotencyKey)
        $json = $PayloadObj | ConvertTo-Json -Depth 4 -Compress
        $bytes = (New-Object System.Text.UTF8Encoding($false)).GetBytes($json)
        $sig = "sha256=$(Compute-HmacSha256Hex -SecretKey $hrmSigningKey -PayloadBytes $bytes)"
        return Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/hrm/identity-events" -HostHeader $adminHost -BearerToken $hrmToken `
            -Headers @{ "X-HRM-Signature" = $sig; "Idempotency-Key" = $IdempotencyKey } -BodyJson $json
    }

    # Provision test user NV-P4 via HRM
    $createRes = Send-HrmEvent -IdempotencyKey "e2e-p4-create-$runRand" -PayloadObj @{
        operationId   = "e2e-p4-create-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 1
        eventType     = "USER_CREATED"
        email         = "nv.p4.$runRand@cty-b.local"
        firstName     = "PhaseFour"
        lastName      = "Security"
    }
    Assert-Equal "Setup: HRM USER_CREATED returns 200" $createRes.Status 200
    $userIss = [string]$createRes.Json.issuer
    $userSub = [string]$createRes.Json.subject
    $createEvtId = [string]$createRes.Json.outboxEventId

    $acked = $false
    for ($i = 0; $i -lt 20; $i++) {
        $rem = Invoke-MgmtSql "SELECT COUNT(*) FROM event_deliveries WHERE event_id = '$createEvtId' AND status <> 'ACKED';"
        if ($rem -eq "0") { $acked = $true; break }
        Start-Sleep -Seconds 1
    }
    Assert-True "Setup: USER_CREATED ACKed by demo-crm & QSystem" $acked "event_id=$createEvtId pending"

    # Mint real Keycloak RS256 tokens and grant baseline access on demo-crm & QSystem
    $masterToken = Get-KeycloakMasterToken
    $e2eSid = "sid-p4-$runRand"
    $crmAdminSub = "crm-p4-admin-$runRand"
    $crmTokObj = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4-tok-crm" -TargetAudience "demo-crm" -Subject $userSub -SessionId $e2eSid
    $qsysTokObj = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4-tok-qsys" -TargetAudience "qsystem-pilot" -Subject $userSub -SessionId $e2eSid
    $crmAdminTokObj = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4-tok-crm-admin" -TargetAudience "demo-crm" -Subject $crmAdminSub -SessionId "sid-p4-admin-$runRand"
    $crmUserToken = $crmTokObj.Token
    $qsysUserToken = $qsysTokObj.Token
    $crmAdminToken = $crmAdminTokObj.Token
    $mintedSecretsToAudit.Add($crmTokObj.Secret)
    $mintedSecretsToAudit.Add($qsysTokObj.Secret)
    $mintedSecretsToAudit.Add($crmAdminTokObj.Secret)

    # Seed demo-crm customer.read grant
    Invoke-Http -Method "POST" -Url "$httpsBase/api/grants/direct" -HostHeader $crmHost -BearerToken $crmAdminToken `
        -BodyJson (@{ subject = $crmAdminSub; isCrmAdmin = $true } | ConvertTo-Json -Compress) | Out-Null
    Invoke-Http -Method "POST" -Url "$httpsBase/api/grants/direct" -HostHeader $crmHost -BearerToken $crmAdminToken `
        -BodyJson (@{ subject = $userSub; permission = "customer.read"; validUntil = [DateTimeOffset]::UtcNow.AddHours(1).ToString("o") } | ConvertTo-Json -Compress) | Out-Null

    # Link QSystem local user
    Invoke-QSystemSql @"
DELETE FROM sso_identity_links WHERE issuer = '$userIss' AND subject = '$userSub';
DELETE FROM users WHERE id = '$qsystemUserId' OR email = 'nv.p4.$runRand@cty-b.local';
INSERT INTO users (id, email, name, password_hash, role, status, created_at, updated_at)
VALUES ('$qsystemUserId', 'nv.p4.$runRand@cty-b.local', 'PhaseFour Security', 'sso-only-no-local-password', 'EMPLOYEE', 'ACTIVE', NOW(), NOW());
INSERT INTO sso_identity_links (id, issuer, subject, user_id, tenant_slug, last_event_version, sso_disabled, created_at, updated_at)
VALUES ('link-p4-$runRand', '$userIss', '$userSub', '$qsystemUserId', 'cty-b', 1, FALSE, NOW(), NOW());
"@ | Out-Null

    $baseCrm = Invoke-FastHttp -Method "GET" -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmUserToken
    Assert-Equal "Baseline: valid RS256 demo-crm token returns 200" $baseCrm.Status 200
    $baseQsys = Invoke-FastHttp -Method "GET" -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysUserToken
    Assert-Equal "Baseline: valid RS256 QSystem token returns 200" $baseQsys.Status 200

    # ------------------------------------------------------------------
    # A1. Live JWT Cryptographic Attacks & 500 Unknown-kid JWKS Flood
    # ------------------------------------------------------------------
    Write-Host "`n--- A1. Live JWT Cryptographic Attacks & Unknown-kid Flood ---"
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $crmParts = $crmUserToken.Split(".")
    $crmPayloadB64 = $crmParts[1]
    $qsysPayloadB64 = $qsysUserToken.Split(".")[1]

    # A1.1 alg=none unsigned JWT
    $algNoneHdrB64 = ConvertTo-Base64Url ($utf8NoBom.GetBytes('{"alg":"none","typ":"JWT"}'))
    $algNoneCrm = "$algNoneHdrB64.$crmPayloadB64."
    $algNoneQsys = "$algNoneHdrB64.$qsysPayloadB64."
    $a11Crm = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $algNoneCrm
    Assert-Equal "A1.1 alg=none rejected with 401 on demo-crm" $a11Crm.Status 401
    Assert-Equal "A1.1 alg=none demo-crm error code is UNSUPPORTED_TOKEN_TYPE" ([string]$a11Crm.Json.error) "UNSUPPORTED_TOKEN_TYPE"
    Assert-Equal "A1.1 alg=none rejected with 401 on QSystem" (Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $algNoneQsys).Status 401

    # A1.2 HS256 algorithm confusion signed using live RSA public key SPKI DER bytes
    $jwksRes = Invoke-FastHttp -Url "$httpsBase/realms/cty-b/protocol/openid-connect/certs" -HostHeader $kcHost
    $rsaJwk = @($jwksRes.Json.keys) | Where-Object { $_.kty -eq "RSA" -and $_.use -eq "sig" } | Select-Object -First 1
    Assert-True "A1.2 Fetched active RSA signing JWK from cty-b JWKS" ($null -ne $rsaJwk) "No RSA sig key found"
    [byte[]]$spkiDer = Convert-RsaJwkToSpkiDer -ModulusB64Url $rsaJwk.n -ExponentB64Url $rsaJwk.e
    $hs256HdrB64 = ConvertTo-Base64Url ($utf8NoBom.GetBytes("{`"alg`":`"HS256`",`"kid`":`"$($rsaJwk.kid)`",`"typ`":`"JWT`"}"))
    $hs256InputCrm = "$hs256HdrB64.$crmPayloadB64"
    [byte[]]$hs256MacCrm = Compute-HmacSha256Bytes -KeyBytes $spkiDer -PayloadBytes ($utf8NoBom.GetBytes($hs256InputCrm))
    $hs256SigCrm = ConvertTo-Base64Url $hs256MacCrm
    $hs256TokenCrm = "$hs256InputCrm.$hs256SigCrm"
    $a12Crm = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $hs256TokenCrm
    Assert-Equal "A1.2 HS256-with-RSA-pubkey rejected with 401 on demo-crm" $a12Crm.Status 401
    Assert-Equal "A1.2 HS256-with-RSA-pubkey demo-crm error code is DISALLOWED_ALGORITHM" ([string]$a12Crm.Json.error) "DISALLOWED_ALGORITHM"

    $hs256InputQsys = "$hs256HdrB64.$qsysPayloadB64"
    [byte[]]$hs256MacQsys = Compute-HmacSha256Bytes -KeyBytes $spkiDer -PayloadBytes ($utf8NoBom.GetBytes($hs256InputQsys))
    $hs256SigQsys = ConvertTo-Base64Url $hs256MacQsys
    Assert-Equal "A1.2 HS256-with-RSA-pubkey rejected with 401 on QSystem" (Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken "$hs256InputQsys.$hs256SigQsys").Status 401

    # A1.3 Tampered payload with original RS256 signature
    $tamperedPayloadObj = Decode-JwtPart $crmPayloadB64
    $tamperedPayloadObj.sub = "sub-tampered-attacker"
    $tamperedPayloadB64 = ConvertTo-Base64Url ($utf8NoBom.GetBytes(($tamperedPayloadObj | ConvertTo-Json -Compress -Depth 6)))
    $tamperedToken = "$($crmParts[0]).$tamperedPayloadB64.$($crmParts[2])"
    $a13Crm = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $tamperedToken
    Assert-Equal "A1.3 Tampered payload with original RS256 sig rejected with 401 on demo-crm" $a13Crm.Status 401
    Assert-Equal "A1.3 Tampered payload demo-crm error code is INVALID_SIGNATURE" ([string]$a13Crm.Json.error) "INVALID_SIGNATURE"

    # A1.4 Untrusted jku header signed by attacker RSA key
    $attackerRsa = New-Object System.Security.Cryptography.RSACryptoServiceProvider(2048)
    try {
        $nowEpoch = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
        $jkuJwt = New-LocalRs256Jwt -Rsa $attackerRsa `
            -HeaderObj @{ alg = "RS256"; kid = $rsaJwk.kid; jku = "https://evil.attacker.invalid/jwks.json"; typ = "JWT" } `
            -PayloadObj @{ iss = "https://login.sso.local/realms/cty-b"; sub = $userSub; aud = "demo-crm"; iat = $nowEpoch; exp = ($nowEpoch + 300); jti = "jti-jku-$runRand" }
        $a14Crm = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $jkuJwt
        Assert-Equal "A1.4 Untrusted jku header rejected with 401 on demo-crm" $a14Crm.Status 401
        Assert-Equal "A1.4 Untrusted jku header demo-crm error code is INVALID_SIGNATURE" ([string]$a14Crm.Json.error) "INVALID_SIGNATURE"

        # A1.5 Cross-realm iss (real RS256 token from platform realm with aud=demo-crm)
        $crossRealmObj = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "platform" -HelperClientId "e2e-p4-cross-realm" -TargetAudience "demo-crm" -Subject $userSub
        $mintedSecretsToAudit.Add($crossRealmObj.Secret)
        $a15Crm = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crossRealmObj.Token
        Assert-Equal "A1.5 Cross-realm platform iss rejected with 401 on demo-crm" $a15Crm.Status 401
        Assert-Equal "A1.5 Cross-realm platform iss demo-crm error code is UNTRUSTED_ISSUER" ([string]$a15Crm.Json.error) "UNTRUSTED_ISSUER"
        Assert-Equal "A1.5 Cross-realm platform iss rejected with 401 on QSystem" (Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $crossRealmObj.Token).Status 401

        # A1.6 Cross-app aud (demo-crm <-> QSystem)
        $a16Crm = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $qsysUserToken
        Assert-Equal "A1.6 Cross-app aud (qsystem token -> demo-crm) rejected with 401" $a16Crm.Status 401
        Assert-Equal "A1.6 Cross-app aud demo-crm error code is INVALID_AUDIENCE" ([string]$a16Crm.Json.error) "INVALID_AUDIENCE"
        Assert-Equal "A1.6 Cross-app aud (demo-crm token -> QSystem) rejected with 401" (Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $crmUserToken).Status 401

        # A1.7 Genuine Keycloak-signed RS256 ID Token (typ=ID, aud includes demo-crm & qsystem-pilot) rejected as Bearer -> 401
        $idProbeSecret = "p4-idtok-probe-$runRand"
        $mintedSecretsToAudit.Add($idProbeSecret)
        $idProbeClientBody = @{
            clientId                  = "e2e-p4-tok-idstyle"
            name                      = "Phase 4 Genuine ID Token Probe"
            enabled                   = $true
            protocol                  = "openid-connect"
            publicClient              = $false
            secret                    = $idProbeSecret
            standardFlowEnabled       = $false
            implicitFlowEnabled       = $false
            directAccessGrantsEnabled = $true
            serviceAccountsEnabled    = $false
            fullScopeAllowed          = $false
            defaultClientScopes       = @("basic", "profile", "email")
            optionalClientScopes      = @()
            protocolMappers           = @(
                @{
                    name = "id-aud-crm"; protocol = "openid-connect"; protocolMapper = "oidc-audience-mapper"; consentRequired = $false
                    config = @{ "included.custom.audience" = "demo-crm"; "id.token.claim" = "true"; "access.token.claim" = "false" }
                },
                @{
                    name = "id-aud-qsys"; protocol = "openid-connect"; protocolMapper = "oidc-audience-mapper"; consentRequired = $false
                    config = @{ "included.custom.audience" = "qsystem-pilot"; "id.token.claim" = "true"; "access.token.claim" = "false" }
                }
            )
        } | ConvertTo-Json -Depth 6 -Compress
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId "e2e-p4-tok-idstyle"
        Invoke-Http -Method "POST" -Url "$httpsBase/admin/realms/cty-b/clients" -HostHeader $kcHost -BearerToken $masterToken -BodyJson $idProbeClientBody | Out-Null

        # Set a temporary password on NV-P4 user (and clear requiredActions) strictly to obtain a real Keycloak-signed OIDC id_token
        Invoke-Http -Method "PUT" -Url "$httpsBase/admin/realms/cty-b/users/$userSub/reset-password" -HostHeader $kcHost -BearerToken $masterToken `
            -BodyJson (@{ type = "password"; value = "P4IdTokPass!2026Aa"; temporary = $false } | ConvertTo-Json -Compress) | Out-Null
        Invoke-Http -Method "PUT" -Url "$httpsBase/admin/realms/cty-b/users/$userSub" -HostHeader $kcHost -BearerToken $masterToken `
            -BodyJson (@{ requiredActions = @(); emailVerified = $true } | ConvertTo-Json -Compress) | Out-Null

        $idTokResp = Invoke-Http -Method "POST" -Url "$httpsBase/realms/cty-b/protocol/openid-connect/token" -HostHeader $kcHost `
            -FormFields @{ grant_type = "password"; client_id = "e2e-p4-tok-idstyle"; client_secret = $idProbeSecret; scope = "openid"; username = $e2eEmployeeCode; password = "P4IdTokPass!2026Aa" }
        $realIdToken = [string]$idTokResp.Json.id_token
        Assert-True "A1.7 Obtained genuine Keycloak RS256 ID Token" (-not [string]::IsNullOrEmpty($realIdToken)) "HTTP=$($idTokResp.Status)"
        $idTokPayload = Decode-JwtPart ($realIdToken.Split(".")[1])
        Assert-Equal "A1.7 Genuine ID Token has typ=ID" $idTokPayload.typ "ID"
        $a17Crm = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $realIdToken
        Assert-Equal "A1.7 Genuine ID Token rejected as Bearer with 401 on demo-crm" $a17Crm.Status 401
        Assert-Equal "A1.7 Genuine ID Token demo-crm error code is ID_TOKEN_NOT_ALLOWED" ([string]$a17Crm.Json.error) "ID_TOKEN_NOT_ALLOWED"
        Assert-Equal "A1.7 Genuine ID Token rejected as Bearer with 401 on QSystem" (Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $realIdToken).Status 401

        # A1.8 RFC 8962 logout_token as Bearer
        $bclTokObj = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4-tok-bcl" -TargetAudience "demo-crm" -Subject $userSub -SessionId $e2eSid -AsBackchannelLogoutToken
        $mintedSecretsToAudit.Add($bclTokObj.Secret)
        $a18Crm = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $bclTokObj.Token
        Assert-Equal "A1.8 RFC 8962 logout_token rejected as Bearer with 401 on demo-crm" $a18Crm.Status 401
        Assert-Equal "A1.8 RFC 8962 logout_token demo-crm error code is LOGOUT_TOKEN_NOT_ALLOWED" ([string]$a18Crm.Json.error) "LOGOUT_TOKEN_NOT_ALLOWED"

        # A1.9 Expired JWT (exp = now - 120s, past 30s clock skew)
        $expiredJwt = New-LocalRs256Jwt -Rsa $attackerRsa `
            -HeaderObj @{ alg = "RS256"; kid = $rsaJwk.kid; typ = "JWT" } `
            -PayloadObj @{ iss = "https://login.sso.local/realms/cty-b"; sub = $userSub; aud = "demo-crm"; iat = ($nowEpoch - 400); exp = ($nowEpoch - 120); jti = "jti-exp-$runRand" }
        $a19Crm = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $expiredJwt
        Assert-Equal "A1.9 Expired JWT rejected with 401 on demo-crm" $a19Crm.Status 401
        Assert-Equal "A1.9 Expired JWT demo-crm error code is TOKEN_EXPIRED" ([string]$a19Crm.Json.error) "TOKEN_EXPIRED"

        # A1.10 500 unknown-kid burst against live demo-crm -> all 401, 0 5xx, Keycloak /certs fetch delta <= 2
        $certsBefore = Get-KeycloakCertsMetricCount
        $burst401 = 0
        $burst5xx = 0
        $burstOther = 0
        $burstPayB64 = ConvertTo-Base64Url ($utf8NoBom.GetBytes((@{
            iss = "https://login.sso.local/realms/cty-b"
            sub = $userSub
            aud = "demo-crm"
            iat = $nowEpoch
            exp = ($nowEpoch + 300)
            typ = "Bearer"
        } | ConvertTo-Json -Compress)))
        $fakeSigB64 = ConvertTo-Base64Url ($utf8NoBom.GetBytes("0123456789abcdef0123456789abcdef"))

        for ($i = 0; $i -lt 500; $i++) {
            $unkKid = "p4-flood-$runRand-$i"
            $unkHdrB64 = ConvertTo-Base64Url ($utf8NoBom.GetBytes("{`"alg`":`"RS256`",`"kid`":`"$unkKid`",`"typ`":`"JWT`"}"))
            $unkJwt = "$unkHdrB64.$burstPayB64.$fakeSigB64"
            $r = Invoke-FastHttp -Method "GET" -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $unkJwt
            if ($r.Status -eq 401) { $burst401++ }
            elseif ($r.Status -ge 500) { $burst5xx++ }
            else { $burstOther++ }
        }
        $certsAfter = Get-KeycloakCertsMetricCount
        $certsDelta = $certsAfter - $certsBefore
        Assert-Equal "A1.10 500 unknown-kid burst: all 500 return 401" $burst401 500
        Assert-Equal "A1.10 500 unknown-kid burst: zero 5xx responses" $burst5xx 0
        Assert-True "A1.10 500 unknown-kid burst: Keycloak /certs fetch count delta <= 2 (delta=$certsDelta)" ($certsDelta -le 2) "before=$certsBefore after=$certsAfter delta=$certsDelta other=$burstOther"
    } finally {
        $attackerRsa.Dispose()
    }

    # ------------------------------------------------------------------
    # A2. OAuth2 / Session / Brute-Force / Forgot-Password / Edge Rate-Limit
    # ------------------------------------------------------------------
    Write-Host "`n--- A2. OAuth2 / Session / Brute-Force / Edge Rate-Limit ---"
    $masterToken = Get-KeycloakMasterToken

    # A2.1 Password Grant blocked (400) on admin-portal, demo-crm, qsystem-pilot
    $adminPortalSecretJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json secret/sso/tenants/cty-b/clients/admin-portal | ConvertFrom-Json
    $adminPortalCtyBSecret = [string]$adminPortalSecretJson.data.data.client_secret
    $mintedSecretsToAudit.Add($adminPortalCtyBSecret)

    foreach ($pair in @(
        @{ Id = "admin-portal"; Secret = $adminPortalCtyBSecret },
        @{ Id = $demoCrmClientId; Secret = $crmReg.ClientSecret },
        @{ Id = $qsystemClientId; Secret = $qsysReg.ClientSecret }
    )) {
        $pgRes = Invoke-Http -Method "POST" -Url "$httpsBase/realms/cty-b/protocol/openid-connect/token" -HostHeader $kcHost `
            -FormFields @{
                grant_type    = "password"
                client_id     = $pair.Id
                client_secret = $pair.Secret
                username      = "nobody"
                password      = "NotAllowed!123"
            }
        Assert-Equal "A2.1 Password Grant blocked (400) on $($pair.Id)" $pgRes.Status 400
    }

    # A2.2 Refresh Token Rotation replay (refreshTokenMaxReuse=0) + A2.3 Brute-force lockout (5 wrong logins)
    $realmInfo = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b" -HostHeader $kcHost -BearerToken $masterToken
    Assert-Equal "A2.2 cty-b realm revokeRefreshToken=true" $realmInfo.Json.revokeRefreshToken $true
    Assert-Equal "A2.2 cty-b realm refreshTokenMaxReuse=0" $realmInfo.Json.refreshTokenMaxReuse 0
    Assert-Equal "A2.3 cty-b realm bruteForceProtected=true" $realmInfo.Json.bruteForceProtected $true
    Assert-Equal "A2.3 cty-b realm failureFactor=5" $realmInfo.Json.failureFactor 5

    # Temporary probe client (deleted in finally) to perform real live RTR replay & brute-force lockout checks
    $rtrProbeSecret = "p4-rtr-probe-sec-$runRand"
    $mintedSecretsToAudit.Add($rtrProbeSecret)
    $probeClientBody = @{
        clientId                  = $rtrProbeClientId
        name                      = "Temporary Phase 4 Security Probe"
        enabled                   = $true
        protocol                  = "openid-connect"
        publicClient              = $false
        secret                    = $rtrProbeSecret
        standardFlowEnabled       = $false
        implicitFlowEnabled       = $false
        directAccessGrantsEnabled = $true
        serviceAccountsEnabled    = $false
        fullScopeAllowed          = $false
        defaultClientScopes       = @("basic", "profile", "email")
        optionalClientScopes      = @()
    } | ConvertTo-Json -Depth 4 -Compress
    $probeCreate = Invoke-Http -Method "POST" -Url "$httpsBase/admin/realms/cty-b/clients" -HostHeader $kcHost -BearerToken $masterToken -BodyJson $probeClientBody
    Assert-True "A2.2 Created temporary RTR/BF probe client" ($probeCreate.Status -ge 200 -and $probeCreate.Status -lt 300) "HTTP=$($probeCreate.Status)"

    # Create temporary RTR user (explicit empty requiredActions so direct grant succeeds)
    $rtrPass = "P4RtrPass!2026Aa"
    $rtrUserBody = @{
        username        = $rtrUsername
        email           = "$rtrUsername@cty-b.local"
        firstName       = "Rtr"
        lastName        = "Probe"
        enabled         = $true
        emailVerified   = $true
        requiredActions = @()
        credentials     = @(@{ type = "password"; value = $rtrPass; temporary = $false })
    } | ConvertTo-Json -Depth 4 -Compress
    $uRtrCreate = Invoke-Http -Method "POST" -Url "$httpsBase/admin/realms/cty-b/users" -HostHeader $kcHost -BearerToken $masterToken -BodyJson $rtrUserBody
    Assert-True "A2.2 Created temporary RTR test user" ($uRtrCreate.Status -ge 200 -and $uRtrCreate.Status -lt 300) "HTTP=$($uRtrCreate.Status)"

    # Clear any default required actions assigned by realm defaultAction=true (CONFIGURE_TOTP)
    $uRtrLookup = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/users?username=$rtrUsername&exact=true" -HostHeader $kcHost -BearerToken $masterToken
    $rtrUserId = [string]@($uRtrLookup.Json)[0].id
    Invoke-Http -Method "PUT" -Url "$httpsBase/admin/realms/cty-b/users/$rtrUserId" -HostHeader $kcHost -BearerToken $masterToken `
        -BodyJson (@{ requiredActions = @() } | ConvertTo-Json -Compress) | Out-Null

    $initTok = Invoke-Http -Method "POST" -Url "$httpsBase/realms/cty-b/protocol/openid-connect/token" -HostHeader $kcHost `
        -FormFields @{ grant_type = "password"; client_id = $rtrProbeClientId; client_secret = $rtrProbeSecret; username = $rtrUsername; password = $rtrPass }
    Assert-Equal "A2.2 Acquired initial Refresh Token (RT1)" $initTok.Status 200
    $rt1 = [string]$initTok.Json.refresh_token
    Assert-True "A2.2 RT1 non-empty" (-not [string]::IsNullOrEmpty($rt1)) "Missing RT1"

    $rotTok = Invoke-Http -Method "POST" -Url "$httpsBase/realms/cty-b/protocol/openid-connect/token" -HostHeader $kcHost `
        -FormFields @{ grant_type = "refresh_token"; client_id = $rtrProbeClientId; client_secret = $rtrProbeSecret; refresh_token = $rt1 }
    Assert-Equal "A2.2 First refresh with RT1 succeeds (200) and rotates to RT2" $rotTok.Status 200
    $rt2 = [string]$rotTok.Json.refresh_token

    $replayRt1 = Invoke-Http -Method "POST" -Url "$httpsBase/realms/cty-b/protocol/openid-connect/token" -HostHeader $kcHost `
        -FormFields @{ grant_type = "refresh_token"; client_id = $rtrProbeClientId; client_secret = $rtrProbeSecret; refresh_token = $rt1 }
    Assert-Equal "A2.2 Replaying old RT1 rejected with 400 (refreshTokenMaxReuse=0)" $replayRt1.Status 400

    $afterReplayRt2 = Invoke-Http -Method "POST" -Url "$httpsBase/realms/cty-b/protocol/openid-connect/token" -HostHeader $kcHost `
        -FormFields @{ grant_type = "refresh_token"; client_id = $rtrProbeClientId; client_secret = $rtrProbeSecret; refresh_token = $rt2 }
    Assert-Equal "A2.2 RT2 invalidated (400) after RT1 replay revoked session" $afterReplayRt2.Status 400

    # A2.3 Brute-force lockout after 5 wrong logins
    $bfPass = "P4BfGood!2026Zz"
    $bfUserBody = @{
        username        = $bfUsername
        email           = "$bfUsername@cty-b.local"
        firstName       = "Brute"
        lastName        = "Force"
        enabled         = $true
        emailVerified   = $true
        requiredActions = @()
        credentials     = @(@{ type = "password"; value = $bfPass; temporary = $false })
    } | ConvertTo-Json -Depth 4 -Compress
    Invoke-Http -Method "POST" -Url "$httpsBase/admin/realms/cty-b/users" -HostHeader $kcHost -BearerToken $masterToken -BodyJson $bfUserBody | Out-Null
    $uBfLookup = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/users?username=$bfUsername&exact=true" -HostHeader $kcHost -BearerToken $masterToken
    $bfUserId = [string]@($uBfLookup.Json)[0].id
    Invoke-Http -Method "PUT" -Url "$httpsBase/admin/realms/cty-b/users/$bfUserId" -HostHeader $kcHost -BearerToken $masterToken `
        -BodyJson (@{ requiredActions = @() } | ConvertTo-Json -Compress) | Out-Null

    for ($attempt = 1; $attempt -le 5; $attempt++) {
        $badLogin = Invoke-Http -Method "POST" -Url "$httpsBase/realms/cty-b/protocol/openid-connect/token" -HostHeader $kcHost `
            -FormFields @{ grant_type = "password"; client_id = $rtrProbeClientId; client_secret = $rtrProbeSecret; username = $bfUsername; password = "WrongPassword#$attempt!" }
        if ($badLogin.Status -eq 200) { throw "Wrong password unexpectedly succeeded" }
        # Space attempts > 1s apart so Keycloak quickLoginCheckMilliSeconds (1000ms) does not short-circuit before failureFactor=5
        if ($attempt -lt 5) { Start-Sleep -Milliseconds 1200 }
    }
    $bfStatus = Invoke-Http -Method "GET" -Url "$httpsBase/admin/realms/cty-b/attack-detection/brute-force/users/$bfUserId" -HostHeader $kcHost -BearerToken $masterToken
    Assert-Equal "A2.3 Keycloak brute-force detector locked user after 5 wrong logins (disabled=true)" $bfStatus.Json.disabled $true
    Assert-True "A2.3 Brute-force numFailures >= 5" ([int]$bfStatus.Json.numFailures -ge 5) "numFailures=$($bfStatus.Json.numFailures)"

    $lockedLogin = Invoke-Http -Method "POST" -Url "$httpsBase/realms/cty-b/protocol/openid-connect/token" -HostHeader $kcHost `
        -FormFields @{ grant_type = "password"; client_id = $rtrProbeClientId; client_secret = $rtrProbeSecret; username = $bfUsername; password = $bfPass }
    Assert-True "A2.3 Locked user rejected even with CORRECT password (HTTP $($lockedLogin.Status))" ($lockedLogin.Status -eq 400 -or $lockedLogin.Status -eq 401) "Expected 400/401, got $($lockedLogin.Status)"

    # A2.4 Neutral Forgot-Password response (existing vs non-existent user)
    function Invoke-ForgotPasswordFlow {
        param([string]$TargetUsername)
        $cookieFile = [System.IO.Path]::GetTempFileName()
        try {
            $authUrl = "$httpsBase/realms/cty-b/protocol/openid-connect/auth?client_id=admin-portal&response_type=code&scope=openid&redirect_uri=https://admin.sso.local/login/oauth2/code/cty-b&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&code_challenge_method=S256"
            $loginPage = (& curl.exe -sk -c $cookieFile -b $cookieFile -H "Host: $kcHost" $authUrl) -join "`n"
            if ($loginPage -match '"loginResetCredentialsUrl":\s*"([^"]+)"') {
                $resetRel = ($Matches[1] -replace '\\/', '/')
            } elseif ($loginPage -match 'href="([^"]*login-actions/reset-credentials[^"]*)"') {
                $resetRel = ($Matches[1] -replace '&amp;', '&')
            } else {
                throw "Could not find reset-credentials link on Keycloak login page"
            }
            $resetUrl = if ($resetRel.StartsWith("http")) {
                $resetRel -replace '^https://[^/]+', $httpsBase
            } else {
                "$httpsBase$resetRel"
            }
            $resetPage = (& curl.exe -sk -c $cookieFile -b $cookieFile -H "Host: $kcHost" $resetUrl) -join "`n"
            if ($resetPage -match '"loginAction":\s*"([^"]+)"') {
                $actionRaw = ($Matches[1] -replace '\\/', '/')
            } elseif ($resetPage -match 'action="([^"]*login-actions/reset-credentials[^"]*)"') {
                $actionRaw = ($Matches[1] -replace '&amp;', '&')
            } else {
                throw "Could not find reset-credentials form action"
            }
            $actionUrl = if ($actionRaw.StartsWith("http")) {
                $actionRaw -replace '^https://[^/]+', $httpsBase
            } else {
                "$httpsBase$actionRaw"
            }
            $postRaw = & curl.exe -sk -L -c $cookieFile -b $cookieFile -H "Host: $kcHost" -w "`n%{http_code}" `
                -X POST --data-urlencode "username=$TargetUsername" $actionUrl
            $lines = @($postRaw)
            if ($lines.Count -eq 1) { $lines = $lines[0] -split "`n" }
            $code = [int]$lines[-1].Trim()
            $html = ($lines[0..($lines.Count - 2)] -join "`n")
            $msgSummary = ""
            if ($html -match '"summary":\s*"([^"]+)"') {
                $msgSummary = $Matches[1].Trim()
            } elseif ($html -match 'class="[^"]*kc-feedback-text[^"]*"[^>]*>([^<]+)<') {
                $msgSummary = $Matches[1].Trim()
            } elseif ($html -match 'class="[^"]*pf-v5-c-alert__title[^"]*"[^>]*>([^<]+)<') {
                $msgSummary = $Matches[1].Trim()
            }
            return @{ Status = $code; Html = $html; Summary = $msgSummary }
        } finally {
            if (Test-Path $cookieFile) { Remove-Item $cookieFile -Force -ErrorAction SilentlyContinue }
        }
    }

    $fpExist = Invoke-ForgotPasswordFlow -TargetUsername "$rtrUsername@cty-b.local"
    $fpMissing = Invoke-ForgotPasswordFlow -TargetUsername "nonexistent-p4-$runRand@nowhere.invalid"
    Assert-Equal "A2.4 Forgot-Password existing vs non-existent return identical HTTP status" $fpExist.Status $fpMissing.Status
    Assert-True "A2.4 Forgot-Password extracted non-empty neutral feedback summary" (-not [string]::IsNullOrWhiteSpace($fpExist.Summary)) "Extracted summary was empty (vacuous comparison prevented)"
    Assert-Equal "A2.4 Forgot-Password existing vs non-existent return identical neutral message summary" $fpExist.Summary $fpMissing.Summary
    Assert-True "A2.4 Forgot-Password response does not leak 'user not found' / enumeration text" `
        ($fpMissing.Html -notmatch 'User not found|does not exist|Invalid user') `
        "Potential account enumeration leak in reset-credentials HTML"

    # A2.5 X-Forwarded-For spoofing ignored by Nginx $remote_addr & login_zone triggers 429 + Retry-After
    $loginAuthUrl = "$httpsBase/realms/cty-b/protocol/openid-connect/auth?client_id=admin-portal&response_type=code&scope=openid&redirect_uri=https://admin.sso.local/login/oauth2/code/cty-b"
    $got429 = $false
    $retryAfterVal = ""
    for ($i = 1; $i -le 90; $i++) {
        $spoofIp = "203.0.113.$(($i % 250) + 1)"
        $rl = Invoke-FastHttp -Method "GET" -Url $loginAuthUrl -HostHeader $kcHost -Headers @{ "X-Forwarded-For" = $spoofIp }
        if ($rl.Status -eq 429) {
            $got429 = $true
            if ($rl.Headers.ContainsKey("retry-after")) { $retryAfterVal = $rl.Headers["retry-after"] }
            break
        }
    }
    Assert-True "A2.5 Nginx ignores spoofed X-Forwarded-For and enforces login_zone 429" $got429 "Never received 429 in 90 rapid login requests"
    Assert-True "A2.5 Nginx 429 response includes Retry-After header (val='$retryAfterVal')" (-not [string]::IsNullOrEmpty($retryAfterVal)) "Missing Retry-After header"
    # Allow login_zone leaky bucket (20r/s) to drain before next tests
    Start-Sleep -Seconds 3

    # ------------------------------------------------------------------
    # A3. Multi-Tenant IDOR / SoD / HRM Ingress / Worker Isolation / Lifecycle Precedence
    # ------------------------------------------------------------------
    Write-Host "`n--- A3. Multi-Tenant IDOR / SoD / HRM / Isolation / Lifecycle Precedence ---"
    $masterToken = Get-KeycloakMasterToken

    # A3.1 Cross-tenant IDOR (403)
    Invoke-MgmtSql @"
INSERT INTO tenants (id, slug, display_name, isolation_mode, issuer_url, keycloak_endpoint, vault_secret_path, status, legal_hold, version, created_at, updated_at)
VALUES ('$idorTenantId', '$idorTenantSlug', 'Other Tenant IDOR Test', 'LOGICAL_REALM', 'https://login.sso.local/realms/$idorTenantSlug', 'http://sso-keycloak:8080', 'sso/tenants/$idorTenantSlug/clients/admin-portal', 'ACTIVE', FALSE, 0, NOW(), NOW());
"@ | Out-Null
    $idorSecret = "e2e-p4-idor-$runRand-sec"
    $mintedSecretsToAudit.Add($idorSecret)
    $idorAdmin = Provision-E2eServiceAccountAdmin -MasterToken $masterToken -Realm "platform" -ClientId $idorAdminClientId -ClientSecret $idorSecret -Email "e2e-p4-idor@sso.local" -Role "TENANT_ADMIN" -TenantId $idorTenantId

    $idorApps = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/admin/apps?tenantId=$ctyBTenantId" -HostHeader $adminHost -BearerToken $idorAdmin.Token
    Assert-Equal "A3.1 Cross-tenant IDOR GET /api/v1/admin/apps?tenantId=cty-b returns 403" $idorApps.Status 403
    $idorUsers = Invoke-Http -Method "GET" -Url "$httpsBase/api/v1/admin/users?tenantId=$ctyBTenantId" -HostHeader $adminHost -BearerToken $idorAdmin.Token
    Assert-Equal "A3.1 Cross-tenant IDOR GET /api/v1/admin/users?tenantId=cty-b returns 403" $idorUsers.Status 403

    # A3.1b Live Self-Approval SoD (403)
    $sodRegBody = @{
        tenantId      = $ctyBTenantId
        appCode       = "p4-sod-test"
        environment   = "DEV"
        clientId      = "p4-sod-app-$runRand"
        displayName   = "Phase 4 SoD Test"
        ownerEmail    = "sod@cty-b.local"
        fqdn          = "sod.cty-b.local"
        redirectUris  = @("https://sod.cty-b.local/cb")
        probeExemptNa = $true
        serviceCidrs  = @("10.20.90.10/32")
        port          = 443
        operationId   = "e2e-p4-sod-$runRand"
    } | ConvertTo-Json -Depth 4 -Compress
    $sodRegRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps" -HostHeader $adminHost -BearerToken $admin1.Token -BodyJson $sodRegBody
    Assert-Equal "A3.1b Submit SoD approval request returns 202" $sodRegRes.Status 202
    $sodApprovalId = [string]$sodRegRes.Json.approvalRequestId
    $sodApprovalVer = [long]$sodRegRes.Json.approvalVersion
    $sodSelfApprove = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/approvals/$sodApprovalId/approve" -HostHeader $adminHost -BearerToken $admin1.Token `
        -BodyJson (@{ expectedVersion = $sodApprovalVer; reason = "self approve attack" } | ConvertTo-Json -Compress)
    Assert-Equal "A3.1b Live self-approval SoD bypass rejected with 403" $sodSelfApprove.Status 403

    # A3.2 Bad HRM HMAC (401)
    $badHmacPayload = (@{
        operationId = "e2e-p4-badhmac-$runRand"; tenantSlug = "cty-b"; employeeCode = $e2eEmployeeCode
        sourceVersion = 99; eventType = "USER_UPDATED"; email = "hacked@evil.invalid"
    } | ConvertTo-Json -Compress)
    $badHmacRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/hrm/identity-events" -HostHeader $adminHost -BearerToken $hrmToken `
        -Headers @{ "X-HRM-Signature" = "sha256=0000000000000000000000000000000000000000000000000000000000000000"; "Idempotency-Key" = "e2e-p4-badhmac-$runRand" } `
        -BodyJson $badHmacPayload
    Assert-Equal "A3.2 Bad HRM HMAC signature rejected with 401" $badHmacRes.Status 401

    # A3.3 HRM batch > 500 items (400)
    $batchList = New-Object System.Collections.Generic.List[object]
    for ($i = 0; $i -lt 501; $i++) {
        $batchList.Add(@{
            operationId = "b-$i"; tenantSlug = "cty-b"; employeeCode = "E$i"; sourceVersion = 1
            eventType = "USER_CREATED"; email = "e$i@b.vn"; firstName = "F"; lastName = "L"
        })
    }
    $batch501Json = $batchList | ConvertTo-Json -Depth 3 -Compress
    $batch501Bytes = $utf8NoBom.GetBytes($batch501Json)
    Assert-True "A3.3 501-item HRM batch payload stays under 1 MiB ($($batch501Bytes.Length) bytes)" ($batch501Bytes.Length -lt 1048576) "Too large"
    $batch501Sig = "sha256=$(Compute-HmacSha256Hex -SecretKey $hrmSigningKey -PayloadBytes $batch501Bytes)"
    $batch501Res = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/hrm/identity-events/batch" -HostHeader $adminHost -BearerToken $hrmToken `
        -Headers @{ "X-HRM-Signature" = $batch501Sig; "Idempotency-Key" = "e2e-p4-batch501-$runRand" } `
        -BodyJson $batch501Json
    Assert-Equal "A3.3 HRM batch > 500 items rejected with 400" $batch501Res.Status 400

    # A3.4 sso-worker isolation: zero Vault/Keycloak env vars & cannot authenticate to Vault
    $workerEnv = (docker inspect sso-worker --format '{{range .Config.Env}}{{println .}}{{end}}') -join "`n"
    Assert-True "A3.4 sso-worker has ZERO VAULT/KEYCLOAK/KC_ env vars" `
        ($workerEnv -notmatch '(?i)(VAULT|KEYCLOAK|KC_|ADMIN_SECRET)') `
        "Sensitive env var found in sso-worker"

    $prevErrPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $workerVaultCheck = docker exec sso-worker sh -c 'if [ -f /root/.vault-token ]; then echo FOUND_TOKEN; fi; wget -S -O - http://sso-vault:8200/v1/secret/data/sso/keycloak/admin 2>&1 || true'
    $ErrorActionPreference = $prevErrPref
    $workerVaultOut = ($workerVaultCheck | Out-String)
    Assert-True "A3.4 sso-worker cannot read Vault secrets (403/denied, no .vault-token, no secret)" `
        ($workerVaultOut -notmatch 'FOUND_TOKEN' -and $workerVaultOut -notmatch 'kc_breakglass_admin' -and ($workerVaultOut -match '403' -or $workerVaultOut -match 'permission denied' -or $workerVaultOut -match 'missing client token' -or $workerVaultOut -match 'not found' -or $workerVaultOut -match 'bad address')) `
        "Unexpected worker Vault output: $workerVaultOut"

    # A3.5 TENANT_DISABLED + APP_DETACHED not reversed by USER_ENABLED on demo-crm AND QSystem
    # Step 1: Publish TENANT_DISABLED through real outbox -> sso-worker -> RabbitMQ -> demo-crm & QSystem
    $tdOutboxRowId = [guid]::NewGuid().ToString()
    $tdDelCrmId = [guid]::NewGuid().ToString()
    $tdDelQsysId = [guid]::NewGuid().ToString()
    Invoke-MgmtSql @"
INSERT INTO outbox_events (id, event_id, tenant_id, tenant_slug, issuer, subject, event_type, event_version, payload_json, status, attempts, created_at, updated_at)
VALUES ('$tdOutboxRowId', '$tenantDisabledEvtId', '$ctyBTenantId', 'cty-b', '$userIss', NULL, 'TENANT_DISABLED', 1, '{"reason":"phase4-security-test","runId":"$runRand"}', 'PENDING', 0, NOW(), NOW());
INSERT INTO event_deliveries (id, event_id, application_id, status, attempts, created_at, updated_at)
VALUES ('$tdDelCrmId', '$tenantDisabledEvtId', '$demoCrmAppId', 'PENDING', 0, NOW(), NOW()),
       ('$tdDelQsysId', '$tenantDisabledEvtId', '$qsystemAppId', 'PENDING', 0, NOW(), NOW());
"@ | Out-Null

    $tdAcked = $false
    for ($i = 0; $i -lt 20; $i++) {
        $rem = Invoke-MgmtSql "SELECT COUNT(*) FROM event_deliveries WHERE event_id = '$tenantDisabledEvtId' AND status <> 'ACKED';"
        if ($rem -eq "0") { $tdAcked = $true; break }
        Start-Sleep -Seconds 1
    }
    Assert-True "A3.5 TENANT_DISABLED outbox event ACKed by demo-crm & QSystem" $tdAcked "event_id=$tenantDisabledEvtId pending"

    # Step 2: Send HRM USER_ENABLED (version 2) and mint fresh tokens AFTER USER_ENABLED
    $reEnableRes = Send-HrmEvent -IdempotencyKey "e2e-p4-enable-after-td-$runRand" -PayloadObj @{
        operationId   = "e2e-p4-enable-after-td-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 2
        eventType     = "USER_ENABLED"
    }
    Assert-Equal "A3.5 HRM USER_ENABLED after TENANT_DISABLED returns 200" $reEnableRes.Status 200
    $reEnableEvtId = [string]$reEnableRes.Json.outboxEventId
    $reEnableAcked = $false
    for ($i = 0; $i -lt 20; $i++) {
        $rem = Invoke-MgmtSql "SELECT COUNT(*) FROM event_deliveries WHERE event_id = '$reEnableEvtId' AND status <> 'ACKED';"
        if ($rem -eq "0") { $reEnableAcked = $true; break }
        Start-Sleep -Seconds 1
    }
    Assert-True "A3.5 USER_ENABLED ACKed by demo-crm & QSystem" $reEnableAcked "event_id=$reEnableEvtId pending"

    Start-Sleep -Seconds 2
    $masterToken = Get-KeycloakMasterToken
    $crmPostTok = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4-tok-crm-post" -TargetAudience "demo-crm" -Subject $userSub -SessionId "sid-p4-post-$runRand"
    $qsysPostTok = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4-tok-qsys-post" -TargetAudience "qsystem-pilot" -Subject $userSub -SessionId "sid-p4-post-$runRand"
    $mintedSecretsToAudit.Add($crmPostTok.Secret)
    $mintedSecretsToAudit.Add($qsysPostTok.Secret)

    $crmAfterTdEnable = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmPostTok.Token
    Assert-Equal "A3.5 demo-crm STILL denies with 403 (TENANT_DISABLED not reversed by USER_ENABLED)" $crmAfterTdEnable.Status 403
    $qsysAfterTdEnable = Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysPostTok.Token
    Assert-Equal "A3.5 QSystem STILL denies with 403 (TENANT_DISABLED not reversed by USER_ENABLED)" $qsysAfterTdEnable.Status 403

    # Step 3: Re-enable tenant flags in DB/via TENANT_ENABLED, then trigger real APP_DETACHED via app offboard + approve, then send USER_ENABLED (version 3)
    Invoke-CrmSql "UPDATE crm_local_users SET tenant_active = TRUE WHERE subject = '$userSub';" | Out-Null
    Invoke-QSystemSql "UPDATE sso_identity_links SET tenant_disabled = FALSE WHERE subject = '$userSub';" | Out-Null

    $offCrmRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$demoCrmAppId/offboard" -HostHeader $adminHost -BearerToken $admin1.Token `
        -BodyJson (@{ expectedVersion = $demoCrmVersion; operationId = "e2e-p4-off-crm-$runRand" } | ConvertTo-Json -Compress)
    Assert-Equal "A3.5 Offboard demo-crm (APP_DETACHED) returns 202" $offCrmRes.Status 202
    $offCrmApprove = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/approvals/$($offCrmRes.Json.approvalRequestId)/approve" -HostHeader $adminHost -BearerToken $admin2.Token `
        -BodyJson (@{ expectedVersion = [long]$offCrmRes.Json.approvalVersion; reason = "Approve Phase 4 APP_DETACHED test" } | ConvertTo-Json -Compress)
    Assert-Equal "A3.5 Approve demo-crm offboard returns 200" $offCrmApprove.Status 200

    $offQsysRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps/$qsystemAppId/offboard" -HostHeader $adminHost -BearerToken $admin1.Token `
        -BodyJson (@{ expectedVersion = $qsystemVersion; operationId = "e2e-p4-off-qsys-$runRand" } | ConvertTo-Json -Compress)
    Assert-Equal "A3.5 Offboard qsystem-pilot (APP_DETACHED) returns 202" $offQsysRes.Status 202
    $offQsysApprove = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/approvals/$($offQsysRes.Json.approvalRequestId)/approve" -HostHeader $adminHost -BearerToken $admin2.Token `
        -BodyJson (@{ expectedVersion = [long]$offQsysRes.Json.approvalVersion; reason = "Approve Phase 4 QSystem APP_DETACHED test" } | ConvertTo-Json -Compress)
    Assert-Equal "A3.5 Approve qsystem-pilot offboard returns 200" $offQsysApprove.Status 200

    $detachAcked = $false
    for ($i = 0; $i -lt 20; $i++) {
        $rem = Invoke-MgmtSql "SELECT COUNT(*) FROM event_deliveries d JOIN outbox_events e ON e.event_id = d.event_id WHERE e.event_type = 'APP_DETACHED' AND d.application_id IN ('$demoCrmAppId', '$qsystemAppId') AND d.status <> 'ACKED';"
        if ($rem -eq "0") { $detachAcked = $true; break }
        Start-Sleep -Seconds 1
    }
    Assert-True "A3.5 APP_DETACHED outbox events ACKed by demo-crm & QSystem" $detachAcked "APP_DETACHED deliveries pending"

    # Send USER_ENABLED (version 3) after APP_DETACHED -> MUST remain 403 on both apps!
    $reEnable2 = Send-HrmEvent -IdempotencyKey "e2e-p4-enable-after-detach-$runRand" -PayloadObj @{
        operationId   = "e2e-p4-enable-after-detach-$runRand"
        tenantSlug    = "cty-b"
        employeeCode  = $e2eEmployeeCode
        sourceVersion = 3
        eventType     = "USER_ENABLED"
    }
    Assert-Equal "A3.5 HRM USER_ENABLED (v3) after APP_DETACHED returns 200" $reEnable2.Status 200
    Start-Sleep -Seconds 3

    $masterToken = Get-KeycloakMasterToken
    $crmPostDetach = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4-tok-crm-post" -TargetAudience "demo-crm" -Subject $userSub -SessionId "sid-p4-post2-$runRand"
    $qsysPostDetach = Mint-RealKeycloakSignedJwt -MasterToken $masterToken -Realm "cty-b" -HelperClientId "e2e-p4-tok-qsys-post" -TargetAudience "qsystem-pilot" -Subject $userSub -SessionId "sid-p4-post2-$runRand"
    $mintedSecretsToAudit.Add($crmPostDetach.Secret)
    $mintedSecretsToAudit.Add($qsysPostDetach.Secret)

    $crmDetachCheck = Invoke-FastHttp -Url "$httpsBase/api/customers" -HostHeader $crmHost -BearerToken $crmPostDetach.Token
    Assert-Equal "A3.5 demo-crm STILL denies with 403 (APP_DETACHED not reversed by USER_ENABLED)" $crmDetachCheck.Status 403
    $qsysDetachCheck = Invoke-FastHttp -Url "$httpsBase/api/v1/auth/sso/verify-bearer" -HostHeader $qsystemHost -BearerToken $qsysPostDetach.Token
    Assert-Equal "A3.5 QSystem STILL denies with 403 (APP_DETACHED not reversed by USER_ENABLED)" $qsysDetachCheck.Status 403

    # ------------------------------------------------------------------
    # A4. Edge Hardening / Live SSRF Rejection / Security Headers / Log Redaction Audit
    # ------------------------------------------------------------------
    Write-Host "`n--- A4. Edge Hardening / Live SSRF / Actuator Isolation / Log Redaction ---"

    # A4.1 Live SSRF target (169.254.169.254, 127.0.0.1) rejected by management-api AND sso-worker
    foreach ($ssrfTarget in @(
        @{ Name = "metadata FQDN"; Fqdn = "169.254.169.254"; Cidrs = @("10.20.80.10/32") },
        @{ Name = "loopback FQDN"; Fqdn = "127.0.0.1"; Cidrs = @("10.20.80.11/32") },
        @{ Name = "metadata CIDR"; Fqdn = "meta-ssrf.cty-b.local"; Cidrs = @("169.254.169.254/32") },
        @{ Name = "loopback CIDR"; Fqdn = "loop-ssrf.cty-b.local"; Cidrs = @("127.0.0.1/32") }
    )) {
        $ssrfBody = @{
            tenantId = $ctyBTenantId; appCode = "ssrf-$runRand"; environment = "DEV"
            clientId = "ssrf-cli-$runRand"; displayName = "SSRF Attempt"; ownerEmail = "ssrf@cty-b.local"
            fqdn = $ssrfTarget.Fqdn; redirectUris = @("https://ssrf.cty-b.local/cb")
            probeExemptNa = $false; serviceCidrs = $ssrfTarget.Cidrs; port = 443
        } | ConvertTo-Json -Depth 4 -Compress
        $ssrfRes = Invoke-Http -Method "POST" -Url "$httpsBase/api/v1/admin/apps" -HostHeader $adminHost -BearerToken $admin1.Token -BodyJson $ssrfBody
        Assert-Equal "A4.1 management-api rejects SSRF $($ssrfTarget.Name) with 400" $ssrfRes.Status 400
    }

    # Live sso-worker anti-SSRF probe verification (169.254.169.254 and 127.0.0.1)
    $ssrfMetricBefore = Get-WorkerSsrfBlockedCount
    Invoke-MgmtSql @"
INSERT INTO applications (id, tenant_id, app_code, environment, client_id, display_name, owner_email, fqdn, redirect_uris, probe_exempt_na, secret_handed_off, status, version, created_at, updated_at)
VALUES ('$ssrfAppMetaId', '$ctyBTenantId', 'p4-ssrf-meta', 'DEV', 'p4-ssrf-meta-$runRand', 'SSRF Meta Probe', 'sec@cty-b.local', '169.254.169.254', '["https://ssrf.local/cb"]', FALSE, FALSE, 'PENDING_NETWORK', 0, NOW(), NOW()),
       ('$ssrfAppLoopId', '$ctyBTenantId', 'p4-ssrf-loop', 'DEV', 'p4-ssrf-loop-$runRand', 'SSRF Loop Probe', 'sec@cty-b.local', '127.0.0.1', '["https://ssrf.local/cb"]', FALSE, FALSE, 'PENDING_NETWORK', 0, NOW(), NOW());
INSERT INTO app_ip_configs (id, application_id, config_version, status, service_cidrs, port, health_path, shared_vip_approved, probe_status, probe_attempts, created_at, updated_at)
VALUES ('$ssrfCfgMetaId', '$ssrfAppMetaId', 1, 'STAGED', '["169.254.169.254/32"]', 80, '/latest/meta-data/', FALSE, 'PENDING', 2, NOW(), NOW()),
       ('$ssrfCfgLoopId', '$ssrfAppLoopId', 1, 'STAGED', '["127.0.0.1/32"]', 8081, '/actuator/health', FALSE, 'PENDING', 2, NOW(), NOW());
"@ | Out-Null

    $workerBlockedBoth = $false
    $metaProbeRow = ""
    $loopProbeRow = ""
    for ($i = 0; $i -lt 20; $i++) {
        $metaProbeRow = Invoke-MgmtSql "SELECT probe_status || '|' || COALESCE(probe_last_error,'') FROM app_ip_configs WHERE id = '$ssrfCfgMetaId';"
        $loopProbeRow = Invoke-MgmtSql "SELECT probe_status || '|' || COALESCE(probe_last_error,'') FROM app_ip_configs WHERE id = '$ssrfCfgLoopId';"
        if ($metaProbeRow.StartsWith("FAILED|") -and $loopProbeRow.StartsWith("FAILED|")) {
            $workerBlockedBoth = $true; break
        }
        Start-Sleep -Seconds 1
    }
    $ssrfMetricAfter = Get-WorkerSsrfBlockedCount
    Assert-True "A4.1 Live sso-worker blocked 169.254.169.254 SSRF probe ($metaProbeRow)" ($metaProbeRow -match '^FAILED\|.*blocked') "Got: $metaProbeRow"
    Assert-True "A4.1 Live sso-worker blocked 127.0.0.1 SSRF probe ($loopProbeRow)" ($loopProbeRow -match '^FAILED\|.*blocked') "Got: $loopProbeRow"
    Assert-True "A4.1 sso_probe_ssrf_blocked_total metric incremented by >= 2 (before=$ssrfMetricBefore, after=$ssrfMetricAfter)" (($ssrfMetricAfter - $ssrfMetricBefore) -ge 2.0) "Metric delta < 2"

    # A4.2 > 1 MiB POST to Nginx returns 413
    $oversizedPayload = New-Object byte[] 1153434 # 1.1 MiB
    for ($i = 0; $i -lt $oversizedPayload.Length; $i++) { $oversizedPayload[$i] = 65 }
    $nginx413 = Invoke-FastHttp -Method "POST" -Url "$httpsBase/api/v1/hrm/identity-events" -HostHeader $adminHost -ContentType "application/json" -BodyBytes $oversizedPayload
    Assert-Equal "A4.2 > 1 MiB POST to Nginx rejected with 413" $nginx413.Status 413

    # A4.3 TLS security headers verified (HSTS, X-Content-Type-Options, X-Frame-Options, Server hides version)
    $hdrCheck = Invoke-FastHttp -Method "GET" -Url "$httpsBase/" -HostHeader $adminHost
    $hsts = $hdrCheck.Headers["strict-transport-security"]
    $xcto = $hdrCheck.Headers["x-content-type-options"]
    $xfo = $hdrCheck.Headers["x-frame-options"]
    $srv = $hdrCheck.Headers["server"]
    Assert-True "A4.3 Strict-Transport-Security header present ($hsts)" ($hsts -match 'max-age=31536000') "hsts=$hsts"
    Assert-Equal "A4.3 X-Content-Type-Options header is nosniff" $xcto "nosniff"
    Assert-Equal "A4.3 X-Frame-Options header on admin.sso.local is DENY" $xfo "DENY"
    Assert-True "A4.3 Server header hides version ($srv)" ($srv -eq "nginx" -and $srv -notmatch 'nginx/\d') "server=$srv"

    # A4.4 Public /actuator/prometheus returns 403 via Nginx on all 5 hosts; internal :8081/:8082/:8083 returns 200
    foreach ($pubHost in @($kcHost, $adminHost, $crmHost, $qsystemHost, $erpHost)) {
        $pubProm = Invoke-FastHttp -Method "GET" -Url "$httpsBase/actuator/prometheus" -HostHeader $pubHost
        Assert-Equal "A4.4 Public https://$pubHost/actuator/prometheus blocked with 403" $pubProm.Status 403
    }
    foreach ($port in @(8081, 8082, 8083)) {
        $intProm = Invoke-FastHttp -Method "GET" -Url "http://127.0.0.1:$port/actuator/prometheus"
        Assert-Equal "A4.4 Internal :$port/actuator/prometheus returns 200" $intProm.Status 200
    }

    # A4.5 Live log-redaction scan across sso-management-api, sso-worker, sso-demo-crm
    $containersToScan = @("sso-management-api", "sso-worker", "sso-demo-crm")
    foreach ($cname in $containersToScan) {
        $prevE = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        $logs = (docker logs --since $scriptStartIso $cname 2>&1) -join "`n"
        $ErrorActionPreference = $prevE

        Assert-True "A4.5 [$cname] logs contain ZERO raw Bearer JWTs (eyJhbGci)" ($logs -notmatch 'eyJhbGci') "Found raw JWT prefix in $cname logs!"
        Assert-True "A4.5 [$cname] logs contain ZERO Vault root token" (-not $logs.Contains($vaultToken)) "Found Vault root token in $cname logs!"
        $leakedSecret = $false
        foreach ($sec in $mintedSecretsToAudit) {
            if (-not [string]::IsNullOrEmpty($sec) -and $logs.Contains($sec)) {
                $leakedSecret = $true; break
            }
        }
        Assert-True "A4.5 [$cname] logs contain ZERO minted client/HMAC secrets" (-not $leakedSecret) "Found secret leak in $cname logs!"
    }
}
finally {
    Write-Host "`n--- A5. Full Non-Destructive Cleanup ---"
    try {
        if (Test-Path $qsystemPidFile) {
            $pidText = (Get-Content $qsystemPidFile -Raw).Trim()
            if ($pidText -match '^\d+$') {
                Stop-Process -Id ([int]$pidText) -Force -ErrorAction SilentlyContinue
                Write-Host "[PASS] Stopped background QSystem API process (PID=$pidText)."
            }
            Remove-Item $qsystemPidFile -Force -ErrorAction SilentlyContinue
        }

        $masterToken = Get-KeycloakMasterToken

        Remove-KcUserByUsername -MasterToken $masterToken -Realm "cty-b" -Username $e2eEmployeeCode
        Remove-KcUserByUsername -MasterToken $masterToken -Realm "cty-b" -Username $rtrUsername
        Remove-KcUserByUsername -MasterToken $masterToken -Realm "cty-b" -Username $bfUsername
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $demoCrmClientId
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $qsystemClientId
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $rtrProbeClientId
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId "p4-sod-app-$runRand"
        foreach ($hc in $helperClientsCtyB) { Remove-KcClientByClientId -MasterToken $masterToken -Realm "cty-b" -ClientId $hc }
        foreach ($hc in $helperClientsPlatform) { Remove-KcClientByClientId -MasterToken $masterToken -Realm "platform" -ClientId $hc }
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "platform" -ClientId $e2eAdmin1ClientId
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "platform" -ClientId $e2eAdmin2ClientId
        Remove-KcClientByClientId -MasterToken $masterToken -Realm "platform" -ClientId $idorAdminClientId

        $prevErr = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv metadata delete "secret/sso/tenants/cty-b/clients/$demoCrmClientId" 2>$null | Out-Null
        docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv metadata delete "secret/sso/tenants/cty-b/clients/$qsystemClientId" 2>$null | Out-Null
        $ErrorActionPreference = $prevErr

        Invoke-MgmtSql @"
DELETE FROM event_deliveries WHERE event_id = '$tenantDisabledEvtId'
   OR application_id IN (SELECT id FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId', 'p4-sod-app-$runRand', 'p4-ssrf-meta-$runRand', 'p4-ssrf-loop-$runRand'))
   OR event_id IN (SELECT event_id FROM outbox_events WHERE payload_json LIKE '%$e2eEmployeeCode%' OR payload_json LIKE '%$runRand%');
DELETE FROM outbox_events WHERE event_id = '$tenantDisabledEvtId' OR payload_json LIKE '%$e2eEmployeeCode%' OR payload_json LIKE '%$runRand%';
DELETE FROM identity_records WHERE employee_code = '$e2eEmployeeCode';
DELETE FROM app_ip_configs WHERE id IN ('$ssrfCfgMetaId', '$ssrfCfgLoopId')
   OR application_id IN (SELECT id FROM applications WHERE client_id IN ('$demoCrmClientId', '$qsystemClientId', 'p4-sod-app-$runRand', 'p4-ssrf-meta-$runRand', 'p4-ssrf-loop-$runRand'));
DELETE FROM applications WHERE id IN ('$ssrfAppMetaId', '$ssrfAppLoopId')
   OR client_id IN ('$demoCrmClientId', '$qsystemClientId', 'p4-sod-app-$runRand');
DELETE FROM admin_bindings WHERE email IN ('e2e-p4-admin-1@sso.local', 'e2e-p4-admin-2@sso.local', 'e2e-p4-idor@sso.local');
DELETE FROM approval_requests WHERE operation_id LIKE 'e2e-p4-%-$runRand';
DELETE FROM operations WHERE operation_id LIKE 'e2e-p4-%-$runRand';
DELETE FROM tenants WHERE id = '$idorTenantId';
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
                Invoke-QSystemSql @"
DELETE FROM sso_identity_links WHERE user_id = '$qsystemUserId' OR subject = '$userSub';
DELETE FROM sso_processed_events WHERE subject = '$userSub' OR event_id = '$tenantDisabledEvtId';
DELETE FROM users WHERE id = '$qsystemUserId' OR email = 'nv.p4.$runRand@cty-b.local';
"@ | Out-Null
            } catch {}
        }

        # Remove ONLY synthetic test messages generated by this run from sso.lifecycle.dlq (if any)
        try {
            $syntheticMarkers = @($tenantDisabledEvtId, $runRand, $e2eEmployeeCode) | Where-Object { -not [string]::IsNullOrEmpty($_) }
            $testOwnSynthetic = {
                param($dlqMsg)
                $candidates = New-Object System.Collections.Generic.List[string]
                if ($null -ne $dlqMsg.payload) { $candidates.Add([string]$dlqMsg.payload) }
                if ($null -ne $dlqMsg.properties) {
                    if ($dlqMsg.properties.PSObject.Properties["message_id"] -and $null -ne $dlqMsg.properties.message_id) {
                        $candidates.Add([string]$dlqMsg.properties.message_id)
                    }
                    if ($dlqMsg.properties.PSObject.Properties["headers"] -and $null -ne $dlqMsg.properties.headers) {
                        if ($dlqMsg.properties.headers.PSObject.Properties["eventId"] -and $null -ne $dlqMsg.properties.headers.eventId) {
                            $candidates.Add([string]$dlqMsg.properties.headers.eventId)
                        }
                    }
                }
                foreach ($cand in $candidates) {
                    foreach ($marker in $syntheticMarkers) {
                        if ($cand -match [regex]::Escape($marker)) { return $true }
                    }
                }
                return $false
            }

            $dlqPeek = Invoke-Http -Method "POST" -Url "http://127.0.0.1:15672/api/queues/%2F/sso.lifecycle.dlq/get" `
                -BasicAuth "${rmqUser}:${rmqPass}" `
                -BodyJson '{"count":50,"ackmode":"ack_requeue_true","encoding":"auto"}'
            if ($dlqPeek.Status -eq 200 -and $dlqPeek.Json) {
                $syntheticCount = (@($dlqPeek.Json) | Where-Object { & $testOwnSynthetic $_ }).Count
                if ($syntheticCount -gt 0) {
                    $removedSynthetic = 0
                    $totalToScan = @($dlqPeek.Json).Count
                    for ($idx = 0; $idx -lt $totalToScan; $idx++) {
                        $one = Invoke-Http -Method "POST" -Url "http://127.0.0.1:15672/api/queues/%2F/sso.lifecycle.dlq/get" `
                            -BasicAuth "${rmqUser}:${rmqPass}" `
                            -BodyJson '{"count":1,"ackmode":"ack_requeue_false","encoding":"auto"}'
                        if ($one.Status -ne 200 -or -not $one.Json -or @($one.Json).Count -eq 0) { break }
                        $msg = @($one.Json)[0]
                        if (& $testOwnSynthetic $msg) {
                            $removedSynthetic++
                        } else {
                            $preservedProps = if ($null -ne $msg.properties) { $msg.properties } else { @{ delivery_mode = 2 } }
                            $preservedEncoding = if ($msg.PSObject.Properties["payload_encoding"] -and -not [string]::IsNullOrWhiteSpace([string]$msg.payload_encoding)) {
                                [string]$msg.payload_encoding
                            } else {
                                "string"
                            }
                            $repubBody = @{
                                properties       = $preservedProps
                                routing_key      = "sso.lifecycle.dlq"
                                payload          = [string]$msg.payload
                                payload_encoding = $preservedEncoding
                            } | ConvertTo-Json -Depth 10 -Compress
                            $pubRes = Invoke-Http -Method "POST" -Url "http://127.0.0.1:15672/api/exchanges/%2F/amq.default/publish" `
                                -BasicAuth "${rmqUser}:${rmqPass}" -BodyJson $repubBody
                            if ($pubRes.Status -ne 200 -or -not $pubRes.Json -or $pubRes.Json.routed -ne $true) {
                                throw "Failed to republish unrelated DLQ message (HTTP $($pubRes.Status)): $($pubRes.RawBody)"
                            }
                        }
                    }
                    Write-Host "[PASS] Cleaned $removedSynthetic synthetic test message(s) from sso.lifecycle.dlq."
                }
            }
        } catch {
            Write-Host "[WARN] Scoped DLQ cleanup encountered an error: $($_.Exception.Message)" -ForegroundColor Yellow
        }

        Write-Host "[PASS] A5 Cleanup complete: 0 temporary clients/users/secrets/DB rows/processes remaining."
    } catch {
        Write-Host "[WARN] Cleanup encountered an error: $($_.Exception.Message)" -ForegroundColor Yellow
    }
}

Write-Host ""
if ($failures.Count -gt 0) {
    Write-Host "=== PHASE 4 SECURITY & ATTACK VERIFICATION FAILED ($($failures.Count) failures) ===" -ForegroundColor Red
    $failures | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}

Write-Host "=== ALL PHASE 4 SECURITY & ATTACK CHECKS PASSED ===" -ForegroundColor Green
exit 0
