@ECHO OFF
SETLOCAL

SET "APP_HOME=%~dp0"
SET "CLASSPATH=%APP_HOME%gradle\wrapper\gradle-wrapper.jar"

IF DEFINED JAVA_HOME (
  SET "JAVACMD=%JAVA_HOME%\bin\java.exe"
) ELSE (
  SET "JAVACMD=java.exe"
)

"%JAVACMD%" -Dorg.gradle.appname=gradlew -classpath "%CLASSPATH%" org.gradle.wrapper.GradleWrapperMain %*
IF ERRORLEVEL 1 GOTO fail

:end
ENDLOCAL
EXIT /B 0

:fail
ENDLOCAL
EXIT /B 1
