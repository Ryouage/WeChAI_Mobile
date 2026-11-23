@echo off
rem Build WeChatAI debug APK with local toolchain (JDK17 + Android SDK)
setlocal
set "ROOT=%~dp0.."
set "JAVA_HOME=%ROOT%\toolchain\jdk17"
if not exist "%JAVA_HOME%\bin\java.exe" (
  set "JAVA_HOME=C:\Program Files\HBuilderX.4.76.2025082103\HBuilderX\plugins\amazon-corretto"
)
set "ANDROID_HOME=%ROOT%\toolchain\android-sdk"
set "ANDROID_SDK_ROOT=%ANDROID_HOME%"
cd /d "%ROOT%"
call gradlew.bat :app:assembleDebug %*
