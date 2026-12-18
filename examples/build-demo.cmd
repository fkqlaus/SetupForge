@echo off
setlocal
cd /d "%~dp0.."
if not exist "build\demo" mkdir "build\demo"
"%JAVA_HOME%\bin\javac.exe" -encoding UTF-8 -d build\demo examples\PulseDemo.java || exit /b 1
"%JAVA_HOME%\bin\jar.exe" --create --file build\PulseDemo.jar --main-class PulseDemo -C build\demo PulseDemo.class
