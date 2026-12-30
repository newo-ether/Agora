[CmdletBinding(DefaultParameterSetName='Routines')]
param(
    [Parameter(ParameterSetName='Routines')][string]$ProposeRoutines,
    [Parameter(ParameterSetName='Surfaces')][string]$ProposeSurfaces,
    [Parameter(ParameterSetName='Test')][switch]$SelfTest
)
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    # Use the compiler already resolved for this checkout. No downloads or source rewriting.
    $homeDir = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $HOME '.gradle' }
    $cache = Join-Path $homeDir 'caches/modules-2/files-2.1'
    $version = (Select-String -Path 'gradle/libs.versions.toml' -Pattern '^kotlin = "([^"]+)"').Matches.Groups[1].Value
    $jars = foreach ($coordinate in @("org.jetbrains.kotlin/kotlin-compiler-embeddable/$version",
        "org.jetbrains.kotlin/kotlin-stdlib/$version", 'org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.10.2',
        'org.jetbrains/annotations/13.0')) {
        $files = @(Get-ChildItem (Join-Path $cache $coordinate) -Recurse -Filter '*.jar' |
            Where-Object Name -NotMatch 'sources|javadoc')
        if ($files.Count -ne 1) { throw "Expected one cached artifact for $coordinate after the Gradle build." }
        $files[0].FullName
    }
    $java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java' } else { 'java' }
    [string[]]$options = if ($SelfTest) { @('--self-test') }
        elseif ($ProposeRoutines) { @('--propose-routines', $ProposeRoutines) }
        elseif ($ProposeSurfaces) { @('--propose-surfaces', $ProposeSurfaces) }
        else { @() }
    & $java -cp ($jars -join [IO.Path]::PathSeparator) development/Architecture/CheckSurface.java @options
    if ($LASTEXITCODE) { throw 'Kotlin surface verification failed.' }
} finally { Pop-Location }
