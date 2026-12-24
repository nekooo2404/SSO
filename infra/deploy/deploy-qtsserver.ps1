[CmdletBinding()]
param(
    [ValidateSet("status", "ui", "services", "full")]
    [string]$Mode = "status",

    [string]$EnvFile = "",

    [switch]$BuildTheme,

    [switch]$SkipThemeUpload,

    [switch]$SkipPublicCheck,

    [switch]$DryRun
)

$ErrorActionPreference = "Stop"

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$PyScript = Join-Path $ScriptDir "deploy_via_jump.py"

$ArgsList = @($PyScript, "--mode", $Mode)
if ($EnvFile -ne "") {
    $ArgsList += @("--env-file", $EnvFile)
}
if ($BuildTheme) {
    $ArgsList += "--build-theme"
}
if ($SkipThemeUpload) {
    $ArgsList += "--skip-theme-upload"
}
if ($SkipPublicCheck) {
    $ArgsList += "--skip-public-check"
}
if ($DryRun) {
    $ArgsList += "--dry-run"
}

python @ArgsList
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}
