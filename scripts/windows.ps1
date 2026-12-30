param([switch]$Console)
$ErrorActionPreference="Stop"
$root=Split-Path $PSScriptRoot
$compiler="$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
New-Item -ItemType Directory -Force "$root\out","$root\dist" | Out-Null
$version=(Get-Content "$root\VERSION" -Raw).Trim()
if($Console) { $target="exe"; $out="$root\out\Inspect.exe" }
else { $target="winexe"; $out="$root\dist\Pult-Windows-$version.exe" }
$files=(Get-ChildItem "$root\windows\*.cs").FullName
& $compiler /nologo /codepage:65001 /utf8output /optimize+ /platform:x64 /target:$target /out:$out /r:System.Windows.Forms.dll /r:System.Drawing.dll /r:System.Web.Extensions.dll /r:System.Security.dll /r:System.Management.dll /r:System.ServiceProcess.dll $files
if($LASTEXITCODE){throw "Ошибка компиляции"}
Write-Host $out
