@echo off
setlocal
cd /d "%~dp0"

rem ==========================================================
rem  easyremote - debug build (nonRoot flavor only)
rem  Output: app\build\outputs\apk\nonRoot\debug\easyremote-nonRootDebug-VERSION.apk
rem  root flavor is not built here (maxSdk 25, Android 8.0 and older only)
rem ==========================================================

rem Gradle 9.4.1 launcher needs Java 17+; the default java on PATH is JDK 8.
set "JAVA_HOME=D:\tools\android-sdk\jdk-21.0.12"
if not exist "%JAVA_HOME%\bin\java.exe" (
    echo [ERROR] Java 21 not found: %JAVA_HOME%
    echo         Fix JAVA_HOME at the top of this script.
    goto :fail
)
set "PATH=%JAVA_HOME%\bin;%PATH%"

rem assembleNonRootDebug only pulls in nonRoot tasks; root is never built.
set "FLAVOR=nonRoot"
rem Gradle capitalizes the flavor in task names: nonRoot -> assembleNonRootDebug,
rem while the output folder stays lowercase: outputs\apk\nonRoot\debug.
set "TASK_FLAVOR=NonRoot"
set "BT=debug"

rem Version comes from defaultConfig so the file name follows version bumps.
set "VER=unknown"
for /f "tokens=2 delims= " %%v in ('findstr /i "versionName" app\build.gradle') do set "VER=%%v"
rem The token still carries the quotes around the value; strip them.
set "VER=%VER:"=%"

set "APK_DIR=app\build\outputs\apk\%FLAVOR%\%BT%"
set "APK_NAME=easyremote-%FLAVOR%Debug-%VER%.apk"

echo.
echo === Building :app:assemble%TASK_FLAVOR%Debug ===
echo.
call gradlew.bat :app:assemble%TASK_FLAVOR%Debug --console=plain
if errorlevel 1 (
    echo.
    echo [FAILED] Build failed, see the error above.
    goto :fail
)

rem AGP names the output app-flavor-buildType.apk; take the newest apk and rename it.
set "LATEST="
for /f "delims=" %%f in ('dir /b /a-d /o-d "%APK_DIR%\*.apk" 2^>nul') do if not defined LATEST set "LATEST=%%f"
if not defined LATEST (
    echo [WARN] No APK found in %APK_DIR%
    goto :fail
)
if /i not "%LATEST%"=="%APK_NAME%" (
    if exist "%APK_DIR%\%APK_NAME%" del /q "%APK_DIR%\%APK_NAME%"
    move /y "%APK_DIR%\%LATEST%" "%APK_DIR%\%APK_NAME%" >nul
)

echo.
echo === Output ===
echo %CD%\%APK_DIR%\%APK_NAME%
echo.
echo Install: adb install -r "%APK_DIR%\%APK_NAME%"

pause
exit /b 0

:fail
echo.
echo Build aborted.
pause
exit /b 1
