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
 * Lets EclipseLink read and write class files with the {@code java.lang.classfile} API instead of ASM. The {@code CF}
 * classes are modelled after the ASM library, and the {@code Impl} classes connect them to
 * {@code org.eclipse.persistence.asm}.
 * <p>
 * <b>INTERNAL:</b> Only EclipseLink uses this package. It is not an API for applications and can change at any time.
 */
package org.eclipse.persistence.classfile;
