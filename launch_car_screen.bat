@echo off
title Android Auto Desktop Head Unit
set PYTHONUNBUFFERED=1
cd /d "d:\PY\SamsungTV"
python -u start_android_auto.py
if %ERRORLEVEL% NEQ 0 (
    echo.
    echo [ERROR] Launcher ended with code %ERRORLEVEL%.
    pause
)
