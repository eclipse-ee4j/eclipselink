#!/bin/sh
#
# Copyright (c) 2023, 2026 Oracle and/or its affiliates. All rights reserved.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License v. 2.0 which is available at
# http://www.eclipse.org/legal/epl-2.0,
# or the Eclipse Distribution License v. 1.0 which is available at
# http://www.eclipse.org/org/documents/edl-v10.php.
#
# SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
#

# Usage: passwordUpdate.sh -ip <clear password>
# Or set and export ECLIPSELINK_PASSWORD and omit -ip. The password is then
# not a process argument. Quote a password that contains spaces.
# Set and export ECLIPSELINK_SECURITY_ENCRYPTOR_AES_KEY (no period in the name)
# or put -Declipselink.security.encryptor.aes.key=... in JVM_ARGS.
# A shell such as dash discards an environment name that contains a period, so
# eclipselink.security.encryptor.aes.key is not a supported name.
# This utility cannot decrypt a password encrypted with the previous built-in key.
# Obtain the original clear password, encrypt that clear password, and store
# the new value. The password and the key are not printed, and those two
# environment values are not placed on the Java command line.

. `dirname $0`/../../bin/setenv.sh

# User may increase Java memory setting(s) if desired.
# Keep a caller-supplied JVM_ARGS value and the default heap size.
if [ -n "${JVM_ARGS}" ]; then
    JVM_ARGS="-Xmx256m ${JVM_ARGS}"
else
    JVM_ARGS="-Xmx256m"
fi

CLASSPATH=`dirname $0`/../../jlib/eclipselink.jar:

# JVM_ARGS is a list of JVM options and must stay unquoted.
# "$@" keeps a quoted password that contains spaces as one argument.
# shellcheck disable=SC2086
"${JAVA_HOME}/bin/java" ${JVM_ARGS} -cp "${CLASSPATH}" \
    org.eclipse.persistence.tools.security.JCEEncryptorCmd "$@"
