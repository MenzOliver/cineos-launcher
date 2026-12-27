[CmdletBinding()]
param(
    # O IP da TV, que aparece em Configurações > Minha Fire TV > Sobre > Rede.
    [Parameter(Mandatory)][ValidateNotNullOrEmpty()][string]$Device,
    # Um APK baixado. Sem ele, o script usa o que foi compilado nesta pasta.
    [string]$Apk,
    [string]$AdbPath,
    [switch]$Start,
    [switch]$Build,
    [switch]$Lint,
    [switch]$Release
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'FireTv.ps1')
$projectRoot = Split-Path -Parent $PSScriptRoot
$variant = if ($Release) { 'release' } else { 'debug' }
if ($Build -or $Lint) { & (Join-Path $PSScriptRoot 'Build.ps1') -Lint:$Lint -Release:$Release }
if (-not $Apk) { $Apk = Join-Path $projectRoot "app/build/outputs/apk/$variant/app-$variant.apk" }
if (-not (Test-Path -LiteralPath $Apk -PathType Leaf)) { throw "APK ausente em $Apk. Baixe um ou use -Build." }

$adb = Find-Adb $AdbPath
$tv = Connect-FireTv $adb $Device
$api = [int]"$(& $adb -s $tv shell getprop ro.build.version.sdk)".Trim()
$model = "$(& $adb -s $tv shell getprop ro.product.model)".Trim()
if ($api -lt 28) { throw "A TV $model usa a API $api do Android. O CineOS precisa da 28, que é a do Fire OS 7." }

& $adb -s $tv install -r $Apk
if ($LASTEXITCODE -ne 0) {
    throw 'A instalação falhou. Se a mensagem falar em assinatura, o CineOS da TV veio de outra chave. Desinstalar resolve, mas apaga a biblioteca.'
}

if ($Release -or $PSBoundParameters.ContainsKey('Apk')) {
    # O Fire OS deixa para compilar depois o que vem de fora da loja. Compilar agora encurta as primeiras aberturas.
    $compiled = & $adb -s $tv shell cmd package compile -m speed -f $package
    if ($LASTEXITCODE -ne 0 -or "$compiled" -notmatch 'Success') { Write-Warning "Compilação antecipada não confirmada: $compiled" }
}

if ($Start) {
    $launch = & $adb -s $tv shell am start -W -n $activity
    $launch | Write-Output
    if ($LASTEXITCODE -ne 0 -or "$launch" -notmatch 'Status: ok') { throw 'Falha ao abrir o CineOS.' }
}
