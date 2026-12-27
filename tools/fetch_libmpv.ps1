param(
    [string]$ReleaseTag = "20261210",
    [string]$OutDir = "$PSScriptRoot\..\desktop\resources\windows-x64"
)

$ErrorActionPreference = "Stop"
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$dllOut = Join-Path $OutDir "libmpv-2.dll"
if (Test-Path $dllOut) {
    Write-Host "libmpv-2.dll already present at $dllOut"
    exit 0
}

$tmpDir = Join-Path $env:TEMP ("anashot-libmpv-" + [Guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null
try {
    Write-Host "Downloading official Windows x64 libmpv ($ReleaseTag) from shinchiro/mpv-winbuild-cmake..."
    gh release download $ReleaseTag -R shinchiro/mpv-winbuild-cmake --pattern "mpv-dev-x86_64-2*.7z" --dir $tmpDir
    $archive = Get-ChildItem $tmpDir -Filter "mpv-dev-x86_64-*.7z" | Select-Object -First 1
    if (-not $archive) { throw "Failed to locate downloaded mpv-dev archive" }
    $sevenZip = "C:\Program Files\7-Zip\7z.exe"
    if (-not (Test-Path $sevenZip)) { throw "7-Zip not found at $sevenZip" }
    & $sevenZip e $archive.FullName "-o$OutDir" "libmpv-2.dll" -y | Out-Null
    if (-not (Test-Path $dllOut)) { throw "libmpv-2.dll not found inside archive" }
    $sizeMb = [Math]::Round((Get-Item $dllOut).Length / 1MB, 1)
    Write-Host "Extracted libmpv-2.dll ($sizeMb MB) to $dllOut"
} finally {
    Remove-Item -Recurse -Force $tmpDir -ErrorAction SilentlyContinue
}
