@echo off
rem hermitix-kit one-shot launcher: forwards to bin/hx.exe (see README.md).
rem In PowerShell use .\hx explicitly (Mercurial's hx may shadow a bare hx on PATH).
"%~dp0bin\hx.exe" %*
