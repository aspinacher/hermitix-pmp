@echo off
rem hermitix-seed one-shot launcher: forwards to tools/bin/hx.exe (see tools/README.md).
rem In PowerShell use .\hx explicitly (Mercurial's hx may shadow a bare  hx on PATH).
"%~dp0tools\bin\hx.exe" %*
