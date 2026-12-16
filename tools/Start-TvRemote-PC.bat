@echo off
title TvRemote PC Companion
echo ============================================
echo   TvRemote PC Companion (Auto-Discovery)
echo ============================================
echo.
echo Make sure you tapped "Start webcam" or "Start Wi-Fi speaker"
echo in the TvRemote app (Tools tab) on the same Wi-Fi network.
echo.

where python >nul 2>nul
if errorlevel 1 (
    echo Python 3 is not installed.
    echo Download it from https://www.python.org/downloads/ (check "Add Python to PATH").
    pause
    exit /b 1
)

python -c "import pyaudiowpatch" >nul 2>nul
if errorlevel 1 (
    echo First-time setup: installing pyaudiowpatch for Windows audio loopback...
    python -m pip install --quiet pyaudiowpatch
    if errorlevel 1 (
        echo Could not install pyaudiowpatch automatically.
        pause
        exit /b 1
    )
    echo Setup complete!
    echo.
)

python "%~dp0pc_audio_sender.py" --open-webcam
pause
