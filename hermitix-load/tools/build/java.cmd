@echo off
rem hermitix-load Java impl entry (Go), replaces tools/build/java.py.
rem usage: tools\build\java.cmd gate|build|test|clean
rem NOTE: keep this file ASCII-only - cmd parses it with the ANSI codepage.
setlocal
set "GOEXE="
for %%G in ("%LOCALAPPDATA%\Programs\go\bin\go.exe" "C:\Program Files\Go\bin\go.exe" "C:\Go\bin\go.exe") do (
  if exist %%~G (
    set "GOEXE=%%~G"
    goto :found
  )
)
if "%GOEXE%"=="" (
  echo !!! go.exe not found - add it to PATH or edit the candidate list here
  exit /b 1
)
:found
chcp 65001 >nul
pushd "%~dp0..\.."
"%GOEXE%" run ./tools/build java %*
set "RC=%ERRORLEVEL%"
popd
exit /b %RC%
