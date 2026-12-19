@echo off
cd /d "%~dp0"
py -3.11 --version >nul 2>&1 || (echo Install 64-bit Python 3.11 from python.org, then run this again. & pause & exit /b 1)
if not exist .venv py -3.11 -m venv .venv
.venv\Scripts\python -m pip install --upgrade pip || goto bad
.venv\Scripts\python -m pip install -r backend\install\windows.txt || goto bad
.venv\Scripts\python -m pip install --no-deps backend\install\chatterbox_tts-0.1.7-py3-none-any.whl || goto bad
where npm >nul 2>&1 && (cd frontend && call npm ci && call npm run build & cd ..)
echo. & echo Ready. Double-click start_windows.bat & pause & exit /b 0
:bad
echo. & echo Setup did not finish. Check the message above and your internet connection, then run it again. & pause & exit /b 1
