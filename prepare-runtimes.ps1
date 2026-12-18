$ErrorActionPreference = 'Stop'
$root = Join-Path $PSScriptRoot 'tools\runtimes'
New-Item -ItemType Directory -Path $root -Force | Out-Null
foreach ($version in 8,17,21) {
    $target = Join-Path $root $version
    if (Test-Path -LiteralPath $target) { continue }
    $assets = Invoke-RestMethod "https://api.adoptium.net/v3/assets/latest/$version/hotspot?architecture=x64&image_type=jre&os=windows&vendor=eclipse"
    $package = $assets[0].binary.package
    $zip = Join-Path $root $package.name
    if (!(Test-Path $zip)) {
        Invoke-WebRequest -Uri $package.link -OutFile "$zip.part" -TimeoutSec 300
        if ((Get-FileHash "$zip.part" -Algorithm SHA256).Hash -ne $package.checksum) { throw "Checksum mismatch for Java $version" }
        Move-Item -LiteralPath "$zip.part" -Destination $zip
    }
    if ((Get-FileHash $zip -Algorithm SHA256).Hash -ne $package.checksum) { throw "Checksum mismatch for Java $version" }
    $stage = Join-Path $root ([guid]::NewGuid().ToString())
    Expand-Archive -LiteralPath $zip -DestinationPath $stage
    $jdk = @(Get-ChildItem -LiteralPath $stage -Directory)
    if ($jdk.Count -ne 1 -or !(Test-Path (Join-Path $jdk[0].FullName 'bin\java.exe'))) { throw "Unexpected JRE layout" }
    Move-Item -LiteralPath $jdk[0].FullName -Destination $target
    Remove-Item -LiteralPath $stage
    Write-Output "Verified and installed $($package.name)"
}
