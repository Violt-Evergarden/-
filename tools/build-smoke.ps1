#requires -Version 5.1
# Throwaway smoke test: proves JDK + Gradle + AGP + Android SDK can produce an APK on this machine.
# Nothing here is part of the product; it lives under E:\AndroidDev\smoke and can be deleted.
param([string]$Root = 'E:\AndroidDev', [string]$GradleVersion = '8.9', [string]$AgpVersion = '8.6.1')
$ErrorActionPreference = 'Stop'
$nl = [Environment]::NewLine
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Write-Text([string]$Path, [string]$Text) { [System.IO.File]::WriteAllText($Path, $Text, $utf8NoBom) }

$gdir = Join-Path $Root "gradle-$GradleVersion"
if (-not (Test-Path (Join-Path $gdir 'bin\gradle.bat'))) {
  $gz = Join-Path $env:TEMP "gradle-$GradleVersion-bin.zip"
  if (-not (Test-Path $gz)) { Write-Host 'downloading gradle...'; curl.exe -sL -m 900 -o $gz "https://services.gradle.org/distributions/gradle-$GradleVersion-bin.zip" }
  Write-Host ("gradle zip = {0} MB" -f [math]::Round((Get-Item $gz).Length/1MB,1))
  $un = Join-Path $Root 'gradle_unpack'
  New-Item -ItemType Directory -Force -Path $un | Out-Null
  Expand-Archive -LiteralPath $gz -DestinationPath $un -Force
  Move-Item -LiteralPath (Join-Path $un "gradle-$GradleVersion") -Destination $gdir
}

$proj = Join-Path $Root 'smoke'
$main = Join-Path $proj 'app\src\main'
New-Item -ItemType Directory -Force -Path $main | Out-Null

Write-Text (Join-Path $proj 'local.properties') ('sdk.dir=' + ($env:ANDROID_HOME -replace '\\','\\'))
Write-Text (Join-Path $proj 'settings.gradle') (@(
  'pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }'
  'dependencyResolutionManagement { repositories { google(); mavenCentral() } }'
  "rootProject.name = 'smoke'"
  "include ':app'"
) -join $nl)
Write-Text (Join-Path $proj 'gradle.properties') (@(
  'android.suppressUnsupportedCompileSdk=35'
  'org.gradle.jvmargs=-Xmx2g'
) -join $nl)
Write-Text (Join-Path $proj 'build.gradle') "plugins { id 'com.android.application' version '$AgpVersion' apply false }"
Write-Text (Join-Path $proj 'app\build.gradle') (@(
  "plugins { id 'com.android.application' }"
  'android {'
  "    namespace 'com.tm.smoke'"
  '    compileSdk 35'
  "    defaultConfig { applicationId 'com.tm.smoke'; minSdk 26; targetSdk 35; versionCode 1; versionName '1.0' }"
  '}'
) -join $nl)
Write-Text (Join-Path $main 'AndroidManifest.xml') (@(
  '<?xml version="1.0" encoding="utf-8"?>'
  '<manifest xmlns:android="http://schemas.android.com/apk/res/android">'
  '    <application android:label="smoke" />'
  '</manifest>'
) -join $nl)

Write-Host 'running gradle assembleDebug (first run downloads AGP + SDK bits)...'
$log = Join-Path $proj 'build.log'
$ErrorActionPreference = 'Continue'
& (Join-Path $gdir 'bin\gradle.bat') -p $proj assembleDebug --no-daemon --console=plain *> $log
$code = $LASTEXITCODE
Get-Content $log -Tail 30
Write-Host ("gradle exit=$code")

$apk = Join-Path $proj 'app\build\outputs\apk\debug\app-debug.apk'
if (Test-Path $apk) { Write-Host ("SMOKE OK: {0} KB" -f [math]::Round((Get-Item $apk).Length/1KB)) } else { Write-Host 'SMOKE FAILED: no apk' }
