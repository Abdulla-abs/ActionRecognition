@echo off
setlocal
if defined WPSKY_ACTIONS_JAR (
  set "ACTION_TOOL_JAR=%WPSKY_ACTIONS_JAR%"
) else (
  set "ACTION_TOOL_JAR=%~dp0wpsky-actions.jar"
)
java -jar "%ACTION_TOOL_JAR%" %*
exit /b %errorlevel%
