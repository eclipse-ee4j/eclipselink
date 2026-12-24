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
package org.eclipse.persistence.internal.localization.i18n;

import java.util.ListResourceBundle;

/** A translation which only exists in the tests, to tell in which language, and so when, a text is looked up. */
public class TraceLocalizationResource_tlh extends ListResourceBundle {

    public static final String NO_STACK_TRACE = "translated: no stack trace";

    @Override
    protected Object[][] getContents() {
        return new Object[][] {{"concurrency_util_read_lock_acquisition_metadata", NO_STACK_TRACE}};
    }
}
