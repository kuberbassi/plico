param([switch]$Release)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$ndk = if ($env:ANDROID_NDK_HOME) { $env:ANDROID_NDK_HOME } else { Join-Path $sdk "ndk\27.2.12479018" }
$toolchain = Join-Path $ndk "toolchains\llvm\prebuilt\windows-x86_64\bin"
$env:ANDROID_HOME = $sdk
$profile = if ($Release) { "release" } else { "debug" }
$cargoArgs = @("build","-p","plico-core","--locked")
if ($Release) { $cargoArgs += "--release" }
Push-Location $root
try {
    foreach ($entry in @(@("aarch64-linux-android","arm64-v8a"),@("x86_64-linux-android","x86_64"))) {
        $target = $entry[0]
        $abi = $entry[1]
        $targetKey = $target.ToUpper().Replace("-","_")
        $clang = Join-Path $toolchain "$($target)26-clang.cmd"
        $archiver = Join-Path $toolchain "llvm-ar.exe"
        [Environment]::SetEnvironmentVariable("CARGO_TARGET_${targetKey}_LINKER",$clang,"Process")
        [Environment]::SetEnvironmentVariable("CARGO_TARGET_${targetKey}_RUSTFLAGS","-C link-arg=-Wl,-z,max-page-size=16384","Process")
        [Environment]::SetEnvironmentVariable("CC_$($target.Replace('-','_'))",$clang,"Process")
        [Environment]::SetEnvironmentVariable("AR_$($target.Replace('-','_'))",$archiver,"Process")
        & cargo @cargoArgs --target $target
        if ($LASTEXITCODE) { throw "Rust build failed: $target" }
        $destination = Join-Path $root "android\app\src\main\jniLibs\$abi"
        New-Item -ItemType Directory -Force $destination | Out-Null
        Copy-Item "target\$target\$profile\libplico_core.so" $destination -Force
        & (Join-Path $toolchain "llvm-strip.exe") --strip-unneeded (Join-Path $destination "libplico_core.so")
        if ($LASTEXITCODE) { throw "Native library stripping failed: $target" }
    }
    Push-Location android
    try {
        & .\gradlew.bat $(if ($Release) {"assembleRelease"} else {"assembleDebug"})
        if ($LASTEXITCODE) { throw "Android build failed" }
    } finally { Pop-Location }
} finally { Pop-Location }
