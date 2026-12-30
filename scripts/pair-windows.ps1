param([string]$ServerAlias='vps',[string[]]$Repositories=@())
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$version=(Get-Content "$root\VERSION" -Raw).Trim()
$exe="$root\dist\Pult-Windows-$version.exe"
if(!(Test-Path -LiteralPath $exe)){throw "Сначала соберите агент"}
$endpoint=ssh $ServerAlias '~/.local/bin/pult endpoint'
if($LASTEXITCODE -or $endpoint -notmatch '^https://[a-zA-Z0-9.-]+:6443$'){throw "Не удалось получить адрес"}
$code=ssh $ServerAlias '~/.local/bin/pult pair agent'
if($LASTEXITCODE -or $code -notmatch '^[A-Z2-7]{16}$'){throw "Нет кода"}
if($Repositories.Count){
    $gh=(Get-Command gh.exe).Source
    New-Item -ItemType Directory -Force "$env:LOCALAPPDATA\Pult" | Out-Null
    @{path=$gh;repos=$Repositories} | ConvertTo-Json | Set-Content -Encoding utf8 -LiteralPath "$env:LOCALAPPDATA\Pult\github.json"
}
$p=[Diagnostics.Process]::new()
$p.StartInfo=[Diagnostics.ProcessStartInfo]::new($exe,'--install-stdin')
$p.StartInfo.UseShellExecute=$false
$p.StartInfo.RedirectStandardInput=$true
$p.StartInfo.CreateNoWindow=$true
[void]$p.Start()
$p.StandardInput.WriteLine($endpoint)
$p.StandardInput.WriteLine($code)
$p.StandardInput.Close()
$p.WaitForExit()
if($p.ExitCode){throw 'Ошибка установки агента'}
Write-Host 'Пульт установлен'
