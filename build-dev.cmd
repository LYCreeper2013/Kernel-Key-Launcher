@echo off
rem 不用 Maven、不用 IDEA 也能跑：编译到 target\classes 然后启动
setlocal
cd /d "%~dp0"
set CP=libs\*
if not exist "target\classes" mkdir "target\classes"
echo [1/2] 编译...
dir /s /b src\main\java\*.java > "%TEMP%\kkmcl-srcs.txt"
javac -encoding UTF-8 -nowarn -cp "%CP%" -d target\classes "@%TEMP%\kkmcl-srcs.txt"
if errorlevel 1 goto :fail
echo [2/2] 启动...
java -Dfile.encoding=UTF-8 -cp "target\classes;libs\*" cn.lycreeper.Launcher
goto :eof
:fail
echo 编译失败，请检查上面的报错
pause
