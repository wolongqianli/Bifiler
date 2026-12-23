@echo off
setlocal
rem 优先使用环境变量，未设置时回退到默认工具链路径
if "%JAVA_HOME%"=="" if exist "C:\AndroidToolchain\jdk17" set "JAVA_HOME=C:\AndroidToolchain\jdk17"
if "%ANDROID_HOME%"=="" if exist "C:\AndroidToolchain\sdk" set "ANDROID_HOME=C:\AndroidToolchain\sdk"
set "ANDROID_SDK_ROOT=%ANDROID_HOME%"
set "PATH=%JAVA_HOME%\bin;%PATH%"

set "GRADLE=gradle"
if exist "C:\AndroidToolchain\gradle\bin\gradle.bat" set "GRADLE=C:\AndroidToolchain\gradle\bin\gradle.bat"

call "%GRADLE%" -p "%~dp0" testDebugUnitTest assembleDebug --console=plain
if %ERRORLEVEL% NEQ 0 exit /b %ERRORLEVEL%
echo.
echo ============================================
echo APK built at: %~dp0app\build\outputs\apk\debug\app-debug.apk
echo ============================================
endlocal
