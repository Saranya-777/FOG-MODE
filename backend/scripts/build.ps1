# Compiles FOG MODE pure Java 21 backend + 3 AI agents (no Maven required for local execution).
param(
    [string]$JavaHome = "C:\Program Files\Java\jdk-21.0.12"
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
$Javac = Join-Path $JavaHome "bin\javac.exe"
if (-not (Test-Path $Javac)) {
    $Javac = "javac"
}

$OutDir = Join-Path $ProjectRoot "backend\build\classes"
if (Test-Path $OutDir) { Remove-Item $OutDir -Recurse -Force }
New-Item -ItemType Directory -Path $OutDir -Force | Out-Null

$Sources = @()
$Sources += Get-ChildItem -Path (Join-Path $ProjectRoot "backend\src\main\java") -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
$Sources += Get-ChildItem -Path (Join-Path $ProjectRoot "agents\src\main\java") -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }

Write-Host "Compiling $($Sources.Count) Java 21 source files..." -ForegroundColor Cyan
$ArgFile = Join-Path $ProjectRoot "backend\build\sources.txt"
$Sources | ForEach-Object { '"' + ($_ -replace '\\', '/') + '"' } | Set-Content -Path $ArgFile -Encoding ASCII

& $Javac --release 21 -encoding UTF-8 -d $OutDir "@$ArgFile"
if ($LASTEXITCODE -ne 0) {
    throw "Java compilation failed with exit code $LASTEXITCODE"
}
Write-Host "Build succeeded -> $OutDir" -ForegroundColor Green
