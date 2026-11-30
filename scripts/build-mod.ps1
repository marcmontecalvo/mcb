param([switch]$UpdateLocks)
# Builds and checks mcb-core (pure logic, every unit's tests and coverage gate), then the two
# server mods: mcb-body (which ships the mcb-core classes in its jar) and mcb-lab.
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    $jdk = Get-ChildItem -LiteralPath 'runtime/toolchains/jdk' -Directory | Select-Object -First 1
    if (-not $jdk) { throw 'Run setup first' }
    $env:JAVA_HOME = $jdk.FullName
    $env:GRADLE_USER_HOME = Join-Path (Get-Location) 'runtime/gradle-cache'
    foreach ($project in 'mcb-core', 'mcb-body', 'mcb-lab') {
        $gradle = Join-Path (Get-Location) "$project/gradlew.bat"
        if ($UpdateLocks) {
            & rtk proxy $gradle -p $project build --write-locks --write-verification-metadata sha256
        } else {
            & rtk proxy $gradle -p $project build
        }
        if ($LASTEXITCODE -ne 0) { throw "$project build failed" }
    }
} finally { Pop-Location }
