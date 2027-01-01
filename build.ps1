# Compila el launcher y genera build\launcher.apk (sin Gradle: aapt2 + javac + d8 + apksigner).
# Detecta solo el Android SDK, las build-tools y la plataforma MAS NUEVAS instaladas, y un JDK. No hace falta Python.
#   .\build.ps1            -> build\launcher.apk           version clasica (target 25) para las cajas con Android 7
#   .\build.ps1 -Moderno   -> build-moderno\launcher.apk   mismo codigo con AndroidManifest-moderno.xml (target 34) para Android 9+
param([switch]$Moderno)
$ErrorActionPreference = "Continue"  # las herramientas escriben avisos por stderr; los codigos de salida se revisan abajo
$root = $PSScriptRoot
# Version del launcher (se ve en Personalizar launcher y con install.ps1 -SoloDetectar). Subir los DOS en cada version (ver docs\DESARROLLO.md).
$versionCode = 6
$versionName = "1.2.0"
$manifest = if ($Moderno) { "$root\AndroidManifest-moderno.xml" } else { "$root\AndroidManifest.xml" }
$target = if ($Moderno) { 34 } else { 25 }

# --- Android SDK (ANDROID_HOME, ANDROID_SDK_ROOT o la ruta por defecto de Android Studio) ---
$sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk") |
    Where-Object { $_ -and (Test-Path "$_\build-tools") } | Select-Object -First 1
if (-not $sdk) { throw "No encuentro el Android SDK. Instala Android Studio (o las command-line tools) o define ANDROID_HOME. Hacen falta build-tools y una plataforma (platforms/android-NN)." }

# build-tools: la version mas nueva que tenga aapt2
$bt = Get-ChildItem "$sdk\build-tools" -Directory |
    Where-Object { Test-Path "$($_.FullName)\aapt2.exe" } |
    Sort-Object { try { [version]($_.Name -replace '-.*$', '') } catch { [version]'0.0' } } -Descending |
    Select-Object -First 1 -ExpandProperty FullName
if (-not $bt) { throw "No hay build-tools con aapt2 en $sdk\build-tools. Instalalas desde el SDK Manager." }

# plataforma: el android.jar de la API mas alta instalada (el launcher apunta a SDK 25 pero compila contra cualquiera >= 25)
$jar = Get-ChildItem "$sdk\platforms" -Directory |
    Where-Object { (Test-Path "$($_.FullName)\android.jar") -and (($_.Name -replace '^android-', '') -as [double]) -ge 25 } |
    Sort-Object { [double]($_.Name -replace '^android-', '') } -Descending |
    Select-Object -First 1 | ForEach-Object { "$($_.FullName)\android.jar" }
if (-not $jar) { throw "No hay ninguna plataforma android-25 o mas nueva en $sdk\platforms. Instala una (por ejemplo Android 14, API 34)." }

# --- JDK (JAVA_HOME, ~\.jdks, PATH o el JBR de Android Studio) ---
$javac = $null
if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\javac.exe")) { $javac = "$env:JAVA_HOME\bin\javac.exe" }
if (-not $javac) { $javac = (Get-ChildItem "$env:USERPROFILE\.jdks\*\bin\javac.exe" -ErrorAction SilentlyContinue | Select-Object -First 1).FullName }
if (-not $javac) { $c = Get-Command javac -ErrorAction SilentlyContinue; if ($c) { $javac = $c.Source } }
if (-not $javac) { $javac = @("$env:ProgramFiles\Android\Android Studio\jbr\bin\javac.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1 }
if (-not $javac) { throw "No encuentro un JDK (javac). Instala un JDK 17 o 21 o define JAVA_HOME." }
$jdk = Split-Path $javac -Parent
$env:JAVA_HOME = Split-Path $jdk -Parent    # d8.bat y apksigner.bat lo necesitan

Write-Host "SDK: $sdk"
Write-Host "build-tools: $(Split-Path $bt -Leaf) · plataforma: $(Split-Path (Split-Path $jar -Parent) -Leaf) · JDK: $env:JAVA_HOME"

$out = if ($Moderno) { "$root\build-moderno" } else { "$root\build" }
Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory "$out\classes" | Out-Null

# unico recurso: la ficha del servicio de accesibilidad (res\), que Android exige en XML
& "$bt\aapt2.exe" compile --dir "$root\res" -o "$out\res.zip"
if ($LASTEXITCODE) { throw "aapt2 compile failed" }
& "$bt\aapt2.exe" link "$out\res.zip" --manifest $manifest -I $jar --min-sdk-version 25 --target-sdk-version $target --version-code $versionCode --version-name $versionName -o "$out\base.apk"
if ($LASTEXITCODE) { throw "aapt2 failed" }
& "$jdk\javac.exe" --release 8 -encoding UTF-8 -Xlint:-options -cp $jar -d "$out\classes" (Get-ChildItem "$root\src" -Recurse -Filter *.java).FullName
if ($LASTEXITCODE) { throw "javac failed" }
$classes = (Get-ChildItem "$out\classes" -Recurse -Filter *.class).FullName
& "$bt\d8.bat" --lib $jar --min-api 25 --output $out @classes
if ($LASTEXITCODE) { throw "d8 failed" }

# agrega classes.dex al APK (con .NET: no hace falta Python)
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$out\base.apk", 'Update')
try { [void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$out\classes.dex", 'classes.dex') }
finally { $zip.Dispose() }
& "$bt\zipalign.exe" -f 4 "$out\base.apk" "$out\aligned.apk"
if ($LASTEXITCODE) { throw "zipalign failed" }

# --- firma: la clave propia (keystore.properties + .jks, que NO se suben al repo). Sin ella, clave de debug: sirve para probar, pero
# ese APK no actualiza a los publicados (publicar.ps1 se niega a usarla).
$old = "$root\debug.keystore"; $lineage = "$root\jgx-launcher.lineage"; $props = "$root\keystore.properties"
if (Test-Path $props) {
    $kp = @{}; Get-Content $props | Where-Object { $_ -match '=' } | ForEach-Object { $k, $v = $_ -split '=', 2; $kp[$k.Trim()] = $v.Trim() }
    $firma = @('--ks', "$root\$($kp.storeFile)", '--ks-key-alias', $kp.keyAlias, '--ks-pass', 'env:JGX_KS_PASS')
    if ($Moderno -and (Test-Path $old) -and (Test-Path $lineage)) {
        # Android 9+ acepta el cambio de clave (firma v3 con "linaje"): se actualiza encima de un launcher firmado con la clave vieja
        $firma = @('--min-sdk-version', '28', '--rotation-min-sdk-version', '28', '--lineage', $lineage,
                   '--ks', $old, '--ks-pass', 'pass:android', '--next-signer') + $firma
    }
    $env:JGX_KS_PASS = $kp.storePassword
} else {
    Write-Host "AVISO: sin keystore.properties, firmo con la clave de debug (solo para pruebas)." -ForegroundColor Yellow
    if (-not (Test-Path $old)) {
        & "$jdk\keytool.exe" -genkeypair -keystore $old -storepass android -keypass android -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=JGX Launcher" | Out-Null
    }
    $firma = @('--ks', $old, '--ks-pass', 'pass:android')
}
& "$bt\apksigner.bat" sign @firma --out "$out\launcher.apk" "$out\aligned.apk"
$env:JGX_KS_PASS = $null
if ($LASTEXITCODE) { throw "apksigner failed" }
Write-Host "OK: $out\launcher.apk"
