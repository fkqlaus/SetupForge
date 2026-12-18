[CmdletBinding()]
param(
    [ValidatePattern('^\d{1,5}(\.\d{1,5}){2}$')]
    [string]$Version = '1.0.0'
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$dist = Join-Path $root 'dist'
$installerName = "SetupForge-Setup-$Version.exe"
$installerPath = Join-Path $dist $installerName
$installerUrl = "https://github.com/fkqlaus/SetupForge/releases/download/v$Version/$installerName"
$sha256 = (Get-FileHash -LiteralPath $installerPath -Algorithm SHA256).Hash

$packageId = 'fkqlaus.SetupForge'
$manifestVersion = '1.12.0'
$wingetOutput = Join-Path $dist "winget/manifests/f/fkqlaus/SetupForge/$Version"
$chocoOutput = Join-Path $dist 'chocolatey'
$chocoSource = Join-Path $root "build/chocolatey/$Version"
$chocoTools = Join-Path $chocoSource 'tools'
New-Item -ItemType Directory -Force -Path $wingetOutput, $chocoOutput, $chocoTools | Out-Null

function Write-PackageMetadataFile {
    param([string]$Path, [string]$Contents)
    [System.IO.File]::WriteAllText($Path, $Contents + [Environment]::NewLine, [System.Text.UTF8Encoding]::new($false))
}

Write-PackageMetadataFile -Path (Join-Path $wingetOutput "$packageId.yaml") -Contents @"
# yaml-language-server: `$schema=https://aka.ms/winget-manifest.version.$manifestVersion.schema.json
PackageIdentifier: $packageId
PackageVersion: "$Version"
DefaultLocale: en-US
ManifestType: version
ManifestVersion: $manifestVersion
"@

Write-PackageMetadataFile -Path (Join-Path $wingetOutput "$packageId.installer.yaml") -Contents @"
# yaml-language-server: `$schema=https://aka.ms/winget-manifest.installer.$manifestVersion.schema.json
PackageIdentifier: $packageId
PackageVersion: "$Version"
InstallerType: nullsoft
Scope: user
InstallModes:
- interactive
- silent
InstallerSwitches:
  Silent: /S
  SilentWithProgress: /S
UpgradeBehavior: uninstallPrevious
AppsAndFeaturesEntries:
- DisplayName: SetupForge
  Publisher: fkqlaus
  ProductCode: SetupForge
Installers:
- Architecture: x64
  InstallerUrl: $installerUrl
  InstallerSha256: $sha256
ManifestType: installer
ManifestVersion: $manifestVersion
"@

Write-PackageMetadataFile -Path (Join-Path $wingetOutput "$packageId.locale.en-US.yaml") -Contents @"
# yaml-language-server: `$schema=https://aka.ms/winget-manifest.defaultLocale.$manifestVersion.schema.json
PackageIdentifier: $packageId
PackageVersion: "$Version"
PackageLocale: en-US
Publisher: fkqlaus
PublisherUrl: https://github.com/fkqlaus
PublisherSupportUrl: https://github.com/fkqlaus/SetupForge/issues
PackageName: SetupForge
PackageUrl: https://github.com/fkqlaus/SetupForge
License: Proprietary
ShortDescription: Build Windows installers from executable JARs and manage installed Java apps.
ReleaseNotesUrl: https://github.com/fkqlaus/SetupForge/releases/tag/v$Version
ManifestType: defaultLocale
ManifestVersion: $manifestVersion
"@

$nuspec = Join-Path $chocoSource 'setupforge.nuspec'
Write-PackageMetadataFile -Path $nuspec -Contents @"
<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://schemas.microsoft.com/packaging/2015/06/nuspec.xsd">
  <metadata>
    <id>setupforge</id>
    <version>$Version</version>
    <title>SetupForge</title>
    <authors>fkqlaus</authors>
    <projectUrl>https://github.com/fkqlaus/SetupForge</projectUrl>
    <projectSourceUrl>https://github.com/fkqlaus/SetupForge</projectSourceUrl>
    <bugTrackerUrl>https://github.com/fkqlaus/SetupForge/issues</bugTrackerUrl>
    <requireLicenseAcceptance>false</requireLicenseAcceptance>
    <summary>Build Windows installers from executable JARs.</summary>
    <description>SetupForge packages executable JARs with a private Java runtime and manages installed Java apps from a desktop window. The bundled installer targets x64 Windows and installs for the account running Chocolatey.</description>
    <releaseNotes>https://github.com/fkqlaus/SetupForge/releases/tag/v$Version</releaseNotes>
    <tags>java installer packaging nsis</tags>
  </metadata>
  <files>
    <file src="tools\chocolateyInstall.ps1" target="tools" />
    <file src="tools\chocolateyUninstall.ps1" target="tools" />
  </files>
</package>
"@

$chocoInstall = @'
$ErrorActionPreference = 'Stop'
$nativeArchitecture = $env:PROCESSOR_ARCHITEW6432
if (!$nativeArchitecture) { $nativeArchitecture = $env:PROCESSOR_ARCHITECTURE }
if ($nativeArchitecture -ne 'AMD64' -or $env:ChocolateyForceX86 -eq 'true') {
    throw 'SetupForge requires x64 Windows and cannot install with --forcex86.'
}

$packageArgs = @{
    PackageName = 'setupforge'
    FileType = 'exe'
    Url64bit = '__INSTALLER_URL__'
    Checksum64 = '__SHA256__'
    ChecksumType64 = 'sha256'
    SilentArgs = '/S'
    UseOnlyPackageSilentArguments = $true
    ValidExitCodes = @(0)
}
Install-ChocolateyPackage @packageArgs
'@
Write-PackageMetadataFile -Path (Join-Path $chocoTools 'chocolateyInstall.ps1') -Contents $chocoInstall.Replace('__INSTALLER_URL__', $installerUrl).Replace('__SHA256__', $sha256)

Write-PackageMetadataFile -Path (Join-Path $chocoTools 'chocolateyUninstall.ps1') -Contents @'
$ErrorActionPreference = 'Stop'
$registryKey = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\SetupForge'
$installRoot = Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'Programs\SetupForge'
$uninstaller = Join-Path $installRoot 'Uninstall.exe'

if (!(Test-Path -LiteralPath $registryKey)) { return }
$currentUser = [Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
if ($currentUser.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Remove SetupForge from Windows Settings first, then run choco uninstall again. An elevated process must not launch the per-user uninstaller.'
}
$entry = Get-ItemProperty -LiteralPath $registryKey
if ($entry.Publisher -ne 'fkqlaus' -or $entry.InstallLocation -ne $installRoot) {
    throw 'The installed SetupForge entry does not match the current-user package location.'
}
foreach ($path in (Split-Path -Parent $installRoot), $installRoot, $uninstaller) {
    if ((Get-Item -LiteralPath $path -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw 'The SetupForge uninstall path contains a symbolic link or junction.'
    }
}
Uninstall-ChocolateyPackage -PackageName 'setupforge' -FileType 'exe' -File $uninstaller -SilentArgs '/S' -ValidExitCodes @(0)
'@

& choco pack $nuspec --outputdirectory $chocoOutput
if ($LASTEXITCODE -ne 0) { throw 'Chocolatey package creation failed.' }
Write-Output "WinGet manifests: $wingetOutput"
Write-Output "Chocolatey package: $(Join-Path $chocoOutput "setupforge.$Version.nupkg")"
