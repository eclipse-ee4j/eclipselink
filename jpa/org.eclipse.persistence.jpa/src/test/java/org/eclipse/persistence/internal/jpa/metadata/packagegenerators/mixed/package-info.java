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
@TableGenerator(name = "direct", table = "\"Direct\"")
@TableGenerators({
    @TableGenerator(name = "repeated", table = "\"Repeated\""),
    @TableGenerator(name = "plain", schema = "own", table = "Plain")
})
@SequenceGenerator(name = "directSequence", sequenceName = "Direct")
@SequenceGenerators({
    @SequenceGenerator(name = "repeatedSequence", schema = "own", sequenceName = "Repeated"),
    @SequenceGenerator(sequenceName = "Default")
})
package org.eclipse.persistence.internal.jpa.metadata.packagegenerators.mixed;

import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.SequenceGenerators;
import jakarta.persistence.TableGenerator;
import jakarta.persistence.TableGenerators;
