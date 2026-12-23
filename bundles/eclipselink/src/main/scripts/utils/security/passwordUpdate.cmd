@REM
@REM Copyright (c) 2023, 2026 Oracle and/or its affiliates. All rights reserved.
@REM
@REM This program and the accompanying materials are made available under the
@REM terms of the Eclipse Public License v. 2.0 which is available at
@REM http://www.eclipse.org/legal/epl-2.0,
@REM or the Eclipse Distribution License v. 1.0 which is available at
@REM http://www.eclipse.org/org/documents/edl-v10.php.
@REM
@REM SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
@REM

@REM Usage: passwordUpdate.cmd -ip <clear password>
@REM Or set ECLIPSELINK_PASSWORD and omit -ip so the password is not a process argument.
@REM Set ECLIPSELINK_SECURITY_ENCRYPTOR_AES_KEY (no period in the name)
@REM or put -Declipselink.security.encryptor.aes.key=... in JVM_ARGS.
@REM This utility cannot decrypt a password encrypted with the previous built-in key.
@REM Obtain the original clear password, encrypt that clear password, and store the new value.
@REM The password and the key are not printed, and those environment values are not
@REM placed on the Java command line.

@echo off
setlocal
call "%~dp0../../bin/setenv.cmd"

@REM User may increase Java memory setting(s) if desired.
@REM Keep a caller-supplied JVM_ARGS value and the default heap size.
if defined JVM_ARGS (
  set "JVM_ARGS=-Xmx256m %JVM_ARGS%"
) else (
  set "JVM_ARGS=-Xmx256m"
)
set _FIXPATH=
call :fixpath "%~dp0"
set THIS=%_FIXPATH:~1%

set CLASSPATH=%CLASSPATH%;%THIS%..\..\jlib\eclipselink.jar

REM %* keeps each quoted argument. Do not copy the password or the key into JVM_ARGS.
%JAVA_HOME%\bin\java.exe %JVM_ARGS% -cp %CLASSPATH% org.eclipse.persistence.tools.security.JCEEncryptorCmd %*

endlocal
goto :EOF

:fixpath
if not %1.==. (
  for /f "tokens=1* delims=;" %%a in (%1) do (
    call :shortfilename "%%a" & call :fixpath "%%b"
  )
)
goto :EOF

:shortfilename
for %%i in (%1) do set _FIXPATH=%_FIXPATH%;%%~fsi
goto :EOF
