@echo off
title AC Control
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0ac-control.ps1"
pause
