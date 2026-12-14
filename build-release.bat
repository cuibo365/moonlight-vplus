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

rem ---- Signing: env vars win, otherwise app/build.gradle reads local.properties ----
rem Nothing has to be typed in this window: local.properties (gitignored, same folder
rem as this script) holds storeFile / keyAlias / storePassword. Set KEYSTORE_PATH and
rem friends only to override it, e.g. CI or a throwaway key.
set "PROP_FILE=%~dp0local.properties"
set "P_STOREFILE="
set "P_ALIAS="
set "P_STOREPASS="
if exist "%PROP_FILE%" for /f "usebackq tokens=1,* delims==" %%a in ("%PROP_FILE%") do (
    if /i "%%a"=="storeFile" set "P_STOREFILE=%%b"
    if /i "%%a"=="keyAlias" set "P_ALIAS=%%b"
    if /i "%%a"=="storePassword" set "P_STOREPASS=%%b"
)

rem Effective keystore path, mirroring the same "env first, then properties" order.
set "KS_PATH=%KEYSTORE_PATH%"
if not defined KS_PATH set "KS_PATH=%P_STOREFILE%"

set "SIGN_MISSING="
if not defined KS_PATH set "SIGN_MISSING=%SIGN_MISSING% storeFile"
if not defined KEYSTORE_PASSWORD if not defined P_STOREPASS set "SIGN_MISSING=%SIGN_MISSING% storePassword"
if not defined KEY_ALIAS if not defined P_ALIAS set "SIGN_MISSING=%SIGN_MISSING% keyAlias"
rem All of the above is not enough: hasSigningConfig also checks new File(path).exists(),
rem so a stale path still produces an unsigned apk. Catch it before the 4 minute build.
if not defined SIGN_MISSING if not exist "%KS_PATH%" set "SIGN_MISSING=%SIGN_MISSING% keystore-file-not-found"
if defined SIGN_MISSING (
    echo.
    echo [ERROR] Signing is not configured:%SIGN_MISSING%
    echo         build.gradle would skip signingConfig and produce an UNSIGNED apk.
    echo         An unsigned apk cannot be installed: the package installer reports
    echo         "packageInfo is null", adb says INSTALL_PARSE_FAILED_NO_CERTIFICATES.
    echo.
    echo         Fill storeFile / keyAlias / storePassword in local.properties next to
    echo         this script, or regenerate the keystore with keytool. Keep the .jks
    echo         and its password together and back both up: a new key means every
    echo         device has to be uninstalled before it can be upgraded.
    echo.
    goto :fail
)
echo Signing with: %KS_PATH%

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

rem Belt and braces: hasSigningConfig also requires the keystore FILE to exist, so a
rem wrong KEYSTORE_PATH still yields an -unsigned apk even with all four vars set.
rem AGP appends "-unsigned" to the output name in that case.
set "IS_UNSIGNED="
echo %LATEST% | findstr /i "unsigned" >nul
if not errorlevel 1 set "IS_UNSIGNED=1"
if defined IS_UNSIGNED (
    echo.
    echo [ERROR] Gradle produced an UNSIGNED apk: %LATEST%
    echo         Usually a wrong or missing KEYSTORE_PATH.
    echo         Check storeFile / keyAlias / storePassword in local.properties.
    echo         The file is left in place for inspection; it cannot be installed.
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
