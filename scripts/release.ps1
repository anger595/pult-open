$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$version=(Get-Content "$root\VERSION" -Raw).Trim()
$dest="$root\dist"
if($version -notmatch '^\d+\.\d+\.\d+$'){throw 'Неверная версия'}
$signing="$env:LOCALAPPDATA\PultSigning"
$rsa=[Security.Cryptography.RSA]::Create()
$key="$signing\release.dpapi"
$secure=(Get-Content -LiteralPath $key | ConvertTo-SecureString)
$rsa.FromXmlString([Net.NetworkCredential]::new('',$secure).Password)
if($rsa.ToXmlString($false) -ne (Get-Content "$PSScriptRoot\release-public.xml" -Raw).Trim()){throw 'Ключ подписи не соответствует проекту'}
Push-Location $root
try {
    $safeFiles=(Get-ChildItem server -File | Where-Object { $_.Extension -in @('.py','.sh','.service') -or $_.Name -eq 'config.example.json' } | ForEach-Object {"server/"+$_.Name})
    & tar.exe -czf "$dest\Pult-Server-$version.tar.gz" $safeFiles VERSION README.md CHANGELOG.md
    if($LASTEXITCODE){throw 'Ошибка архива'}
    $entries=foreach($name in @("Pult-Android-$version.apk","Pult-Windows-$version.exe","Pult-Server-$version.tar.gz")){
        $hash=(Get-FileHash -LiteralPath "$dest\$name" -Algorithm SHA256).Hash.ToLowerInvariant()
        "$hash  $name"
    }
    $bytes=[Text.Encoding]::ASCII.GetBytes(($entries -join "`n")+"`n")
    $signature=$rsa.SignData($bytes,[Security.Cryptography.HashAlgorithmName]::SHA256,[Security.Cryptography.RSASignaturePadding]::Pkcs1)
    [IO.File]::WriteAllBytes("$dest\SHA256SUMS.txt",$bytes)
    [IO.File]::WriteAllBytes("$dest\SHA256SUMS.sig",$signature)
    & "$PSScriptRoot\verify.ps1" -Version $version
}finally{Pop-Location}
