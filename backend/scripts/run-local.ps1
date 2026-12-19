# Builds and launches the FOG MODE local backend + static frontend server on http://127.0.0.1:8080
param(
    [int]$Port = 8080,
    [string]$JavaHome = "C:\Program Files\Java\jdk-21.0.12"
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
& (Join-Path $PSScriptRoot "build.ps1") -JavaHome $JavaHome

$Java = Join-Path $JavaHome "bin\java.exe"
if (-not (Test-Path $Java)) { $Java = "java" }

$env:FOG_MODE_PORT = "$Port"
$env:FOG_MODE_DATA_DIR = Join-Path $ProjectRoot "backend\data"
$env:FOG_MODE_FRONTEND_DIR = Join-Path $ProjectRoot "frontend"

$ClassesDir = Join-Path $ProjectRoot "backend\build\classes"
Write-Host "Starting FOG MODE server at http://127.0.0.1:$Port ..." -ForegroundColor Cyan
& $Java -cp $ClassesDir com.fogmode.server.FogModeMain
