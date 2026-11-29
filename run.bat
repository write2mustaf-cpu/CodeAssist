@echo off
rem CodeAssist desktop IDE - run from source on Windows.
rem
rem   run.bat            run the IDE (Gradle :ide-desktop:run)
rem   run.bat package    build the portable app image and print its path
rem   run.bat test       run the desktop test suite
rem
rem Needs a JDK 17+ (CI uses 25): set JAVA_HOME or have java on PATH. The Android build also needs
rem ANDROID_HOME with platform 36 and build-tools 36.0.0; running the desktop IDE does not.
setlocal EnableExtensions
cd /d "%~dp0"

if not defined JAVA_HOME (
    where java >nul 2>nul
    if errorlevel 1 (
        echo [CodeAssist] JAVA_HOME is not set and no "java" is on PATH.
        echo [CodeAssist] Install JDK 17 or newer and set JAVA_HOME, then run this file again.
        exit /b 1
    )
)

set "TASK=:ide-desktop:run"
if /i "%~1"=="package" set "TASK=:ide-desktop:createDistributable"
if /i "%~1"=="test" set "TASK=:ide-desktop:test"
if /i "%~1"=="package" shift
if /i "%~1"=="test" shift

call gradlew.bat %TASK% --console=plain
if errorlevel 1 (
    echo [CodeAssist] "%TASK%" failed with exit code %ERRORLEVEL%.
    exit /b %ERRORLEVEL%
)

if /i "%TASK%"==":ide-desktop:createDistributable" (
    echo [CodeAssist] Portable app: %~dp0app\ide-desktop\build\compose\binaries\main\app\CodeAssist\CodeAssist.exe
)
exit /b 0
