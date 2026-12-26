@echo off
cd /d "%~dp0"
call gradlew.bat build
echo.
echo If BUILD SUCCESSFUL, your mod is in build\libs
pause
