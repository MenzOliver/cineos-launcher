# Usado pelos outros scripts. Encontra o adb e conecta à TV.
$package = 'io.github.menzoliver.cineos'
$activity = "$package/br.com.cineos.launcher.MainActivity"

function Find-Adb([string]$Path) {
    $command = Get-Command adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    $candidates = @(
        if ($Path) { $Path } else {
            if ($command) { $command.Source }
            if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe' }
            if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe' }
            if ($env:USERPROFILE) { Join-Path $env:USERPROFILE 'Downloads/platform-tools/adb.exe' }
        }
    )
    $found = $candidates | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
    if (-not $found) { throw 'adb não encontrado. Informe o caminho com -AdbPath.' }
    (Resolve-Path -LiteralPath $found).Path
}

# Devolve o endereço com a porta. Quem não informa a porta usa a 5555, que é a do Fire TV.
function Connect-FireTv([string]$Adb, [string]$Device) {
    $serial = if ($Device -match ':\d+$' -or $Device -like 'emulator-*') { $Device } else { "${Device}:5555" }
    if ($serial -notlike 'emulator-*') { & $Adb connect $serial | Out-Null }
    $state = & $Adb -s $serial get-state
    if ($LASTEXITCODE -ne 0 -or "$state".Trim() -ne 'device') {
        throw "Sem acesso à TV em $serial. Confira o IP, a rede e se a depuração ADB foi autorizada na tela da TV."
    }
    $serial
}
