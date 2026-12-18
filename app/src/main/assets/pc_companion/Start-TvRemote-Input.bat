@echo off
setlocal
title Deckora PC Companion Receiver
echo ====================================================
echo   Deckora PC Companion (Input, Media, Presenter)
echo ====================================================
echo.

set "PYCMD="
python --version >nul 2>nul
if not errorlevel 1 set "PYCMD=python"
if "%PYCMD%"=="" (
    py -3 --version >nul 2>nul
    if not errorlevel 1 set "PYCMD=py -3"
)
if "%PYCMD%"=="" (
    echo Python 3 is not installed or not on PATH.
    echo Download it from https://www.python.org/downloads/ and check "Add Python to PATH".
    echo.
    pause
    exit /b 1
)

if not exist "%~dp0pc_input_receiver.py" (
    echo Missing pc_input_receiver.py next to this launcher.
    echo Make sure you extracted ALL files from pc-companion.zip into a folder first.
    echo.
    pause
    exit /b 1
)

if not "%~1"=="" (
    %PYCMD% "%~dp0pc_input_receiver.py" %*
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
    %PYCMD% "%~dp0pc_input_receiver.py" --rotate-token --qr-gui
    goto :done
)
if errorlevel 3 (
    %PYCMD% "%~dp0pc_input_receiver.py" --tunnel auto --qr-gui
    goto :done
)
if errorlevel 2 (
    %PYCMD% "%~dp0pc_input_receiver.py" --qr-gui
    goto :done
)

%PYCMD% "%~dp0pc_input_receiver.py"

:done
echo.
pause
