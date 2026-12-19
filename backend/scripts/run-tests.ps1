# Compiles FOG MODE + automated test suite and executes all 16 test scenarios.
param(
    [string]$JavaHome = "C:\Program Files\Java\jdk-21.0.12"
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
& (Join-Path $PSScriptRoot "build.ps1") -JavaHome $JavaHome

$Javac = Join-Path $JavaHome "bin\javac.exe"
$Java = Join-Path $JavaHome "bin\java.exe"
if (-not (Test-Path $Javac)) { $Javac = "javac" }
if (-not (Test-Path $Java)) { $Java = "java" }

$ClassesDir = Join-Path $ProjectRoot "backend\build\classes"
$TestClassesDir = Join-Path $ProjectRoot "backend\build\test-classes"
if (Test-Path $TestClassesDir) { Remove-Item $TestClassesDir -Recurse -Force }
New-Item -ItemType Directory -Path $TestClassesDir -Force | Out-Null

$TestFile = Join-Path $ProjectRoot "tests\FogModeTestSuite.java"
& $Javac --release 21 -encoding UTF-8 -cp $ClassesDir -d $TestClassesDir $TestFile
if ($LASTEXITCODE -ne 0) {
    throw "Test compilation failed with exit code $LASTEXITCODE"
}

Push-Location $ProjectRoot
try {
    & $Java -cp "$ClassesDir;$TestClassesDir" com.fogmode.tests.FogModeTestSuite
    if ($LASTEXITCODE -ne 0) {
        throw "One or more tests failed!"
    }
} finally {
    Pop-Location
}
