/*
 * Copyright (c) 1998, 2022 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
package org.eclipse.persistence.testing.tests.jpa.advanced.testmodel;

import org.eclipse.persistence.testing.framework.TestErrorException;
import org.eclipse.persistence.testing.models.jpa.advanced.Employee;
import org.eclipse.persistence.testing.models.jpa.advanced.EmployeeListener;
import org.eclipse.persistence.testing.models.jpa.advanced.Project;

/**
 * Verifies Employee @PreUpdate callbacks for relationship-only changes.
 * PhoneNumber owns its employee foreign key. Employee owns its project join table.
 *
 * @author Guy Pelletier
 */
public class NonDBChangePreUpdateTest extends CallbackEventTest {
    private int inverseUpdateCount;

    @Override
    public void test() {
        int beforePhone = EmployeeListener.PRE_UPDATE_COUNT;
        updateEmployeePhoneNumber();
        inverseUpdateCount = EmployeeListener.PRE_UPDATE_COUNT - beforePhone;

        m_beforeEvent = EmployeeListener.PRE_UPDATE_COUNT;
        beginTransaction();
        try {
            Employee employee = getEntityManager().find(Employee.class, m_employee.getId());
            Project project = getEntityManager().find(Project.class, m_project.getId());
            employee.addProject(project);
            commitTransaction();
        } catch (RuntimeException ex) {
            rollbackTransaction();
            throw ex;
        }
        m_afterEvent = EmployeeListener.PRE_UPDATE_COUNT;
    }

    @Override
    public void verify() {
        if (inverseUpdateCount != 0) {
            throw new TestErrorException("Adding a phone number to the inverse collection triggered "
                    + inverseUpdateCount + " Employee @PreUpdate callbacks");
        }
        super.verify();
    }
}
