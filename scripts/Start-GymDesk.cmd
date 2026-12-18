@echo off
setlocal
cd /d "%~dp0..\run" || exit /b 1
where java >nul 2>nul
if errorlevel 1 (
  echo Java 21 is required. Install a Java 21 JDK, then try again.
  pause
  exit /b 1
)
if not exist gymdesk.jar (
  echo gymdesk.jar not found. Extract the entire NadiOrbit-Windows ZIP first.
  pause
  exit /b 1
)
if not defined SERVER_PORT set SERVER_PORT=8082
echo Open http://127.0.0.1:%SERVER_PORT% after the app starts. Keep this window open.
java -jar gymdesk.jar --server.address=127.0.0.1 --server.port=%SERVER_PORT% --spring.web.resources.static-locations=file:./web/ --spring.config.additional-location=optional:file:./installation.properties
if errorlevel 1 pause
