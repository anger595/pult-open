param([Parameter(Mandatory=$true)][string]$Repo,[Parameter(Mandatory=$true)][version]$Version,[switch]$Windows,[switch]$Server,[string]$Alias='vps')
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$current=[version](Get-Content "$root\VERSION" -Raw).Trim()
if($Version -le $current -or $Repo -notmatch '^[\w.-]+/[\w.-]+$'){throw 'Укажите репозиторий и новую версию'}
if($Windows -and (Test-Path "$env:LOCALAPPDATA\Pult\Pult.exe")){
    $installed=[version]((Get-Item "$env:LOCALAPPDATA\Pult\Pult.exe").VersionInfo.FileVersion)
    if([version]"$Version.0" -le $installed){throw 'Откат или повторная установка запрещены'}
}
$dest="$root\out\v$Version"
New-Item -ItemType Directory -Force $dest | Out-Null
& gh release download "v$Version" --repo $Repo --dir $dest --clobber
if($LASTEXITCODE){throw 'Загрузка прервана'}
& "$PSScriptRoot\verify.ps1" -Folder $dest -Version $Version
if($Windows){
    $process=Start-Process -FilePath "$dest\Pult-Windows-$Version.exe" -WindowStyle Hidden -ArgumentList '--update-local' -PassThru
    if(!$process.WaitForExit(35000) -or $process.ExitCode){throw 'Ошибка обновления агента'}
}
if($Server){
    $remote=ssh $Alias 'cd ~/.local/share/pult/app && python3 -EBs -c "import core;print(core.VERSION)"'
    if($LASTEXITCODE -or $Version -le [version]$remote){throw 'Проверьте версию сервера'}
    $bundle="Pult-Server-$Version.tar.gz"
    & scp "$dest\$bundle" "$Alias`:.local/share/pult/$bundle"
    if($LASTEXITCODE){throw 'Передача прервана'}
    & ssh $Alias "cd ~/.local/share/pult && mkdir -p update-$Version && tar -xzf $bundle -C update-$Version && bash update-$Version/server/install.sh"
    if($LASTEXITCODE){throw 'Проверьте состояние службы'}
}
Write-Host "Проверенный APK  $dest\Pult-Android-$Version.apk"
