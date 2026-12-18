@echo off
cd /d "%~dp0"
if exist "%~dp0jdk\bin\javaw.exe" (
    set "JAVA_HOME=%~dp0jdk"
    set "PATH=%~dp0jdk\bin;%PATH%"
    start "" "%~dp0jdk\bin\javaw.exe" "%~dp0launcher\BlindfoldLauncher.java"
) else (
    start "" javaw.exe "%~dp0launcher\BlindfoldLauncher.java"
)
