@echo off
setlocal
cd /d "%~dp0"
title JobOS - Connect current browser
where node.exe >nul 2>&1
if errorlevel 1 (
  echo Node.js is required. Install it and reopen this launcher.
  pause
  exit /b 1
)
if not exist "dist\server.js" (
  echo Local browser worker is not built. Running npm ci and npm run build.
  call npm.cmd ci
  if errorlevel 1 goto failed
  call npm.cmd run build
  if errorlevel 1 goto failed
)
if not defined JOBOS_AGENT_SERVER set "JOBOS_AGENT_SERVER=http://127.0.0.1:5173"
set "JOBOS_AGENT_ALLOW_INSECURE_LOOPBACK=1"
if not "%~1"=="" set "JOBOS_AGENT_OWNER=%~1"
if not defined JOBOS_DESKTOP_BROWSER set "JOBOS_DESKTOP_BROWSER=chrome"
if not defined JOBOS_DESKTOP_CDP_URL set "JOBOS_DESKTOP_CDP_URL=auto"
echo Open JobOS Settings and copy the one-time device token.
echo Enable Chrome Remote Debugging at chrome://inspect/#remote-debugging.
echo Keep this window running; approve any browser connection prompt.
echo.
node desktop-agent.mjs
if errorlevel 1 goto failed
echo Agent stopped. Reopen this launcher to reconnect.
pause
exit /b 0
:failed
echo Agent could not start. Review the error above.
pause
exit /b 1
