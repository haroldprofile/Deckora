@echo off
title TvRemote PC Input Receiver
echo ============================================
echo   TvRemote PC Keyboard ^& Mouse Receiver
echo ============================================
echo.
echo Listening on TCP port 50007 and UDP auto-discovery port 50006.
echo In the TvRemote app, switch Connection mode to "Wi-Fi Input" and scan or enter this PC's IP.
echo.

where python >nul 2>nul
if errorlevel 1 (
    echo Python 3 is not installed.
    echo Download it from https://www.python.org/downloads/ (check "Add Python to PATH").
    pause
    exit /b 1
)

python "%~dp0pc_input_receiver.py" %*
pause
