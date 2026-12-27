[CmdletBinding()]
param([switch]$Lint, [switch]$TestApk, [switch]$Offline, [switch]$Release)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$variant = if ($Release) { 'Release' } else { 'Debug' }
$tasks = @(":app:assemble$variant")
if ($Lint) { $tasks += ":app:lint$variant" }
if ($TestApk) { $tasks += ':app:assembleDebugAndroidTest' }
if ($Offline) { $tasks += '--offline' }

Push-Location -LiteralPath $projectRoot
try {
    & .\gradlew.bat @tasks
    if ($LASTEXITCODE -ne 0) { throw "Gradle falhou (código $LASTEXITCODE)." }
    $name = $variant.ToLowerInvariant()
    Get-Item -LiteralPath "app/build/outputs/apk/$name/app-$name.apk"
} finally {
    Pop-Location
}
