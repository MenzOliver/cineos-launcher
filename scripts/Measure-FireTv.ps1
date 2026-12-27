[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateNotNullOrEmpty()][string]$Device,
    [string]$AdbPath,
    [ValidateRange(1, 20)][int]$Samples = 5
)

# Abre o CineOS a partir das Configurações do Fire TV, primeiro com o processo parado e depois ainda ativo.
# Sair pelo Início da Amazon deixaria o Home on Fire reabrir o CineOS no meio de uma amostra.
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'FireTv.ps1')
$adb = Find-Adb $AdbPath
$tv = Connect-FireTv $adb $Device

function Invoke-Tv([string]$Command) { & $adb -s $tv shell $Command }

function Open-CineOS {
    $launch = Invoke-Tv "am start -W -n $activity"
    $total = $launch | Select-String '^TotalTime: (\d+)' | Select-Object -First 1
    $focus = Invoke-Tv 'dumpsys window' | Select-String 'mCurrentFocus=' | Select-Object -First 1
    if (-not $total -or $focus.Line -notmatch [regex]::Escape($package)) { return $null }
    [int]$total.Matches[0].Groups[1].Value
}

function Open-Settings {
    Invoke-Tv 'am start -W -a android.settings.DEVICE_INFO_SETTINGS' | Out-Null
    Start-Sleep -Milliseconds 1200
}

function Get-ProcessId { "$(Invoke-Tv "pidof $package")".Trim() }

function Format-Series([string]$Label, [int[]]$Values) {
    if (-not $Values) { return "${Label}: sem amostras válidas" }
    $sorted = @($Values | Sort-Object)
    $middle = [math]::Floor($sorted.Count / 2)
    $median = if ($sorted.Count % 2) { $sorted[$middle] } else { ($sorted[$middle - 1] + $sorted[$middle]) / 2 }
    "${Label}: mediana $median ms, faixa $($sorted[0])-$($sorted[-1]) ms, $($sorted.Count) amostras"
}

$cold = @()
$inventory = @()
$warm = @()
for ($sample = 1; $sample -le $Samples; $sample++) {
    Open-Settings
    Invoke-Tv "am force-stop $package" | Out-Null
    Start-Sleep -Milliseconds 800
    if (Get-ProcessId) { continue }
    $time = Open-CineOS
    if (-not $time) { continue }
    $cold += $time
    Start-Sleep -Seconds 3
    $log = Invoke-Tv "logcat -d -s CineOS:I --pid=$(Get-ProcessId)"
    $frame = $log | Select-String 'First inventory frame in (\d+) ms' | Select-Object -Last 1
    if ($frame) { $inventory += [int]$frame.Matches[0].Groups[1].Value }
    $before = Get-ProcessId
    Open-Settings
    $time = Open-CineOS
    if ($time -and $before -and (Get-ProcessId) -eq $before) { $warm += $time }
}

"Modelo: $("$(Invoke-Tv 'getprop ro.product.model')".Trim())"
$version = Invoke-Tv "dumpsys package $package" | Select-String 'versionName=|pkgFlags=' | Select-Object -First 2
$version | ForEach-Object { $_.Line.Trim() }
Format-Series 'Processo novo' $cold
Format-Series 'Primeiro quadro com o dock, desde a criação da tela' $inventory
Format-Series 'Retorno de Configurações' $warm
Invoke-Tv "dumpsys meminfo $package" | Select-String '^\s+TOTAL\s+\d+' | Select-Object -First 1 | ForEach-Object { "PSS (KiB): $($_.Line.Trim())" }
