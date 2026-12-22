$ErrorActionPreference = "Stop"

$certsDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$crtFile = Join-Path $certsDir "sso.crt"
$keyFile = Join-Path $certsDir "sso.key"

if ((Test-Path $crtFile) -and (Test-Path $keyFile)) {
    Write-Host "[OK] Dev TLS certificates already exist at $certsDir"
    exit 0
}

Write-Host "Generating self-signed dev TLS certificate with SANs for *.sso.local and localhost..."
$subj = "/C=VN/ST=HCM/L=HCM/O=EnterpriseSSO/OU=Dev/CN=login.sso.local"
$san = "subjectAltName=DNS:login.sso.local,DNS:admin.sso.local,DNS:erp.sso.local,DNS:crm.sso.local,DNS:localhost,IP:127.0.0.1"

docker run --rm -v "${certsDir}:/certs" alpine/openssl req -x509 -nodes -days 365 -newkey rsa:2048 `
    -keyout /certs/sso.key -out /certs/sso.crt `
    -subj $subj -addext $san

if (-not ((Test-Path $crtFile) -and (Test-Path $keyFile))) {
    throw "Failed to generate dev TLS certificates"
}
Write-Host "[OK] Generated $crtFile and $keyFile"
