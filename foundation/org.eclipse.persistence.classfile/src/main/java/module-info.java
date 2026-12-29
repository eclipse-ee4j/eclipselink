/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

/**
 * Lets EclipseLink use the {@code java.lang.classfile} API of the JVM instead of ASM.
 */
module org.eclipse.persistence.classfile {

    // the application has one of them, both contain org.eclipse.persistence.asm
    requires static org.eclipse.persistence.core;
    requires static eclipselink;

    exports org.eclipse.persistence.classfile to org.eclipse.persistence.core, eclipselink;

    provides org.eclipse.persistence.asm.ASMProvider with org.eclipse.persistence.classfile.ClassFileProvider;
}
