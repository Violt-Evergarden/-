#requires -Version 5.1
# One-time portable Android toolchain setup (no system installs, no admin).
# Usage: powershell -ExecutionPolicy Bypass -File tools\setup-toolchain.ps1
param(
  [string]$Root = 'E:\AndroidDev',
  [string]$CmdlineToolsBuild = '13114758'
)
$ErrorActionPreference = 'Stop'

New-Item -ItemType Directory -Force -Path $Root | Out-Null
Write-Host "root = $Root"

$jdkZip = Join-Path $env:TEMP 'jdk21.zip'
$cmdZip = Join-Path $env:TEMP 'cmdline-tools.zip'

if (-not (Test-Path $jdkZip) -or (Get-Item $jdkZip).Length -lt 100MB) {
  Write-Host 'downloading Temurin JDK 21 (windows x64)...'
  curl.exe -sL -m 900 -o $jdkZip 'https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jdk/hotspot/normal/eclipse'
}
Write-Host ("jdk zip  = {0} MB" -f [math]::Round((Get-Item $jdkZip).Length/1MB,1))

if (-not (Test-Path $cmdZip) -or (Get-Item $cmdZip).Length -lt 50MB) {
  Write-Host 'downloading Android cmdline-tools...'
  curl.exe -sL -m 900 -o $cmdZip ("https://dl.google.com/android/repository/commandlinetools-win-{0}_latest.zip" -f $CmdlineToolsBuild)
}
Write-Host ("cmd zip  = {0} MB" -f [math]::Round((Get-Item $cmdZip).Length/1MB,1))

$jdkDir = Get-ChildItem $Root -Directory -Filter 'jdk-*' -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $jdkDir) {
  Write-Host 'extracting jdk...'
  Expand-Archive -LiteralPath $jdkZip -DestinationPath $Root -Force
  $jdkDir = Get-ChildItem $Root -Directory -Filter 'jdk-*' | Select-Object -First 1
}
$javaHome = $jdkDir.FullName
Write-Host "JAVA_HOME = $javaHome"
& (Join-Path $javaHome 'bin\java.exe') -version

$sdk = Join-Path $Root 'sdk'
$clt = Join-Path $sdk 'cmdline-tools\latest'
$tmp = Join-Path $sdk 'cmdline-tools\_unpack'
if (-not (Test-Path (Join-Path $clt 'bin\sdkmanager.bat'))) {
  Write-Host 'extracting cmdline-tools...'
  New-Item -ItemType Directory -Force -Path $tmp | Out-Null
  Expand-Archive -LiteralPath $cmdZip -DestinationPath $tmp -Force
  Move-Item -LiteralPath (Join-Path $tmp 'cmdline-tools') -Destination $clt
}
Write-Host "ANDROID_SDK_ROOT = $sdk"
Get-ChildItem (Join-Path $clt 'bin') -Name

# persist for future shells (user scope only)
[Environment]::SetEnvironmentVariable('JAVA_HOME', $javaHome, 'User')
[Environment]::SetEnvironmentVariable('ANDROID_SDK_ROOT', $sdk, 'User')
[Environment]::SetEnvironmentVariable('ANDROID_HOME', $sdk, 'User')
$old = [Environment]::GetEnvironmentVariable('Path','User')
if ($old -notlike "*$javaHome\bin*") { [Environment]::SetEnvironmentVariable('Path', "$old;$javaHome\bin;$sdk\platform-tools;$clt\bin", 'User') }
Write-Host 'env vars set (User scope).'
