@REM
@REM Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
@REM Copyright (c) 2018, 2021 Oracle and/or its affiliates. All rights reserved.
@REM
@REM This program and the accompanying materials are made available under the
@REM terms of the Eclipse Public License v. 2.0 which is available at
@REM http://www.eclipse.org/legal/epl-2.0,
@REM or the Eclipse Distribution License v. 1.0 which is available at
@REM http://www.eclipse.org/org/documents/edl-v10.php.
@REM
@REM SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
@REM

@echo off
@setlocal
call "%~dp0setenv.cmd"

@REM User may increase Java memory setting(s) if desired:
set JVM_ARGS=-Xmx256m

@REM If going through a proxy, set the proxy host and proxy port below, then uncomment the line
@REM set JVM_ARGS=%JVM_ARGS% -DproxySet=true -Dhttp.proxyHost= -Dhttp.proxyPort=

@REM Please do not change any of the following lines:

set _FIXPATH=
call :fixpath "%~dp0"
set THIS=%_FIXPATH:~1%
set MODULEPATH=%THIS%..\jlib\moxy
set MODULEPATH=%MODULEPATH%;%THIS%..\jlib\eclipselink.jar
set MODULEPATH=%MODULEPATH%;%THIS%..\jlib\jpa\jakarta.persistence-api.jar
@REM ASM is the default. Without it, the ClassFile API of Java SE 24 or newer is used.
set ASM_MODULES=
set BYTECODE_LIB=classfile\org.eclipse.persistence.classfile.jar
if exist "%THIS%..\jlib\asm\asm.jar" set ASM_MODULES=,org.objectweb.asm,org.objectweb.asm.commons
if exist "%THIS%..\jlib\asm\asm.jar" set BYTECODE_LIB=asm
set MODULEPATH=%MODULEPATH%;%THIS%..\jlib\%BYTECODE_LIB%
set MAIN_CLASS=org.eclipse.persistence.jaxb.xjc.MOXyXJC
set JAVA_ARGS=%*

%JAVA_HOME%\bin\java.exe %JVM_ARGS% --add-modules jakarta.validation%ASM_MODULES% -p %MODULEPATH% -m eclipselink/%MAIN_CLASS% %JAVA_ARGS%

@endlocal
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
