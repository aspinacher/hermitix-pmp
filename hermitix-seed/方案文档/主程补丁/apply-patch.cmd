@echo off
rem Apply the DSH main-process patch. Requires DeepSeek Harness fully closed.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0apply-patch.ps1"
pause
