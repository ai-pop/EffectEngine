@echo off
rem EffectEngine Studio - запуск из исходников (нужен Python 3.11+ и PySide6)
cd /d %~dp0
python -m pip show PySide6 >nul 2>&1
if errorlevel 1 (
  echo [run_dev] ставлю PySide6...
  python -m pip install PySide6
)
python -m eestudio %*
