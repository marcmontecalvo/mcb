param([switch]$UpdateLocks)
# Builds and checks mcb-core (pure logic, every unit's tests and coverage gate), then the two
# server mods: mcb-body (which ships the mcb-core classes in its jar) and mcb-lab.
$ErrorActionPreference = 'Stop'
# What the build sets is put back afterwards: a shared-runtime path left in the shell aims
# whatever runs next (a test run, say) at the real lab.
$before = @{}
foreach ($name in 'MCLAB_SHARED_RUNTIME', 'JAVA_HOME', 'GRADLE_USER_HOME') {
    $before[$name] = [Environment]::GetEnvironmentVariable($name)
}
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    # A linked worktree has no runtime/ of its own: its .git file points at the main
    # checkout, whose runtime holds the JDK, the gradle cache and the Carpet jar.
    $shared = Join-Path (Get-Location) 'runtime'
    if ($env:MCLAB_SHARED_RUNTIME) {
        $shared = $env:MCLAB_SHARED_RUNTIME
    } elseif (Test-Path -LiteralPath '.git' -PathType Leaf) {
        $gitdir = ((Get-Content -LiteralPath '.git' -Raw) -replace '^gitdir:\s*', '').Trim()
        $shared = Join-Path (Split-Path (Split-Path (Split-Path $gitdir -Parent) -Parent) -Parent) 'runtime'
    }
    $env:MCLAB_SHARED_RUNTIME = $shared
    $jdk = Get-ChildItem -LiteralPath (Join-Path $shared 'toolchains/jdk') -Directory | Select-Object -First 1
    if (-not $jdk) { throw 'Run setup first' }
    $env:JAVA_HOME = $jdk.FullName
    $env:GRADLE_USER_HOME = Join-Path $shared 'gradle-cache'
    foreach ($project in 'mcb-core', 'mcb-body', 'mcb-lab') {
        $gradle = Join-Path (Get-Location) "$project/gradlew.bat"
        if ($UpdateLocks) {
            & rtk proxy $gradle -p $project build --write-locks --write-verification-metadata sha256
        } else {
            & rtk proxy $gradle -p $project build
        }
        if ($LASTEXITCODE -ne 0) { throw "$project build failed" }
        # Gradle leaves a jar alone when only file times changed (a checkout), and mod-install compares times.
        if (Test-Path "$project/build/libs") {
            Get-ChildItem "$project/build/libs/*.jar" | ForEach-Object { $_.LastWriteTime = Get-Date }
        }
    }
} finally {
    Pop-Location
    foreach ($name in $before.Keys) { [Environment]::SetEnvironmentVariable($name, $before[$name]) }
}
