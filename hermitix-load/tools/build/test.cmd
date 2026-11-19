@echo off
rem hermitix-load test entry (Go), replaces tools/build/test.py.
rem usage: tools\build\test.cmd                  (default -cover ./...)
rem        tools\build\test.cmd ./internal/...   (specific packages)
rem        tools\build\test.cmd -run NAME        (passed through to go test)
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
"%GOEXE%" run ./tools/build test %*
set "RC=%ERRORLEVEL%"
popd
exit /b %RC%
