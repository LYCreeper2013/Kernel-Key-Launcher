@echo off
chcp 65001 >nul
title Git 一键上传

cd /d "%~dp0"

echo ========================================
echo            Git 一键上传
echo ========================================
echo.

REM ---------- 1. 检查 Git ----------
where git >nul 2>nul
if %errorlevel% neq 0 (
    echo [错误] 未找到 git，请检查安装或环境变量。
    pause
    exit /b 1
)

REM ---------- 2. 检查仓库 ----------
if not exist ".git" (
    echo [错误] 当前目录不是 Git 仓库：%cd%
    pause
    exit /b 1
)

REM ---------- 3. 暂存 ----------
echo [1/3] git add -A
git add -A
if %errorlevel% neq 0 (
    echo [错误] git add 失败。
    pause
    exit /b 1
)

REM ---------- 4. 判断是否有变更 ----------
git diff --cached --quiet
if %errorlevel%==0 (
    echo [2/3] 没有需要提交的更改。
    goto :PUSH
)

REM ---------- 5. 提交 ----------
set "MSG=%~1"
if "%MSG%"=="" set "MSG=更新于 %date% %time%"

echo [2/3] git commit -m "%MSG%"
git commit -m "%MSG%"
if %errorlevel% neq 0 (
    echo [错误] 提交失败。
    pause
    exit /b 1
)

:PUSH

REM ---------- 6. 获取分支 ----------
set "BRANCH="
for /f "delims=" %%b in ('git rev-parse --abbrev-ref HEAD 2^>nul') do set "BRANCH=%%b"
if "%BRANCH%"=="" (
    echo [错误] 无法获取当前分支。
    pause
    exit /b 1
)

REM ---------- 7. 推送 ----------
echo [3/3] git push origin %BRANCH%
git push origin %BRANCH%
if %errorlevel% neq 0 (
    echo.
    echo [错误] 推送失败，请检查网络、权限或远程仓库设置。
    pause
    exit /b 1
)

echo.
echo ========================================
echo               上传完成！
echo ========================================
pause