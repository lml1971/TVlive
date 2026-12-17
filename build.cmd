@echo off
rem 茂哥影视本地构建脚本（Windows / Trae 直接调用）
rem 用法: build.cmd release / debug / --clean / --patch 126 / --no-install
rem 缓存自动使用 D:\maogetv-build；没有 D 盘时使用项目内 .build-cache
setlocal
set "ROOT=%~dp0"
where bash >nul 2>nul
if errorlevel 1 (
    echo [build] 未找到 bash，请先安装 Git for Windows（自带 Git Bash）。
    exit /b 1
)
bash "%ROOT%build.sh" %*
exit /b %errorlevel%
