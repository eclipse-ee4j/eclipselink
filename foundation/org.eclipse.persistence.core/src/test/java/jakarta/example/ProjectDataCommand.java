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

// Contributors:
//     EclipseLink contributors - initial API and implementation
package jakarta.example;

import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.sessions.coordination.Command;

/**
 * An application command in a {@code jakarta.} package, registered as column data.
 * Reading the column must not execute it.
 */
public class ProjectDataCommand extends Command {
    private static final long serialVersionUID = 1L;
    public static boolean ran;
    public String label;

    @Override
    public void executeWithSession(AbstractSession session) {
        ran = true;
    }
}
