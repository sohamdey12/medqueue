@echo off
setlocal
set "WRAPPER=%~dp0.mvn\wrapper\maven-wrapper.jar"
if not exist "%WRAPPER%" (
  powershell -NoProfile -Command "$ErrorActionPreference='Stop'; $url=((Get-Content -LiteralPath (Join-Path (Split-Path $env:WRAPPER) 'maven-wrapper.properties') | Select-String '^wrapperUrl=').Line -replace '^wrapperUrl=',''); $tmp=$env:WRAPPER+'.'+[guid]::NewGuid(); Invoke-WebRequest -UseBasicParsing $url -OutFile $tmp; Move-Item -LiteralPath $tmp -Destination $env:WRAPPER"
  if errorlevel 1 exit /b 1
)
java "-Dmaven.multiModuleProjectDirectory=%~dp0." -classpath "%WRAPPER%" org.apache.maven.wrapper.MavenWrapperMain -f "%~dp0pom.xml" %*
exit /b %errorlevel%
