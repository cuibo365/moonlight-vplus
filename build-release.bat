@echo off
setlocal
cd /d "%~dp0"

rem ==========================================================
rem  easyremote - release build (nonRoot flavor only)
rem  Output: app\build\outputs\apk\nonRoot\release\easyremote-nonRootRelease-VERSION.apk
rem  root flavor is not built here (maxSdk 25, Android 8.0 and older only)
rem
rem  release runs full R8 minification: about 4 minutes on a cold build.
rem  For day-to-day work use build-debug.bat instead.
rem ==========================================================

rem Gradle 9.4.1 launcher needs Java 17+; the default java on PATH is JDK 8.
set "JAVA_HOME=D:\tools\android-sdk\jdk-21.0.12"
if not exist "%JAVA_HOME%\bin\java.exe" (
    echo [ERROR] Java 21 not found: %JAVA_HOME%
    echo         Fix JAVA_HOME at the top of this script.
    goto :fail
)
set "PATH=%JAVA_HOME%\bin;%PATH%"

rem assembleNonRootRelease only pulls in nonRoot tasks; root is never built.
set "FLAVOR=nonRoot"
rem Gradle capitalizes the flavor in task names: nonRoot -> assembleNonRootRelease,
rem while the output folder stays lowercase: outputs\apk\nonRoot\release.
set "TASK_FLAVOR=NonRoot"
set "BT=release"

rem Version comes from defaultConfig so the file name follows version bumps.
set "VER=unknown"
for /f "tokens=2 delims= " %%v in ('findstr /i "versionName" app\build.gradle') do set "VER=%%v"
rem The token still carries the quotes around the value; strip them.
set "VER=%VER:"=%"

set "APK_DIR=app\build\outputs\apk\%FLAVOR%\%BT%"
set "APK_NAME=easyremote-%FLAVOR%Release-%VER%.apk"

rem ---- Signing: build.gradle reads these four env vars, or the APK stays unsigned ----
set "SIGN_MISSING="
if not defined KEYSTORE_PATH set "SIGN_MISSING=%SIGN_MISSING% KEYSTORE_PATH"
if not defined KEYSTORE_PASSWORD set "SIGN_MISSING=%SIGN_MISSING% KEYSTORE_PASSWORD"
if not defined KEY_ALIAS set "SIGN_MISSING=%SIGN_MISSING% KEY_ALIAS"
if not defined KEY_PASSWORD set "SIGN_MISSING=%SIGN_MISSING% KEY_PASSWORD"
if defined SIGN_MISSING (
    echo.
    echo [WARN] Missing signing env vars:%SIGN_MISSING%
    echo        hasSigningConfig in build.gradle will be false, so the APK stays unsigned
    echo        and adb install fails with INSTALL_PARSE_FAILED_NO_CERTIFICATES.
    echo        Set them in this window first:
    echo            set KEYSTORE_PATH=D:\dev\keystore\your.jks
    echo            set KEYSTORE_PASSWORD=store-password
    echo            set KEY_ALIAS=key-alias
    echo            set KEY_PASSWORD=key-password
    echo        Or sign the APK afterwards with apksigner from Android build-tools.
    echo.
)

echo.
echo === Building :app:assemble%TASK_FLAVOR%Release ===
echo.
call gradlew.bat :app:assemble%TASK_FLAVOR%Release --console=plain
if errorlevel 1 (
    echo.
    echo [FAILED] Build failed, see the error above.
    goto :fail
)

rem AGP names the output app-flavor-buildType.apk (with -unsigned when not signed);
rem take the newest apk and rename it.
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
