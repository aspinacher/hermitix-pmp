@echo off
rem hermitix-load build entry (Go). Locates go.exe, then delegates to tools/build.
rem usage: tools\build\build.cmd            (default = vet + compile CLI and tools)
rem        tools\build\build.cmd vet|build|tools|cross|gtk
rem        tools\build\build.cmd test [go test args...]
rem        tools\build\build.cmd java [gate|build|test|clean]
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
"%GOEXE%" run ./tools/build %*
set "RC=%ERRORLEVEL%"
popd
exit /b %RC%
