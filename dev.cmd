@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0" || exit /b 1
set "TOOLS=%CD%\.local"
set "JAVA_HOME=%TOOLS%\jdk\jdk-21.0.13.1+2"
set "ANDROID_HOME=%TOOLS%\android-sdk"
set "ANDROID_SDK_ROOT=%ANDROID_HOME%"
set "ANDROID_SDK_HOME="
set "ANDROID_USER_HOME=%TOOLS%\android-user"
set "GRADLE_USER_HOME=%TOOLS%\gradle-home"
set "GRADLE_OPTS=%GRADLE_OPTS% -Djava.net.useSystemProxies=true"
set "PATH=%JAVA_HOME%\bin;%ANDROID_HOME%\platform-tools;%ANDROID_HOME%\cmdline-tools\latest\bin;%PATH%"

if not exist "%JAVA_HOME%\bin\javac.exe" goto :missing
if not exist "%ANDROID_HOME%\platforms\android-36\android.jar" goto :missing
if /i "%~1"=="studio" goto :studio
if /i "%~1"=="doctor" goto :doctor
if /i "%~1"=="verify" goto :verify
if /i "%~1"=="install" goto :install
if "%~1"=="" goto :studio
call "%~dp0gradlew.bat" %*
exit /b %errorlevel%

:studio
if not exist "%TOOLS%\android-studio\bin\studio64.exe" goto :missing
set "STUDIO_GRADLE_JDK=%JAVA_HOME%"
set "STUDIO_PROPERTIES=%TOOLS%\studio.properties"
start "" "%TOOLS%\android-studio\bin\studio64.exe" "%CD%"
exit /b %errorlevel%

:doctor
"%JAVA_HOME%\bin\java.exe" -version || exit /b 1
"%ANDROID_HOME%\platform-tools\adb.exe" version || exit /b 1
"%ANDROID_HOME%\build-tools\35.0.0\aapt2.exe" version || exit /b 1
if not exist "%TOOLS%\android-studio\bin\studio64.exe" goto :missing
echo Android Studio: %TOOLS%\android-studio
echo SDK: %ANDROID_HOME%
call "%~dp0gradlew.bat" --offline --version
exit /b %errorlevel%

:verify
call "%~dp0gradlew.bat" --offline :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
if errorlevel 1 exit /b 1
set "APK=%CD%\app\build\outputs\apk\debug\app-debug.apk"
"%ANDROID_HOME%\build-tools\35.0.0\aapt2.exe" dump permissions "%APK%" || exit /b 1
call "%ANDROID_HOME%\build-tools\35.0.0\apksigner.bat" verify --verbose "%APK%"
exit /b %errorlevel%

:install
call "%~dp0gradlew.bat" :app:installDebug
exit /b %errorlevel%

:missing
echo Project-local Android tools not found. See LOCAL-DEVELOPMENT.md.
exit /b 1
