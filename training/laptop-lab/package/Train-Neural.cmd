@echo off
setlocal
cd /d "%~dp0"
set "PYTHONUTF8=1"
set "PYTHONNOUSERSITE=1"
set "PYTHONPATH="
set "PYTHONHOME="
set "PYTHONDONTWRITEBYTECODE=1"
set "PY=python"
python -I -c "import sys;sys.exit(0 if sys.version_info[:2]==(3,13) and sys.maxsize>2**32 else 1)" >nul 2>&1
if not errorlevel 1 goto setup
set "PY=py -3.13"
py -3.13 -I -c "import sys;sys.exit(0 if sys.maxsize>2**32 else 1)" >nul 2>&1
if not errorlevel 1 goto setup
echo This package needs 64-bit Python 3.13 for Windows, including pip and Tcl/Tk.
echo Install Python 3.13 from python.org and run this file again.
pause
exit /b 1
:setup
%PY% -I setup_local.py
if errorlevel 1 goto failed
".runtime\Scripts\python.exe" -B -u setup_neural.py
if errorlevel 1 goto failed
".neural\Scripts\python.exe" -B -u neural_train.py %*
if errorlevel 1 goto failed
echo.
echo Done.
pause
exit /b 0
:failed
echo.
echo The operation did not finish. Saved samples remain in Workspace.
pause
exit /b 1
