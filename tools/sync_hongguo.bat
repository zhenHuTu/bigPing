@echo off
rem Double-click wrapper: sync hongguoTV upstream protocol fixes, release only when changed.
rem Same as running "bash tools/sync_hongguo.sh" in Git Bash.
setlocal

set BASH=
if exist "D:\Program Files\Git\usr\bin\bash.exe" set BASH=D:\Program Files\Git\usr\bin\bash.exe
if exist "C:\Program Files\Git\usr\bin\bash.exe" set BASH=C:\Program Files\Git\usr\bin\bash.exe
if exist "C:\Program Files (x86)\Git\usr\bin\bash.exe" set BASH=C:\Program Files (x86)\Git\usr\bin\bash.exe
if exist "%LOCALAPPDATA%\Programs\Git\usr\bin\bash.exe" set BASH=%LOCALAPPDATA%\Programs\Git\usr\bin\bash.exe

if not defined BASH (
    echo Git Bash not found. Install Git for Windows: https://git-scm.com/download/win
    pause
    exit /b 1
)

rem usr\bin\bash.exe launched directly skips the wrapper, so set up msys PATH ourselves
rem and run as a login shell (-l) so /etc/profile completes the environment.
for %%I in ("%BASH%") do set GIT_USR_BIN=%%~dpI
set PATH=%GIT_USR_BIN%;%GIT_USR_BIN%..\..\mingw64\bin;%PATH%

cd /d "%~dp0.."
"%BASH%" -l tools/sync_hongguo.sh %*

echo.
echo ============================
pause
