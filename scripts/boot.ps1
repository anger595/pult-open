param([switch]$Remove,[string]$ServerAlias='vps',[switch]$Elevated,[string]$Pending)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$version=(Get-Content "$root\VERSION" -Raw).Trim()
$source="$root\dist\Pult-Windows-$version.exe"
$name='PultObserver'
$target="$env:ProgramFiles\Pult Observer"
$exe="$target\PultBoot.exe"
if(!$Elevated){
    $childArgs="-NoProfile -File `"$PSCommandPath`" -Elevated"
    if($Remove){ $childArgs+=" -Remove" }
    else {
        $endpoint=ssh $ServerAlias '~/.local/bin/pult endpoint'
        if($LASTEXITCODE -or $endpoint -notmatch '^https://[a-zA-Z0-9.-]+:6443$'){throw 'Не удалось получить адрес'}
        $code=ssh $ServerAlias '~/.local/bin/pult pair observer'
        if($LASTEXITCODE -or $code -notmatch '^[A-Z2-7]{16}$'){throw 'Не удалось получить код'}
        $auth=Invoke-RestMethod -Uri "$endpoint/v1/pair" -Method Post -MaximumRedirection 0 -ContentType 'application/json' -Body (@{code=$code;role='observer';api=1}|ConvertTo-Json)
        $data=[Text.Encoding]::UTF8.GetBytes((@{url=$endpoint;id=$auth.id;key=$auth.key}|ConvertTo-Json -Compress))
        $Pending=Join-Path $env:LOCALAPPDATA ("Pult\observer-"+[guid]::NewGuid().ToString("N")+".bin")
        [IO.File]::WriteAllBytes($Pending,[Security.Cryptography.ProtectedData]::Protect($data,$null,[Security.Cryptography.DataProtectionScope]::LocalMachine))
        $childArgs+=" -Pending `"$Pending`""
    }
    try {
        $ps=(Get-Process -Id $PID).Path
        $proc=Start-Process -FilePath $ps -WindowStyle Hidden -Verb RunAs -ArgumentList $childArgs -PassThru
        if(!$proc.WaitForExit(90000) -or $proc.ExitCode -ne 0){throw 'Регистрация службы не завершена'}
    } finally {
        if(!$Remove -and $Pending -and (Test-Path -LiteralPath $Pending)){Remove-Item -LiteralPath $Pending}
    }
    if(!$Remove){Get-Service -Name $name}
    return
}
$identity=[Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
if(!$identity.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)){throw 'Запустите регистрацию с подтверждением UAC'}
if((Test-Path -LiteralPath $target) -and ((Get-Item -LiteralPath $target).Attributes -band [IO.FileAttributes]::ReparsePoint)){throw 'Неподходящий каталог'}
$service=Get-Service $name -ErrorAction SilentlyContinue
if($service){
    $configured=(Get-CimInstance Win32_Service -Filter "Name='PultObserver'").PathName
    if($configured -ne ('"'+$exe+'" --boot-observer')){throw 'Обнаружена другая служба'}
    Stop-Service -Name $name
}
if($Remove){
    if($service){& "$env:WINDIR\system32\sc.exe" delete $name}
    foreach($path in @($exe,"$target\observer.bin")){
        if(Test-Path -LiteralPath $path){Remove-Item -LiteralPath $path}
    }
    if((Test-Path -LiteralPath $target) -and !(Get-ChildItem -LiteralPath $target -Force)){Remove-Item -LiteralPath $target}
    return
}
New-Item -ItemType Directory -Force $target | Out-Null
& "$env:WINDIR\system32\icacls.exe" $target /inheritance:r /grant:r '*S-1-5-18:(OI)(CI)(F)' '*S-1-5-32-544:(OI)(CI)(F)' '*S-1-5-19:(OI)(CI)(RX)'
if($LASTEXITCODE){throw 'Не удалось ограничить доступ'}
Copy-Item -LiteralPath $source -Destination $exe -Force
[IO.File]::WriteAllBytes("$target\observer.bin",[IO.File]::ReadAllBytes($Pending))
if(!$service){
    & "$env:WINDIR\system32\sc.exe" create $name binPath= ('"'+$exe+'" --boot-observer') start= auto obj= 'NT AUTHORITY\LocalService' DisplayName= 'Pult - Boot telemetry'
    if($LASTEXITCODE){throw 'Не удалось добавить службу'}
}
& "$env:WINDIR\system32\sc.exe" failure $name reset= 86400 actions= restart/60000/restart/90000/restart/120000
Start-Service -Name $name
