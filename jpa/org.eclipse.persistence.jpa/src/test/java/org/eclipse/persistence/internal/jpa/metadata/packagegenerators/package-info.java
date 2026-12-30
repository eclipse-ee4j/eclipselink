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
@SequenceGenerator(name = "firstSequence", sequenceName = "FIRST_SEQ", allocationSize = 5)
@SequenceGenerator(name = "secondSequence", sequenceName = "SECOND_SEQ", initialValue = 7)
@TableGenerator(name = "firstTable", table = "FIRST_GEN", allocationSize = 3)
@TableGenerator(name = "secondTable", table = "SECOND_GEN", pkColumnValue = "SECOND")
@NamedStoredProcedureQuery(name = "packageProcedure", procedureName = "FIRST_PROC",
        parameters = @StoredProcedureParameter(name = "value", type = Integer.class))
@NamedStoredProcedureQuery(name = "otherPackageProcedure", procedureName = "SECOND_PROC")
package org.eclipse.persistence.internal.jpa.metadata.packagegenerators;

import jakarta.persistence.NamedStoredProcedureQuery;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.StoredProcedureParameter;
import jakarta.persistence.TableGenerator;
