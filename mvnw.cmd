@ECHO OFF
SET MAVEN_HOME=%USERPROFILE%\.maven\apache-maven-3.9.14
SET PATH=%MAVEN_HOME%\bin;%PATH%
"%MAVEN_HOME%\bin\mvn.cmd" %*
