$ErrorActionPreference = "Stop"

$kcBase = "https://localhost"
$kcHost = "login.sso.local"
$vaultToken = if ($env:VAULT_DEV_ROOT_TOKEN) { $env:VAULT_DEV_ROOT_TOKEN } else { "dev-root-token-change-me" }
$failures = @()

function Assert-Equal {
    param([string]$Name, $Actual, $Expected)
    if ($Actual -eq $Expected) {
        Write-Host "[PASS] $Name ($Actual)"
    } else {
        Write-Host "[FAIL] $Name — expected '$Expected', got '$Actual'" -ForegroundColor Red
        $script:failures += "$Name (expected=$Expected, actual=$Actual)"
    }
}

function Assert-True {
    param([string]$Name, [bool]$Condition, [string]$Detail = "")
    if ($Condition) {
        Write-Host "[PASS] $Name"
    } else {
        Write-Host "[FAIL] $Name — $Detail" -ForegroundColor Red
        $script:failures += "$Name ($Detail)"
    }
}

Write-Host "=== Phase 1 Acceptance Verification (Proposal v2.3) ==="

# 1. OIDC Discovery & HTTPS Reverse Proxy Headers (Review Focus #4)
foreach ($realm in @("platform", "cty-b")) {
    $disc = & curl.exe -sk -H "Host: $kcHost" "$kcBase/realms/$realm/.well-known/openid-configuration" | ConvertFrom-Json
    Assert-Equal "OIDC issuer for '$realm'" $disc.issuer "https://login.sso.local/realms/$realm"
}

# 2. Baseline p.66 Realm Configuration & Mandatory MFA (Review Focus #3)
$kcAdminJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json secret/sso/keycloak/admin | ConvertFrom-Json
$tokenResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
    --data-urlencode "grant_type=password" `
    --data-urlencode "client_id=admin-cli" `
    --data-urlencode "username=$($kcAdminJson.data.data.username)" `
    --data-urlencode "password=$($kcAdminJson.data.data.password)" `
    "$kcBase/realms/master/protocol/openid-connect/token" | ConvertFrom-Json
$adminToken = $tokenResp.access_token

foreach ($realm in @("platform", "cty-b")) {
    $r = & curl.exe -sk -H "Host: $kcHost" -H "Authorization: Bearer $adminToken" "$kcBase/admin/realms/$realm" | ConvertFrom-Json
    Assert-Equal "[$realm] accessTokenLifespan (5m)" $r.accessTokenLifespan 300
    Assert-Equal "[$realm] ssoSessionIdleTimeout (60m)" $r.ssoSessionIdleTimeout 3600
    Assert-Equal "[$realm] ssoSessionMaxLifespan (24h)" $r.ssoSessionMaxLifespan 86400
    Assert-Equal "[$realm] clientSessionIdleTimeout (45m)" $r.clientSessionIdleTimeout 2700
    Assert-Equal "[$realm] clientSessionMaxLifespan (12h)" $r.clientSessionMaxLifespan 43200
    Assert-Equal "[$realm] revokeRefreshToken (rotation)" $r.revokeRefreshToken $true
    Assert-Equal "[$realm] refreshTokenMaxReuse" $r.refreshTokenMaxReuse 0
    Assert-Equal "[$realm] bruteForceProtected" $r.bruteForceProtected $true
    Assert-Equal "[$realm] loginTheme" $r.loginTheme "enterprise-sso"
    Assert-Equal "[$realm] browserFlow (mandatory MFA)" $r.browserFlow "browser-mandatory-mfa"
    Assert-Equal "[$realm] defaultLocale" $r.defaultLocale "vi"

    $totpAction = & curl.exe -sk -H "Host: $kcHost" -H "Authorization: Bearer $adminToken" "$kcBase/admin/realms/$realm/authentication/required-actions/CONFIGURE_TOTP" | ConvertFrom-Json
    Assert-Equal "[$realm] CONFIGURE_TOTP defaultAction" $totpAction.defaultAction $true
}

# 3. Custom Keycloakify Theme Rendered on Live Login Page (Review Focus #1)
$loginHtml = & curl.exe -skL -H "Host: $kcHost" `
    "$kcBase/realms/cty-b/protocol/openid-connect/auth?client_id=admin-portal&response_type=code&scope=openid&redirect_uri=https%3A%2F%2Fadmin.sso.local%2Fcallback&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&code_challenge_method=S256"
Assert-True "Live login HTML loads enterprise-sso Keycloakify theme" `
    ($loginHtml -match "enterprise-sso" -and $loginHtml -match "kcContext") `
    "Keycloakify bundle/kcContext not found in login HTML"

# 4. Access Token Integrity: RS256, dedicated aud, ZERO business roles (Review Focus #3 & p.66)
$hrmSecretJson = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json secret/sso/platform/hrm-sync | ConvertFrom-Json
$hrmTokenResp = & curl.exe -sk -X POST -H "Host: $kcHost" -H "Content-Type: application/x-www-form-urlencoded" `
    --data-urlencode "grant_type=client_credentials" `
    --data-urlencode "client_id=$($hrmSecretJson.data.data.client_id)" `
    --data-urlencode "client_secret=$($hrmSecretJson.data.data.client_secret)" `
    --data-urlencode "scope=hrm:sync" `
    "$kcBase/realms/platform/protocol/openid-connect/token" | ConvertFrom-Json

Assert-True "HRM client credentials token issued" (-not [string]::IsNullOrEmpty($hrmTokenResp.access_token)) "No access_token returned"
if ($hrmTokenResp.access_token) {
    $parts = $hrmTokenResp.access_token.Split(".")
    function Decode-JwtPart([string]$b64) {
        $padded = $b64.Replace("-", "+").Replace("_", "/")
        switch ($padded.Length % 4) { 2 { $padded += "==" } 3 { $padded += "=" } }
        return [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String($padded)) | ConvertFrom-Json
    }
    $hdr = Decode-JwtPart $parts[0]
    $pay = Decode-JwtPart $parts[1]
    Assert-Equal "JWT header alg" $hdr.alg "RS256"
    Assert-Equal "JWT iss" $pay.iss "https://login.sso.local/realms/platform"
    Assert-True "JWT aud contains management-api" ($pay.aud -contains "management-api" -or $pay.aud -eq "management-api") "aud=$($pay.aud)"
    Assert-True "JWT has NO realm_access business roles" ($null -eq $pay.realm_access) "Found unexpected realm_access"
    Assert-True "JWT has NO resource_access business roles" ($null -eq $pay.resource_access) "Found unexpected resource_access"
    Assert-True "JWT scope includes hrm:sync" ($pay.scope -match "hrm:sync") "scope=$($pay.scope)"
}

# 5. DB & Vault Isolation (Review Focus #5)
$ErrorActionPreference = "Continue"
$pgOut = docker exec sso-postgres psql -U mgmt_user -d keycloak -c "SELECT 1" 2>&1
$pgExit = $LASTEXITCODE
$ErrorActionPreference = "Stop"
Assert-True "mgmt_user denied access to keycloak DB" ($pgExit -ne 0) "Unexpectedly allowed DB connection"

$roleId = (docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault read -field=role_id auth/approle/role/management-api/role-id).Trim()
$secretId = (docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault write -f -field=secret_id auth/approle/role/management-api/secret-id).Trim()
$appToken = (docker exec sso-vault vault write -field=token auth/approle/login "role_id=$roleId" "secret_id=$secretId").Trim()
$ErrorActionPreference = "Continue"
$vaultDenied = docker exec -e "VAULT_TOKEN=$appToken" sso-vault vault kv get secret/other/forbidden 2>&1
$vaultExit = $LASTEXITCODE
$ErrorActionPreference = "Stop"
Assert-True "Vault management-api policy denies non-sso paths" ($vaultExit -ne 0) "Unexpectedly allowed Vault read"

Write-Host ""
if ($failures.Count -gt 0) {
    Write-Host "=== PHASE 1 VERIFICATION FAILED ($($failures.Count) failures) ===" -ForegroundColor Red
    $failures | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}

Write-Host "=== ALL PHASE 1 ACCEPTANCE CHECKS PASSED ===" -ForegroundColor Green
exit 0
