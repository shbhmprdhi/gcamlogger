@echo off
cd /d "%~dp0"
where py >nul 2>&1
if %errorlevel% equ 0 (py -3 usb_bridge.py %*) else (python usb_bridge.py %*)
pause
