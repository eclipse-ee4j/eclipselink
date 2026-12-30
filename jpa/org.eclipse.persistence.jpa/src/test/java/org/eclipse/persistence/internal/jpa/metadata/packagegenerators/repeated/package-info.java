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
@TableGenerator(name = "bookRow", table = "BOOK_IDS", pkColumnValue = "NEXT_ID", allocationSize = 1)
@TableGenerator(name = "invoiceRow", table = "INVOICE_IDS", pkColumnValue = "NEXT_ID", allocationSize = 1)
@TableGenerator(name = "bookRowAgain", table = "BOOK_IDS", pkColumnValue = "NEXT_ID", allocationSize = 1)
@TableGenerator(name = "otherRow", table = "BOOK_IDS", pkColumnValue = "OTHER_ID", allocationSize = 5)
@SequenceGenerator(name = "bookSequence", schema = "LIBRARY", sequenceName = "NEXT_NUMBER", allocationSize = 1)
@SequenceGenerator(name = "invoiceSequence", schema = "BILLING", sequenceName = "NEXT_NUMBER", allocationSize = 1)
@SequenceGenerator(name = "bookSequenceAgain", schema = "LIBRARY", sequenceName = "NEXT_NUMBER", allocationSize = 1)
@SequenceGenerator(name = "sequenceOfRow", sequenceName = "NEXT_ID", allocationSize = 1)
@SequenceGenerator(name = "SEQ_GEN", schema = "LIBRARY", sequenceName = "NEXT_AUTO", allocationSize = 1)
@SequenceGenerator(name = "implicit", sequenceName = "NAMED_AUTO", allocationSize = 1)
package org.eclipse.persistence.internal.jpa.metadata.packagegenerators.repeated;

import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.TableGenerator;
