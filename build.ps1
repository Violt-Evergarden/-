#requires -Version 5.1
param([string]$Task = 'assembleDebug')
$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = 'E:\AndroidDev\jdk-21.0.12.1+1'
$env:ANDROID_HOME = 'E:\AndroidDev\sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
& 'E:\AndroidDev\gradle-8.9\bin\gradle.bat' -p $PSScriptRoot $Task --console=plain
exit $LASTEXITCODE
