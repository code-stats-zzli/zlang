@echo off
chcp 65001 >nul
cd /d "%~dp0"
setlocal

if defined JAVA_HOME (
  set "JAVA=%JAVA_HOME%\bin\java.exe"
) else (
  set "JAVA=java.exe"
)
if exist "%JAVA%" for %%I in ("%JAVA%") do set "JAVA=%%~sI"

echo ============================================
echo   zlang-web - z main 默认入口（z 为主）
echo   JVM: %JAVA%
echo   URL: http://127.0.0.1:28080
echo   关闭「zlib-web」窗口即可停止服务
echo ============================================

start "zlib-web" "%JAVA%" -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8 -cp "..\zlang-core\target\z.jar" z.engine.Main src\main\z --stdlib --net --process --fs-root . --args "%JAVA%"

timeout /t 3 /nobreak >nul
start "" http://127.0.0.1:28080
