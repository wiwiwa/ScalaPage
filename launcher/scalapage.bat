@echo off
rem scalapage launcher (Windows) — resolves scala-cli, exports env vars, runs the launcher project.
rem Mirrors the POSIX `scalapage` twin. Windows 10+ x86_64.
setlocal enableextensions enabledelayedexpansion

set "CACHE_DIR=%SCALAPAGE_CACHE%"
if "%CACHE_DIR%"=="" set "CACHE_DIR=%USERPROFILE%\.scalapage\cache"
set "LAUNCHER_DIR=%~dp0"
rem Strip trailing backslash
if "%LAUNCHER_DIR:~-1%"=="\" set "LAUNCHER_DIR=%LAUNCHER_DIR:~0,-1%"

rem 1. Explicit override wins
set "SCALA_CLI_BIN="
if defined SCALA_CLI (
    if exist "%SCALA_CLI%" (
        set "SCALA_CLI_BIN=%SCALA_CLI%"
        goto :run
    )
)

rem 2. Already on PATH
where scala-cli >nul 2>&1
if %errorlevel%==0 (
    set "SCALA_CLI_BIN=scala-cli"
    goto :run
)

rem 3. Previously downloaded into cache
if exist "%CACHE_DIR%\scala-cli.exe" (
    set "SCALA_CLI_BIN=%CACHE_DIR%\scala-cli.exe"
    goto :run
)

rem 4. Download scala-cli native launcher
set "SCALA_CLI_VERSION=latest"
set "ASSET=scala-cli-x86_64-pc-win32.zip"
set "URL=https://github.com/Virtuslab/scala-cli/releases/%SCALA_CLI_VERSION%/download/%ASSET%"

echo scalapage: downloading scala-cli (windows x86_64)...
if not exist "%CACHE_DIR%" mkdir "%CACHE_DIR%"

powershell -NoProfile -Command ^
  "$ErrorActionPreference='Stop';" ^
  "Invoke-WebRequest -Uri '%URL%' -OutFile '%CACHE_DIR%\%ASSET%';" ^
  "Expand-Archive -Path '%CACHE_DIR%\%ASSET%' -DestinationPath '%CACHE_DIR%' -Force;" ^
  "Remove-Item '%CACHE_DIR%\%ASSET%'"
if errorlevel 1 (
    echo scalapage: failed to download scala-cli 1>&2
    exit /b 3
)
set "SCALA_CLI_BIN=%CACHE_DIR%\scala-cli.exe"

:run
rem Export env vars the launcher JVM project needs
set "SCALA_CLI=%SCALA_CLI_BIN%"
set "SCALAPAGE_HOME=%LAUNCHER_DIR%\.."

rem Run the launcher JVM project, forwarding user args
"%SCALA_CLI_BIN%" run "%LAUNCHER_DIR%" -- %*
