/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2018, 2024 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.testing.tests.corba;

import java.util.Collections;
import java.util.Comparator;

import junit.framework.Test;
import org.eclipse.persistence.testing.framework.TestModel;
import org.eclipse.persistence.testing.framework.TestSuite;
import org.eclipse.persistence.testing.tests.remotecorba.rmi.IIOP.RMIIIOPRemoteModel;
import org.eclipse.persistence.testing.tests.remotecorba.suncorba.SunCORBARemoteModel;
import org.eclipse.persistence.testing.tests.securitycorba.SecurityWhileConvertingToMethodTest;
import org.eclipse.persistence.testing.tests.securitycorba.SecurityWhileConvertingToMethodTest.ConvertMethodAbstractSession;
import org.eclipse.persistence.testing.tests.securitycorba.SecurityWhileConvertingToMethodTest.ConvertMethodNoArg;
import org.eclipse.persistence.testing.tests.securitycorba.SecurityWhileConvertingToMethodTest.ConvertMethodSession;
import org.eclipse.persistence.testing.tests.sessionsxml.corba.SessionsXMLSchemaSunCORBATransportConfigTest;

public class CorbaTestModel extends TestModel {

    @Override
    public void addTests() {
        if (!getTests().isEmpty()) {
            return;
        }
        addTest(getValidationSecurityTestSuite());
        addTest(new SessionsXMLSchemaSunCORBATransportConfigTest());
        addTest(new RMIIIOPRemoteModel());
        addTest(new SunCORBARemoteModel());

        // Sort the tests alphabetically.
        Collections.sort(this.getTests(), new Comparator<Test>() {
            @Override
            public int compare(Test left, Test right) {
                return left.getClass().getSimpleName().compareTo(right.getClass().getSimpleName());
            }
        });
    }

    /**
     * Return the JUnit suite to allow JUnit runner to find it.
     */
    public static junit.framework.TestSuite suite() {
        CorbaTestModel model = new CorbaTestModel();
        model.setName("CorbaTestModel");
        model.setDescription("This model runs all of the CORBA tests.");
        model.addTests();

        return model;
    }

    public static TestSuite getValidationSecurityTestSuite() {
        TestSuite suite = new TestSuite();
        suite.setName("Validation Security Tests");
        suite.setDescription("This suite includes Validation tests on security (Tests originally in validation model)");

        suite.addTest(new SecurityWhileConvertingToMethodTest(ConvertMethodNoArg.class));//ian added
        suite.addTest(new SecurityWhileConvertingToMethodTest(ConvertMethodSession.class));//ian added
        suite.addTest(new SecurityWhileConvertingToMethodTest(ConvertMethodAbstractSession.class));//ian added

        return suite;
    }

}
