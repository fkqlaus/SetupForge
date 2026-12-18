@echo off
setlocal
cd /d "%~dp0"
if exist "%CD%\tools\jdk\bin\jpackage.exe" set "JAVA_HOME=%CD%\tools\jdk"
if not exist "%JAVA_HOME%\bin\jpackage.exe" (
  echo Set JAVA_HOME to a JDK 21 installation.
  pause
  exit /b 1
)
if not defined MAKENSIS_EXE if exist "%CD%\tools\nsis\makensis.exe" set "MAKENSIS_EXE=%CD%\tools\nsis\makensis.exe"
if not exist "build\libs\SetupForge-Console.jar" (
  call gradlew.bat jar
  if errorlevel 1 (
    pause
    exit /b 1
  )
)
start "" "%JAVA_HOME%\bin\javaw.exe" -jar "build\libs\SetupForge-Console.jar"
