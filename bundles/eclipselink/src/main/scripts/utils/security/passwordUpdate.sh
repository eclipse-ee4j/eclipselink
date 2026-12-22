#!/bin/sh
#
# Copyright (c) 2023 Oracle and/or its affiliates. All rights reserved.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License v. 2.0 which is available at
# http://www.eclipse.org/legal/epl-2.0,
# or the Eclipse Distribution License v. 1.0 which is available at
# http://www.eclipse.org/org/documents/edl-v10.php.
#
# SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
#

#Usage is `passwordUpdate.sh|.cmd -ip <password>`
#Re-encrypt a password the current encryptor can read.
#Pass the key with env eclipselink.security.encryptor.aes.key=...
#or put -Declipselink.security.encryptor.aes.key=... in JVM_ARGS.
#The value is not printed.

. `dirname $0`/../../bin/setenv.sh

# User may increase Java memory setting(s) if desired.
# Keep a caller-supplied JVM_ARGS value and the default heap size.
if [ -n "${JVM_ARGS}" ]; then
    JVM_ARGS="-Xmx256m ${JVM_ARGS}"
else
    JVM_ARGS="-Xmx256m"
fi

# A shell variable is not a Java system property. Pass one -D when the key
# is set and the caller did not already pass that property.
encryptor_key=`env | sed -n 's/^eclipselink\.security\.encryptor\.aes\.key=//p'`
case "${JVM_ARGS}" in
    *-Declipselink.security.encryptor.aes.key=*)
        ;;
    *)
        if [ -n "${encryptor_key}" ]; then
            JVM_ARGS="${JVM_ARGS} -Declipselink.security.encryptor.aes.key=${encryptor_key}"
        fi
        ;;
esac

# Please do not change any of the following lines:
CLASSPATH=`dirname $0`/../../jlib/eclipselink.jar:

PASSWORD_UPDATE_ARGS="$@"

${JAVA_HOME}/bin/java ${JVM_ARGS} -cp ${CLASSPATH} \
    org.eclipse.persistence.tools.security.JCEEncryptorCmd ${PASSWORD_UPDATE_ARGS}
