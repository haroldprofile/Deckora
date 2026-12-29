@echo off
title Deckora Companion
cd /d "%~dp0"
where pythonw >nul 2>&1
if %ERRORLEVEL%==0 (
    start "" pythonw "%~dp0deckora_companion.py"
    exit /b 0
)
where python >nul 2>&1
if %ERRORLEVEL%==0 (
    python "%~dp0deckora_companion.py"
    exit /b 0
)
echo Python 3 was not found. Download portable DeckoraCompanion.exe from:
echo https://github.com/haroldprofile/Deckora/releases/latest
pause
