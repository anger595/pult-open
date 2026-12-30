param([string]$Folder=(Join-Path (Split-Path $PSScriptRoot) 'dist'),[Parameter(Mandatory=$true)][version]$Version)
$ErrorActionPreference='Stop'
$manifest=Join-Path $Folder 'SHA256SUMS.txt'
$sig=Join-Path $Folder 'SHA256SUMS.sig'
$rsa=[Security.Cryptography.RSA]::Create()
$rsa.FromXmlString((Get-Content -Raw -LiteralPath "$PSScriptRoot\release-public.xml"))
$bytes=[IO.File]::ReadAllBytes($manifest)
$signature=[IO.File]::ReadAllBytes($sig)
if(!$rsa.VerifyData($bytes,$signature,[Security.Cryptography.HashAlgorithmName]::SHA256,[Security.Cryptography.RSASignaturePadding]::Pkcs1)){
  throw 'Недействительная подпись списка сборок'
}
$expected=@("Pult-Android-$Version.apk","Pult-Windows-$Version.exe","Pult-Server-$Version.tar.gz")
$lines=[Text.Encoding]::ASCII.GetString($bytes).Trim().Split([char]10)
if($lines.Count -ne $expected.Count){throw 'Неполный комплект'}
foreach($file in $expected) {
    $pattern='^([a-fA-F0-9]{64})  '+[regex]::Escape($file)+'$'
    $entry=@($lines | Where-Object {$_.Trim() -cmatch $pattern})
    if($entry.Count -ne 1){throw "Нет подписи версии $file"}
    $actual=(Get-FileHash -LiteralPath (Join-Path $Folder $file) -Algorithm SHA256).Hash
    if($actual -ne $entry[0].Substring(0,64)){throw "Нарушена целостность $file"}
    Write-Host "OK  $file"
}
