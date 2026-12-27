@echo off
cd /d "%~dp0"
call gradlew.bat build
echo.
echo Jar: build\libs\Privat-1.0.jar
pause
