@echo off
title TvRemote PC Companion Receiver
echo ====================================================
echo   TvRemote PC Companion (Input, Media, Presenter)
echo ====================================================
echo.

where python >nul 2>nul
if errorlevel 1 (
    echo Python 3 is not installed.
    echo Download it from https://www.python.org/downloads/ (check "Add Python to PATH").
    pause
    exit /b 1
)

if not "%~1"=="" (
    python "%~dp0pc_input_receiver.py" %*
    pause
    exit /b %errorlevel%
)

echo Choose launch mode:
echo   [1] LAN + Terminal QR (Default)
echo   [2] LAN + GUI QR Popup Window
echo   [3] Cross-Network Auto-Tunnel (Cloudflared / UPnP) + GUI QR
echo   [4] Rotate Pairing Token + GUI QR
echo.
choice /c 1234 /n /d 1 /t 8 /m "Select [1-4] (auto-starts [1] in 8s): "

if errorlevel 4 (
    python "%~dp0pc_input_receiver.py" --rotate-token --qr-gui
    goto :done
)
if errorlevel 3 (
    python "%~dp0pc_input_receiver.py" --tunnel auto --qr-gui
    goto :done
)
if errorlevel 2 (
    python "%~dp0pc_input_receiver.py" --qr-gui
    goto :done
)

python "%~dp0pc_input_receiver.py"

:done
pause
