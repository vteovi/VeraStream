@echo off
rem Double-click entry for building the VeraStream Normal edition.
rem It switches to the "normal" branch first, then runs build-apk-normal.ps1
rem and keeps the window open at the end so errors stay readable.
setlocal
cd /d "%~dp0"

where git >nul 2>nul
if errorlevel 1 set "PATH=C:\Users\Administrator\Git\cmd;%PATH%"

set "BRANCH="
for /f "delims=" %%b in ('git rev-parse --abbrev-ref HEAD 2^>nul') do set "BRANCH=%%b"

if /i not "%BRANCH%"=="normal" (
    echo [git] current branch is "%BRANCH%", switching to normal ...
    git checkout normal
    if errorlevel 1 (
        echo [fail] cannot switch branch, please fix the working tree manually.
        pause
        exit /b 1
    )
)

powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-apk-normal.ps1" %*
set "CODE=%errorlevel%"

echo.
if "%CODE%"=="0" (echo [ok] build finished.) else (echo [fail] exit code %CODE%)
pause
exit /b %CODE%
