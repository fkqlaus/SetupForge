param(
    [ValidatePattern('^[0-9]{1,5}(\.[0-9]{1,5}){2}$')]
    [string]$Version = '1.0.0'
)

$ErrorActionPreference = 'Stop'
$repository = Split-Path $PSScriptRoot
$jdk = Join-Path $repository 'tools\jdk'
$nsis = Join-Path $repository 'tools\nsis'
$compiler = Join-Path $nsis 'makensis.exe'
$launcherSource = Join-Path $PSScriptRoot 'SetupForge.nsi'
$distribution = Join-Path $repository 'dist'
$zipName = "SetupForge-Portable-$Version.zip"
$installerName = "SetupForge-Setup-$Version.exe"

foreach ($requirement in @("$jdk\bin\jpackage.exe", $compiler)) {
    if (!(Test-Path -LiteralPath $requirement -PathType Leaf)) {
        throw "Required packaging tool is missing: $requirement"
    }
}
foreach ($javaVersion in 8, 17, 21) {
    if (!(Test-Path -LiteralPath "$repository\tools\runtimes\$javaVersion\bin\java.exe" -PathType Leaf)) {
        throw 'Run prepare-runtimes.ps1 to supply Java 8, 17 and 21.'
    }
}
foreach ($artifact in $zipName, $installerName) {
    if (Test-Path -LiteralPath (Join-Path $distribution $artifact)) {
        throw "Distribution file already exists: $artifact"
    }
}

Push-Location $repository
$previousJava = $env:JAVA_HOME
try {
    $env:JAVA_HOME = $jdk
    & .\gradlew.bat test jar
    if ($LASTEXITCODE -ne 0) { throw 'Gradle test or JAR build failed.' }
    & .\examples\build-demo.cmd
    if ($LASTEXITCODE -ne 0) { throw 'Pulse Demo compilation failed.' }

    $staging = Join-Path $repository ("build\release-" + [guid]::NewGuid().ToString('N'))
    $payload = Join-Path $staging 'SetupForge'
    New-Item -ItemType Directory -Path "$payload\build\libs","$payload\examples","$payload\tools\runtimes","$payload\tools\nsis" -Force | Out-Null
    Copy-Item -LiteralPath $jdk -Destination "$payload\tools\jdk" -Recurse
    foreach ($javaVersion in 8, 17, 21) {
        Copy-Item -LiteralPath "$repository\tools\runtimes\$javaVersion" -Destination "$payload\tools\runtimes\$javaVersion" -Recurse
    }
    foreach ($component in 'Bin','Contrib','Include','Plugins','Stubs','COPYING','makensis.exe','nsisconf.nsh') {
        Copy-Item -LiteralPath (Join-Path $nsis $component) -Destination "$payload\tools\nsis" -Recurse
    }
    Copy-Item -LiteralPath 'build\libs\SetupForge-Console.jar' -Destination "$payload\build\libs"
    Copy-Item -LiteralPath 'build\PulseDemo.jar' -Destination "$payload\build"
    Copy-Item -LiteralPath 'examples\PulseDemo.properties','examples\PulseDemo.java' -Destination "$payload\examples"

    # The launcher holds this file open for the app's lifetime.
    [IO.File]::WriteAllText("$payload\SetupForge.lock", '')

    & $compiler /V2 '/DLAUNCHER' "/DPAYLOAD=$payload" $launcherSource
    if ($LASTEXITCODE -ne 0) { throw 'Launcher compilation failed.' }

    $items = @(Get-ChildItem -LiteralPath $payload -Recurse -Force)
    $directories = $items | Where-Object PSIsContainer | Sort-Object { -$_.FullName.Length }
    $files = $items | Where-Object { !$_.PSIsContainer }
    # Escape NSIS variable prefixes in literal paths.
    $directoryIndex = 0
    $checks = foreach ($directory in $directories) {
        $relative = $directory.FullName.Substring($payload.Length).Replace('$', '$$')
        '    !insertmacro CheckDirectory "$INSTDIR{0}" dir_{1}' -f $relative, (++$directoryIndex)
    }
    $removal = @(
        foreach ($file in $files) {
            if ($file.Name -eq 'SetupForge.lock' -and $file.DirectoryName -eq $payload) { continue }
            $relative = $file.FullName.Substring($payload.Length).Replace('$', '$$')
            '    Delete "$INSTDIR{0}"' -f $relative
            '    IfFileExists "$INSTDIR{0}" 0 +2' -f $relative
            '    StrCpy $2 1'
        }
        foreach ($directory in $directories) {
            $relative = $directory.FullName.Substring($payload.Length).Replace('$', '$$')
            '    RMDir "$INSTDIR{0}"' -f $relative
        }
    )
    Set-Content -LiteralPath "$staging\check-dirs.nsh" -Value $checks -Encoding UTF8
    Set-Content -LiteralPath "$staging\remove-files.nsh" -Value $removal -Encoding UTF8

    & $compiler /V2 "/DVERSION=$Version" "/DPAYLOAD=$payload" "/DINSTALLER=$staging\$installerName" "/DCHECK_DIRS=$staging\check-dirs.nsh" "/DREMOVE_FILES=$staging\remove-files.nsh" $launcherSource
    if ($LASTEXITCODE -ne 0) { throw 'Installer compilation failed.' }

    & tar.exe -acf "$staging\$zipName" -C $staging SetupForge
    if ($LASTEXITCODE -ne 0) { throw 'Portable ZIP creation failed.' }
    New-Item -ItemType Directory -Path $distribution -Force | Out-Null
    foreach ($artifact in $zipName, $installerName) {
        Move-Item -LiteralPath (Join-Path $staging $artifact) -Destination (Join-Path $distribution $artifact)
    }
}
finally {
    $env:JAVA_HOME = $previousJava
    Pop-Location
}
