#!/bin/sh
#
# Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
# Copyright (c) 2018, 2021 Oracle and/or its affiliates. All rights reserved.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License v. 2.0 which is available at
# http://www.eclipse.org/legal/epl-2.0,
# or the Eclipse Distribution License v. 1.0 which is available at
# http://www.eclipse.org/org/documents/edl-v10.php.
#
# SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
#

. `dirname $0`/setenv.sh

# User may increase Java memory setting(s) if desired:
JVM_ARGS="-Xmx256m"

# If going through a proxy, set the proxy host and proxy port below, then uncomment the line
# JVM_ARGS="${JVM_ARGS} -DproxySet=true -Dhttp.proxyHost= -Dhttp.proxyPort="

# Please do not change any of the following lines:
MODULEPATH=`dirname $0`/../jlib/moxy:\
`dirname $0`/../jlib/eclipselink.jar:\
`dirname $0`/../jlib/jpa/jakarta.persistence-api.jar
# ASM is the default. Without it, the ClassFile API of Java SE 24 or newer is used.
if [ -f "`dirname $0`/../jlib/asm/asm.jar" ]; then
    MODULEPATH="${MODULEPATH}:`dirname $0`/../jlib/asm"
    ASM_MODULES=,org.objectweb.asm,org.objectweb.asm.commons
else
    MODULEPATH="${MODULEPATH}:`dirname $0`/../jlib/classfile/org.eclipse.persistence.classfile.jar"
    ASM_MODULES=
fi
MAIN_CLASS=org.eclipse.persistence.jaxb.xjc.MOXyXJC
JAVA_ARGS="$@"

${JAVA_HOME}/bin/java ${JVM_ARGS} --add-modules jakarta.validation${ASM_MODULES} -p "${MODULEPATH}" -m eclipselink/${MAIN_CLASS} ${JAVA_ARGS}
