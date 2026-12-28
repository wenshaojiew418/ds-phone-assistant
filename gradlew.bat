@rem Gradle wrapper
@echo off
set APP_HOME=%~dp0
if not defined GRADLE_USER_HOME set GRADLE_USER_HOME=%USERPROFILE%\.gradle
for /d %%D in ("%GRADLE_USER_HOME%\wrapper\dists\gradle-8.7-bin\*") do (
  if exist "%%D\gradle-8.7\bin\gradle.bat" (
    call "%%D\gradle-8.7\bin\gradle.bat" %*
    exit /b %ERRORLEVEL%
  )
)
if defined JAVA_HOME (
  set JAVACMD=%JAVA_HOME%\bin\java.exe
) else if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" (
  set JAVACMD=C:\Program Files\Android\Android Studio\jbr\bin\java.exe
) else (
  set JAVACMD=java.exe
)
if not defined ANDROID_HOME if exist "D:\Android\Sdk" set ANDROID_HOME=D:\Android\Sdk
"%JAVACMD%" -Xmx64m -Xms64m -classpath "%APP_HOME%gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain %*
