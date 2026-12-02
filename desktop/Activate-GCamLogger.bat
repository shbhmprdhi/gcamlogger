@echo off
setlocal
cd /d "%~dp0"
echo GCamLogger USB activation
where python >nul 2>&1
if errorlevel 1 (
  echo ERROR: python not found on PATH. Install Python 3 and enable Add Python to PATH.
  pause
  exit /b 1
)
python --version
if errorlevel 1 goto failed
if not exist "%~dp0usb_bridge.py" (
  echo ERROR: usb_bridge.py is missing. Extract the matching bridge ZIP first.
  pause
  exit /b 1
)
python -u "%~dp0usb_bridge.py" %*
if errorlevel 1 goto failed
pause
exit /b 0
:failed
echo.
echo Activation failed. Read the diagnostic messages above.
pause
exit /b 1
