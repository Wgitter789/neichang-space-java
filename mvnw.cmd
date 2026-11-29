@echo off
setlocal
if not defined JAVA_HOME for /d %%D in ("D:\DevTools\java\jdk-21*") do set "JAVA_HOME=%%~fD"
if not defined JAVA_HOME set "JAVA_HOME=C:\Program Files\Java\jdk-23"
call "D:\DevTools\maven\apache-maven-3.9.9\bin\mvn.cmd" "-Dmaven.repo.local=D:\DevCache\maven" %*
