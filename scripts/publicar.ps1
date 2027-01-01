<#
Publica una versión nueva del launcher en GitHub Releases (jtapiaa22/launcher_TvBox).
El launcher busca ahí las actualizaciones: toma la última release, compara el tag (vX.Y.Z) con la versión instalada y baja
el APK de su variante.

Pasos para sacar una versión:
  1. Subí $versionCode y $versionName en build.ps1 (ej. 3 y "1.1.1").
  2. Escribí las novedades en docs/novedades/v1.1.1.md (se muestran en el launcher antes de actualizar).
  3. Commit + push de los cambios.
  4. .\scripts\publicar.ps1              (o -Simular para revisar sin publicar)

Necesita la variable de entorno GH_TK_LAUNCHER: token con acceso al repo launcher_TvBox y permiso "Contents: Read and write".
#>
param([switch]$Simular)

$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Repo = 'jtapiaa22/launcher_TvBox'
$Raiz = Split-Path -Parent $PSScriptRoot

function Fallar($msg) { Write-Host "ERROR: $msg" -ForegroundColor Red; exit 1 }

# --- versión desde build.ps1
$build = [IO.File]::ReadAllText((Join-Path $Raiz 'build.ps1'), [Text.Encoding]::UTF8)
$version = [regex]::Match($build, '(?m)^\$versionName = "([^"]+)"').Groups[1].Value
$code = [regex]::Match($build, '(?m)^\$versionCode = (\d+)').Groups[1].Value
if ($version -notmatch '^\d+\.\d+\.\d+$') { Fallar "versionName inválido en build.ps1: '$version'" }
$tag = "v$version"
Write-Host "Versión $version (versionCode $code)"

# --- novedades
$notasPath = Join-Path $Raiz "docs\novedades\$tag.md"
if (-not (Test-Path $notasPath)) { Fallar "Faltan las novedades: creá docs\novedades\$tag.md" }
$notas = [IO.File]::ReadAllText($notasPath, [Text.Encoding]::UTF8).Trim()

# --- firma: nunca publicar con la clave de debug ni sin el linaje (las cajas con la clave vieja no podrían actualizar)
foreach ($f in 'keystore.properties', 'jgx-launcher.jks', 'jgx-launcher.lineage', 'debug.keystore') {
    if (-not (Test-Path (Join-Path $Raiz $f))) { Fallar "Falta $f (está en tu copia de seguridad de las claves)." }
}

# --- token
$token = $env:GH_TK_LAUNCHER
if (-not $token) { $token = [Environment]::GetEnvironmentVariable('GH_TK_LAUNCHER', 'User') }  # consola abierta antes de crear la variable
if (-not $token -and -not $Simular) { Fallar 'Falta la variable de entorno GH_TK_LAUNCHER.' }
$headers = @{
    Accept                 = 'application/vnd.github+json'
    'X-GitHub-Api-Version' = '2022-11-28'
    'User-Agent'           = 'launcher-publicar'
}
if ($token) { $headers.Authorization = "Bearer $token" }

# --- lo que se publica tiene que ser lo que está en GitHub
if (-not $Simular) {
    Push-Location $Raiz
    $sucio = git status --porcelain; $local = git rev-parse HEAD
    Pop-Location
    $remoto = (Invoke-RestMethod -Headers $headers "https://api.github.com/repos/$Repo/commits/main").sha
    if ($sucio -or $local -ne $remoto) { Fallar 'Hay cambios sin commit o sin push.' }
}

# --- ¿ya existe esa release?
$existe = $true
try { Invoke-RestMethod -Headers $headers "https://api.github.com/repos/$Repo/releases/tags/$tag" | Out-Null }
catch {
    if (-not $_.Exception.Response -or [int]$_.Exception.Response.StatusCode -ne 404) { throw }
    $existe = $false
}
if ($existe) { Fallar "La release $tag ya existe. Subí versionName y versionCode antes de publicar." }

# --- compilar las dos variantes. Nombres fijos: releases/latest/download/<nombre> siempre apunta a la última
$apks = [ordered]@{ 'JGX-Launcher-moderno.apk' = 'build-moderno\launcher.apk'; 'JGX-Launcher-clasico.apk' = 'build\launcher.apk' }
$ErrorActionPreference = 'Continue'   # las herramientas de Android escriben avisos por stderr
& "$Raiz\build.ps1" -Moderno
& "$Raiz\build.ps1"
$ErrorActionPreference = 'Stop'
foreach ($n in $apks.Keys) {
    $f = Join-Path $Raiz $apks[$n]
    if (-not (Test-Path $f)) { Fallar "Falló la compilación de $n" }
    Write-Host "$n listo: $([math]::Round((Get-Item $f).Length / 1KB)) KB"
}

if ($Simular) {
    Write-Host "[Simulación] Se crearía la release $tag en $Repo con los dos APK y estas notas:" -ForegroundColor Yellow
    Write-Host $notas
    exit 0
}

# --- release en borrador, los dos APK y recién ahí se publica: ninguna caja ve una release a medio subir
$body = @{ tag_name = $tag; target_commitish = $local; name = "JGX Launcher $version"; body = $notas; draft = $true } | ConvertTo-Json
$rel = Invoke-RestMethod -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' `
    -Body ([Text.Encoding]::UTF8.GetBytes($body)) "https://api.github.com/repos/$Repo/releases"
foreach ($n in $apks.Keys) {
    $up = Invoke-RestMethod -Method Post -Headers $headers -ContentType 'application/vnd.android.package-archive' `
        -InFile (Join-Path $Raiz $apks[$n]) "https://uploads.github.com/repos/$Repo/releases/$($rel.id)/assets?name=$n"
    Write-Host "Subido: $($up.name)"
}
$pub = Invoke-RestMethod -Method Patch -Headers $headers -ContentType 'application/json' -Body '{"draft":false,"make_latest":"true"}' `
    "https://api.github.com/repos/$Repo/releases/$($rel.id)"
Write-Host "Publicada: $($pub.html_url)" -ForegroundColor Green
Write-Host 'En cada caja: Personalizar launcher > Buscar actualizaciones (GitHub puede tardar un par de minutos en mostrarla).'
