param(
    [string]$QSystemRoot = "D:\Projects\QSystem",
    [string]$SsoAppId = "22222222-2222-4222-8222-222222222222",
    [string]$OidcClientId = "qsystem-pilot",
    [string]$OidcClientSecret = "",
    [string]$TenantSlug = "cty-b",
    [string]$RabbitMqUrl = "",
    [int]$PostgresPort = 55432,
    [int]$RedisPort = 56379,
    [int]$ApiPort = 4000,
    [string]$PidFile = "",
    [switch]$RestartIfRunning
)

$ErrorActionPreference = "Stop"

$qsystemPackages = Join-Path $QSystemRoot "qsystem-packages"
$infraCompose = Join-Path $qsystemPackages "infra\docker-compose.yml"
$apiDir = Join-Path $qsystemPackages "apps\api"
$distMain = Join-Path $apiDir "dist\main.js"
$prismaCmd = Join-Path $apiDir "node_modules\.bin\prisma.cmd"

if (-not (Test-Path $infraCompose)) {
    throw "QSystem docker-compose.yml not found at $infraCompose"
}
if (-not (Test-Path $distMain)) {
    throw "QSystem API dist/main.js not found at $distMain. Run 'pnpm --filter api build' in $qsystemPackages first."
}

if (-not $RabbitMqUrl) {
    $rmqUser = if ($env:RABBITMQ_DEFAULT_USER) { $env:RABBITMQ_DEFAULT_USER } else { "sso_broker" }
    $rmqPass = if ($env:RABBITMQ_DEFAULT_PASS) { $env:RABBITMQ_DEFAULT_PASS } else { "dev_rmq_change_me" }
    $RabbitMqUrl = "amqp://${rmqUser}:${rmqPass}@127.0.0.1:5672"
}

if (-not $OidcClientSecret) {
    $vaultToken = if ($env:VAULT_DEV_ROOT_TOKEN) { $env:VAULT_DEV_ROOT_TOKEN } else { "dev-root-token-change-me" }
    $prevErr = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $vaultJsonRaw = docker exec -e "VAULT_TOKEN=$vaultToken" sso-vault vault kv get -format=json "secret/sso/tenants/$TenantSlug/clients/$OidcClientId" 2>$null
    $vaultExit = $LASTEXITCODE
    $ErrorActionPreference = $prevErr
    if ($vaultExit -eq 0 -and $vaultJsonRaw) {
        $vaultObj = $vaultJsonRaw | ConvertFrom-Json
        $OidcClientSecret = [string]$vaultObj.data.data.client_secret
    }
}

if (-not $OidcClientSecret) {
    Write-Host "[WARN] OIDC_CLIENT_SECRET not provided and not found in Vault at secret/sso/tenants/$TenantSlug/clients/$OidcClientId; using dev placeholder." -ForegroundColor Yellow
    $OidcClientSecret = "dev-qsystem-pilot-secret"
}

# 1. Start isolated QSystem pilot Postgres & Redis on non-conflicting local ports
Write-Host "[INFO] Starting QSystem pilot Postgres (:$PostgresPort) and Redis (:$RedisPort)..."
$savedEnv = @{
    POSTGRES_PORT   = $env:POSTGRES_PORT
    REDIS_PORT      = $env:REDIS_PORT
    S3_PORT         = $env:S3_PORT
    S3_CONSOLE_PORT = $env:S3_CONSOLE_PORT
}
try {
    $env:POSTGRES_PORT = "$PostgresPort"
    $env:REDIS_PORT = "$RedisPort"
    $env:S3_PORT = "59000"
    $env:S3_CONSOLE_PORT = "59001"

    & docker compose -p qsystem-pilot -f $infraCompose up -d --wait postgres redis
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to start QSystem pilot postgres/redis containers"
    }
} finally {
    foreach ($k in $savedEnv.Keys) {
        if ($null -eq $savedEnv[$k]) {
            Remove-Item "Env:$k" -ErrorAction SilentlyContinue
        } else {
            Set-Item "Env:$k" $savedEnv[$k]
        }
    }
}

$databaseUrl = "postgresql://qsystem:postgres@127.0.0.1:${PostgresPort}/qsystem"
$redisUrl = "redis://127.0.0.1:${RedisPort}"

# 2. Apply Prisma migrations to QSystem pilot DB
Write-Host "[INFO] Running Prisma migrations against $databaseUrl..."
$prevDbUrl = $env:DATABASE_URL
try {
    $env:DATABASE_URL = $databaseUrl
    Push-Location $apiDir
    try {
        if (Test-Path $prismaCmd) {
            & $prismaCmd migrate deploy
        } else {
            & npx prisma migrate deploy
        }
        if ($LASTEXITCODE -ne 0) {
            throw "prisma migrate deploy failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
} finally {
    if ($null -eq $prevDbUrl) {
        Remove-Item Env:DATABASE_URL -ErrorAction SilentlyContinue
    } else {
        $env:DATABASE_URL = $prevDbUrl
    }
}

# 3. Check if QSystem API is already listening on $ApiPort
$healthUrl = "http://127.0.0.1:${ApiPort}/health/live"
function Test-QSystemHealth {
    $prevErr = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $code = (& curl.exe -s -o NUL -w "%{http_code}" $healthUrl 2>$null)
    $exit = $LASTEXITCODE
    $ErrorActionPreference = $prevErr
    return ($exit -eq 0 -and $code -eq "200")
}

if (Test-QSystemHealth) {
    if (-not $RestartIfRunning) {
        Write-Host "[OK] QSystem API is already healthy at $healthUrl"
        exit 0
    }
    Write-Host "[INFO] Stopping existing process listening on port $ApiPort..."
    $conns = Get-NetTCPConnection -LocalPort $ApiPort -State Listen -ErrorAction SilentlyContinue
    foreach ($c in $conns) {
        if ($c.OwningProcess -gt 0) {
            Stop-Process -Id $c.OwningProcess -Force -ErrorAction SilentlyContinue
        }
    }
    Start-Sleep -Seconds 1
}

# 4. Launch QSystem API (node dist/main.js) with Enterprise SSO OIDC + RabbitMQ config
Write-Host "[INFO] Launching QSystem API on port $ApiPort (SSO_APP_ID=$SsoAppId, OIDC_CLIENT_ID=$OidcClientId)..."
$stdoutLog = Join-Path $env:TEMP "qsystem-pilot-stdout.log"
$stderrLog = Join-Path $env:TEMP "qsystem-pilot-stderr.log"
if (Test-Path $stdoutLog) { Remove-Item $stdoutLog -Force -ErrorAction SilentlyContinue }
if (Test-Path $stderrLog) { Remove-Item $stderrLog -Force -ErrorAction SilentlyContinue }

$apiEnv = @{
    DATABASE_URL          = $databaseUrl
    REDIS_URL             = $redisUrl
    PORT                  = "$ApiPort"
    APP_ORIGIN            = "https://qsystem.sso.local"
    NODE_ENV              = "development"
    JWT_SECRET            = "qsystem-pilot-dev-jwt-secret-min-32-chars-ok"
    TRUST_PROXY           = "true"
    OIDC_ISSUER           = "https://login.sso.local/realms/$TenantSlug"
    OIDC_DISCOVERY_ISSUER = "http://127.0.0.1:8080/realms/$TenantSlug"
    OIDC_CLIENT_ID        = $OidcClientId
    OIDC_CLIENT_SECRET    = $OidcClientSecret
    OIDC_REDIRECT_URI     = "https://qsystem.sso.local/api/v1/auth/sso/callback"
    SSO_TENANT_SLUG       = $TenantSlug
    SSO_APP_ID            = $SsoAppId
    SSO_RABBITMQ_URL      = $RabbitMqUrl
    SSO_JIT_PROVISIONING  = "false"
}

$backupApiEnv = @{}
foreach ($k in $apiEnv.Keys) {
    $backupApiEnv[$k] = (Get-Item "Env:$k" -ErrorAction SilentlyContinue).Value
    Set-Item "Env:$k" $apiEnv[$k]
}

$proc = $null
try {
    $proc = Start-Process -FilePath "node" `
        -ArgumentList @("dist/main.js") `
        -WorkingDirectory $apiDir `
        -RedirectStandardOutput $stdoutLog `
        -RedirectStandardError $stderrLog `
        -PassThru `
        -WindowStyle Hidden
} finally {
    foreach ($k in $backupApiEnv.Keys) {
        if ($null -eq $backupApiEnv[$k]) {
            Remove-Item "Env:$k" -ErrorAction SilentlyContinue
        } else {
            Set-Item "Env:$k" $backupApiEnv[$k]
        }
    }
}

if ($PidFile) {
    Set-Content -Path $PidFile -Value "$($proc.Id)" -Encoding ASCII
}

# 5. Wait for QSystem API /health/live = 200
$healthy = $false
for ($i = 0; $i -lt 40; $i++) {
    if ($proc.HasExited) {
        $errTail = if (Test-Path $stderrLog) { Get-Content $stderrLog -Raw } else { "" }
        $outTail = if (Test-Path $stdoutLog) { Get-Content $stdoutLog -Raw } else { "" }
        throw "QSystem API process exited prematurely (exit=$($proc.ExitCode)).`nSTDOUT:`n$outTail`nSTDERR:`n$errTail"
    }
    if (Test-QSystemHealth) {
        $healthy = $true
        break
    }
    Start-Sleep -Milliseconds 750
}

if (-not $healthy) {
    try { Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue } catch {}
    $errTail = if (Test-Path $stderrLog) { Get-Content $stderrLog -Raw } else { "" }
    $outTail = if (Test-Path $stdoutLog) { Get-Content $stdoutLog -Raw } else { "" }
    throw "Timed out waiting for QSystem API at $healthUrl.`nSTDOUT:`n$outTail`nSTDERR:`n$errTail"
}

Write-Host "[OK] QSystem API is live (PID=$($proc.Id)) at $healthUrl (logs: $stdoutLog, $stderrLog)"
exit 0
