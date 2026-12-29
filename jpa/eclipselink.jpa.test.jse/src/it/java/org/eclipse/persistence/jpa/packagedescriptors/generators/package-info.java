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
@SequenceGenerator(allocationSize = 1)
@TableGenerator(table = "JPA_PD_DEFAULT_SEQ", pkColumnName = "SEQ_NAME", valueColumnName = "SEQ_VALUE",
        initialValue = 100, allocationSize = 1)
@NamedStoredProcedureQuery(name = "packageProcedure", procedureName = "JPA_PD_PROCEDURE", parameters = {
        @StoredProcedureParameter(name = "first", type = Integer.class),
        @StoredProcedureParameter(name = "second", mode = ParameterMode.OUT, type = String.class)})
package org.eclipse.persistence.jpa.packagedescriptors.generators;

import jakarta.persistence.NamedStoredProcedureQuery;
import jakarta.persistence.ParameterMode;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.StoredProcedureParameter;
import jakarta.persistence.TableGenerator;
