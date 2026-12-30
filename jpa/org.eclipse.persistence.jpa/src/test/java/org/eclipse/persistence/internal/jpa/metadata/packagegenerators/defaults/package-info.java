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
@SequenceGenerator(schema = "PKG", allocationSize = 5, initialValue = 11)
@SequenceGenerator(name = "defaultsSequence", sequenceName = "DEFAULTS_SEQ")
@TableGenerator(table = "PACKAGE_GEN", pkColumnName = "GEN_KEY", valueColumnName = "GEN_VALUE", allocationSize = 3)
package org.eclipse.persistence.internal.jpa.metadata.packagegenerators.defaults;

import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.TableGenerator;
