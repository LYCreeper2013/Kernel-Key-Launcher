@echo off
rem 已经编译过（target\classes 存在）就直接跑
setlocal
cd /d "%~dp0"
if not exist "target\classes\cn\lycreeper\Launcher.class" (
  echo 还没编译过，先跑 build-dev.cmd
  pause
  exit /b 1
)
java -Dfile.encoding=UTF-8 -cp "target\classes;libs\*" cn.lycreeper.Launcher
