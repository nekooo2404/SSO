param(
    [switch]$Force
)

$ErrorActionPreference = "Stop"

$certsDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$crtFile = Join-Path $certsDir "sso.crt"
$keyFile = Join-Path $certsDir "sso.key"

$requiredSans = @(
    "DNS:login.sso.local",
    "DNS:admin.sso.local",
    "DNS:erp.sso.local",
    "DNS:crm.sso.local",
    "DNS:qsystem.sso.local",
    "DNS:localhost",
    "IP:127.0.0.1"
)

if (-not $Force -and (Test-Path $crtFile) -and (Test-Path $keyFile)) {
    $prevErr = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $existingSan = (docker run --rm -v "${certsDir}:/certs" alpine/openssl x509 -in /certs/sso.crt -noout -ext subjectAltName 2>$null | Out-String)
    $sanExit = $LASTEXITCODE
    $ErrorActionPreference = $prevErr

    if ($sanExit -eq 0 -and $existingSan -match "qsystem\.sso\.local" -and $existingSan -match "crm\.sso\.local") {
        Write-Host "[OK] Dev TLS certificates already exist with required SANs at $certsDir"
        exit 0
    }
    Write-Host "[INFO] Existing dev TLS certificate is missing required SANs (e.g. qsystem.sso.local); regenerating..."
}

Write-Host "Generating self-signed dev TLS certificate with SANs for *.sso.local and localhost..."
$subj = "/C=VN/ST=HCM/L=HCM/O=EnterpriseSSO/OU=Dev/CN=login.sso.local"
$san = "subjectAltName=$($requiredSans -join ',')"

docker run --rm -v "${certsDir}:/certs" alpine/openssl req -x509 -nodes -days 365 -newkey rsa:2048 `
    -keyout /certs/sso.key -out /certs/sso.crt `
    -subj $subj -addext $san

if (-not ((Test-Path $crtFile) -and (Test-Path $keyFile))) {
    throw "Failed to generate dev TLS certificates"
}
Write-Host "[OK] Generated $crtFile and $keyFile"
