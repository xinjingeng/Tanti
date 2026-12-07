$ErrorActionPreference = "Stop"

$root = $PSScriptRoot
$toolchain = "C:\Users\xin\.android-toolchain"
$jdk = "$toolchain\jdk"
$sdk = "$toolchain\sdk"
$bt = "$sdk\build-tools\35.0.0"
$androidJar = "$sdk\platforms\android-35\android.jar"

$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$bt;$env:PATH"

$buildDir = "$root\build"
if (Test-Path $buildDir) { Remove-Item $buildDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$buildDir\res_flat", "$buildDir\gen", "$buildDir\obj", "$buildDir\dex", "$buildDir\out" | Out-Null

$mainDir = "$root\app\src\main"

Write-Output "[1/6] Compiling Android resources with aapt2..."
& "$bt\aapt2.exe" compile --dir "$mainDir\res" -o "$buildDir\res_flat\resources.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Output "[2/6] Linking resources and assets..."
& "$bt\aapt2.exe" link `
  -I $androidJar `
  --manifest "$mainDir\AndroidManifest.xml" `
  -A "$mainDir\assets" `
  --java "$buildDir\gen" `
  -o "$buildDir\out\app-unaligned.apk" `
  "$buildDir\res_flat\resources.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Output "[3/6] Compiling Java sources..."
$javaFiles = @(Get-ChildItem "$mainDir\java" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName })
$genFiles = @(Get-ChildItem "$buildDir\gen" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName })
& "$jdk\bin\javac.exe" `
  -encoding UTF-8 `
  --release 11 `
  -classpath $androidJar `
  -d "$buildDir\obj" `
  ($javaFiles + $genFiles)
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Output "[4/6] Converting bytecode to DEX with d8..."
$classFiles = @(Get-ChildItem "$buildDir\obj" -Recurse -Filter "*.class" | ForEach-Object { $_.FullName })
& "$bt\d8.bat" `
  --min-api 26 `
  --lib $androidJar `
  --output "$buildDir\dex" `
  $classFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Output "[5/6] Packaging classes.dex into APK and aligning..."
& "$jdk\bin\jar.exe" uf "$buildDir\out\app-unaligned.apk" -C "$buildDir\dex" classes.dex
if ($LASTEXITCODE -ne 0) { throw "jar uf failed" }

& "$bt\zipalign.exe" -f -p 4 "$buildDir\out\app-unaligned.apk" "$buildDir\out\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Output "[6/6] Signing APK..."
$keystore = "$root\fupan-release.jks"
if (-not (Test-Path $keystore)) {
  & "$jdk\bin\keytool.exe" -genkeypair `
    -keystore $keystore `
    -storepass fupan123456 `
    -keypass fupan123456 `
    -alias fupan `
    -keyalg RSA -keysize 2048 -validity 10000 `
    -dname "CN=FupanLadder, OU=App, O=Fupan, L=CN, S=CN, C=CN"
  if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

$finalApk = "$root\build\out\Tanti.apk"
& "$bt\apksigner.bat" sign `
  --ks $keystore `
  --ks-pass pass:fupan123456 `
  --ks-key-alias fupan `
  --key-pass pass:fupan123456 `
  --out $finalApk `
  "$buildDir\out\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

& "$bt\apksigner.bat" verify --verbose $finalApk | Select-Object -First 6
Write-Output "BUILD_SUCCESS: $finalApk ($([math]::Round((Get-Item $finalApk).Length / 1KB, 1)) KB)"
