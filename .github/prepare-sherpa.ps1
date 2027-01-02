# Bootstrap the pinned source AAR for a native Windows Gradle invocation.
param([string]$Distribution = 'Arch')
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    & wsl.exe -d $Distribution --exec /bin/bash -lc @'
export ANDROID_HOME="$HOME/android-sdk"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
export CMAKE_POLICY_VERSION_MINIMUM=3.5
bash .github/fetch-sherpa-aar.sh
'@
    if ($LASTEXITCODE) { throw 'Shared Sherpa build failed.' }
} finally {
    Pop-Location
}
