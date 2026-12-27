<#
.SYNOPSIS
    Starts the packaged iSM Timetables backend JAR locally using credentials
    loaded from gitignored infrastructure/.env without printing any secrets.
#>
[CmdletBinding()]
param(
    [string]$EnvFile = (Join-Path $PSScriptRoot '.env'),
    [string]$JarPath = (Join-Path (Split-Path $PSScriptRoot -Parent) 'backend\target\ism-timetables-backend-0.1.0-SNAPSHOT.jar')
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if (-not (Test-Path $EnvFile)) {
    throw "Missing local env file: $EnvFile (copy infrastructure/.env.example to infrastructure/.env and set random passwords)."
}

if (-not (Test-Path $JarPath)) {
    throw "Packaged JAR not found: $JarPath (run backend\mvnw.cmd -B verify first)."
}

# Load infrastructure/.env into THIS process only (never printed)
Get-Content -Path $EnvFile | ForEach-Object {
    $line = $_.Trim()
    if ([string]::IsNullOrWhiteSpace($line) -or $line.StartsWith('#')) {
        return
    }
    $eqIndex = $line.IndexOf('=')
    if ($eqIndex -lt 1) {
        return
    }
    $key = $line.Substring(0, $eqIndex).Trim()
    $val = $line.Substring($eqIndex + 1).Trim()
    [System.Environment]::SetEnvironmentVariable($key, $val, 'Process')
}

# Activate local Temurin Java 21 inside THIS process only (never alters global PATH/JAVA_HOME)
$Java21Home = Join-Path $env:LOCALAPPDATA 'Programs\Java\temurin-21'
if (-not (Test-Path (Join-Path $Java21Home 'bin\java.exe'))) {
    throw "Temurin 21 JDK not found at %LOCALAPPDATA%\Programs\Java\temurin-21."
}
$env:JAVA_HOME = $Java21Home
$env:Path = "$Java21Home\bin;$env:Path"

Write-Output "Starting iSM Timetables backend on port $($env:SERVER_PORT) (profile: $($env:SPRING_PROFILES_ACTIVE))..."
& (Join-Path $Java21Home 'bin\java.exe') -jar $JarPath
