[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateNotNullOrEmpty()][string]$Device,
    [string]$AdbPath,
    # U, D, L e R são as setas. OK, B (Voltar), M (Menu) e HOLD (segurar OK) completam o controle.
    [Parameter(Mandatory)][ValidatePattern('^((U|D|L|R|OK|B|M|HOLD)(\s+|$))+$')][string]$Keys,
    [ValidateRange(300, 5000)][int]$PauseMs = 750
)

# Aperta as teclas na TV e mostra onde o foco parou depois de cada uma.
# Falha quando o foco se perde ou quando o item em foco não cabe inteiro na tela.
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'FireTv.ps1')
$adb = Find-Adb $AdbPath
$tv = Connect-FireTv $adb $Device
$codes = @{ U = 19; D = 20; L = 21; R = 22; OK = 23; B = 4; M = 82 }

& $adb -s $tv shell 'setprop log.tag.CineOSFocus DEBUG'
$front = & $adb -s $tv shell 'dumpsys window | grep mCurrentFocus'
if ("$front" -notmatch [regex]::Escape($package)) { throw 'Abra o CineOS na TV antes do teste.' }

$pause = ($PauseMs / 1000).ToString([Globalization.CultureInfo]::InvariantCulture)
$steps = foreach ($key in $Keys.Trim() -split '\s+') {
    $press = if ($key -eq 'HOLD') { 'input keyevent --longpress 23' } else { "input keyevent $($codes[$key])" }
    "log -t CineOSFocus '>$key'; $press; sleep $pause"
}
$trace = & $adb -s $tv shell ('logcat -c; ' + ($steps -join '; ') + '; logcat -d -v raw -s CineOSFocus') |
    Where-Object { $_ -and $_ -notmatch '^-+' }
& $adb -s $tv shell 'setprop log.tag.CineOSFocus INFO'
$trace
$problems = @($trace | Where-Object { $_ -match 'SEM FOCO|CORTADO' })
if ($problems) { throw "Foco com problema em $($problems.Count) passo(s)." }
