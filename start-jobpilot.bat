@echo off
rem JobPilot for Windows: double-click this file to start JobPilot.
rem It opens http://localhost:8080 in your browser when it's ready. Keep this window open while you use it;
rem close it (or press Ctrl+C) to stop JobPilot. Your data stays in the "data" folder next to this file.
setlocal
title JobPilot
cd /d "%~dp0"

where java >nul 2>nul
if errorlevel 1 goto nojava
set "JV="
for /f "tokens=3" %%v in ('java -version 2^>^&1 ^| findstr /i "version"') do set "JV=%%~v"
set "JMAJOR="
for /f "delims=." %%m in ("%JV%") do set "JMAJOR=%%m"
if not defined JMAJOR goto nojava
if %JMAJOR% LSS 21 goto oldjava

where ollama >nul 2>nul
if errorlevel 1 (
  echo.
  echo Note: Ollama is not installed, so resume and cover-letter tailoring won't work yet.
  echo       Install it from https://ollama.com/download, then run:  ollama pull llama3.2
  echo.
)

echo Starting JobPilot. The first start downloads what it needs and takes a few minutes...
echo Your browser opens http://localhost:8080 by itself when it's ready.
start "" /b powershell -NoProfile -WindowStyle Hidden -Command "for($i=0;$i -lt 900;$i++){try{(New-Object Net.Sockets.TcpClient('127.0.0.1',8080)).Close();Start-Process 'http://localhost:8080';break}catch{Start-Sleep -Seconds 2}}"
call mvnw.cmd -q spring-boot:run
echo.
echo JobPilot stopped.
pause
exit /b 0

:nojava
echo Java is not installed (or not on PATH). JobPilot needs Java 21 or newer.
echo Opening the download page: install "Temurin 21 JDK" and tick "Set JAVA_HOME" in the installer,
echo then double-click this file again.
start "" "https://adoptium.net/temurin/releases/?version=21&os=windows"
pause
exit /b 1

:oldjava
echo You have Java %JV%, but JobPilot needs Java 21 or newer.
echo Opening the download page: install "Temurin 21 JDK" and tick "Set JAVA_HOME", then try again.
start "" "https://adoptium.net/temurin/releases/?version=21&os=windows"
pause
exit /b 1
