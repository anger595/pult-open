param([switch]$Test)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$fso=New-Object -ComObject Scripting.FileSystemObject
$root=$fso.GetFolder($root).ShortPath
$jdk="$env:JAVA_HOME\bin"
$build="$env:ANDROID_HOME\build-tools\35.0.0"
$platform=$fso.GetFile("$env:ANDROID_HOME\platforms\android-35\android.jar").ShortPath
$version=(Get-Content "$root\VERSION" -Raw).Trim()
$android="$root\android"
$tmp="$root\out\android-"+[guid]::NewGuid().ToString('N').Substring(0,8)
New-Item -ItemType Directory -Force "$tmp\gen","$tmp\classes","$tmp\dex","$root\dist" | Out-Null
function Assert-PultExit { if($LASTEXITCODE){throw "Ошибка сборки Android ($LASTEXITCODE)"} }
if(!(Test-Path -LiteralPath $platform)){throw 'Нужны ANDROID_HOME и SDK 35'}
& "$build\aapt2.exe" compile --dir "$android\res" -o "$tmp\res.zip"
Assert-PultExit
& "$build\aapt2.exe" link -I $platform --manifest "$android\AndroidManifest.xml" --java "$tmp\gen" -o "$tmp\base.apk" "$tmp\res.zip"
Assert-PultExit
$src=(Get-ChildItem "$android\src","$tmp\gen" -Recurse -Filter "*.java").FullName
& "$jdk\javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$platform;$build\core-lambda-stubs.jar" -d "$tmp\classes" $src
Assert-PultExit
& "$jdk\jar.exe" cf "$tmp\classes.jar" -C "$tmp\classes" .
Assert-PultExit
& "$jdk\java.exe" -cp "$build\lib\d8.jar" com.android.tools.r8.D8 --min-api 30 --lib $platform --output "$tmp\dex" "$tmp\classes.jar"
Assert-PultExit
& "$jdk\jar.exe" uf "$tmp\base.apk" -C "$tmp\dex" classes.dex
Assert-PultExit
& "$build\zipalign.exe" -f -p 4 "$tmp\base.apk" "$tmp\aligned.apk"
Assert-PultExit
$signing="$env:LOCALAPPDATA\PultSigning"
New-Item -ItemType Directory -Force $signing | Out-Null
$pw="$signing\android.dpapi"
$keystore="$signing\android.p12"
if($Test) { $apk="$root\out\test.apk" }else{ $apk="$root\dist\Pult-Android-$version.apk" }
try {
    if(!(Test-Path -LiteralPath $pw)){
        if(Test-Path -LiteralPath $keystore){throw 'Нужен исходный пароль, создание нового отменено'}
        $bytes=New-Object byte[] 36
        [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
        $secret=ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force
        ConvertFrom-SecureString $secret | Set-Content -Encoding ascii -LiteralPath $pw
    }
    $sec=Get-Content -LiteralPath $pw | ConvertTo-SecureString
    $env:PULT_KEYPASS=[Net.NetworkCredential]::new('',$sec).Password
    if(!(Test-Path -LiteralPath $keystore)){
        & "$jdk\keytool.exe" -genkeypair -alias pult -keyalg RSA -keysize 3072 -validity 12000 -storetype PKCS12 -keystore $keystore -storepass:env PULT_KEYPASS -dname "CN=Pult Android"
        Assert-PultExit
    }
    & "$jdk\java.exe" -jar "$build\lib\apksigner.jar" sign --ks $keystore --ks-key-alias pult --ks-pass env:PULT_KEYPASS --v4-signing-enabled false --out $apk "$tmp\aligned.apk"
    Assert-PultExit
    & "$jdk\java.exe" -jar "$build\lib\apksigner.jar" verify --verbose --print-certs $apk
    Assert-PultExit
} finally {Remove-Item Env:\PULT_KEYPASS -ErrorAction SilentlyContinue}
Write-Host $apk
