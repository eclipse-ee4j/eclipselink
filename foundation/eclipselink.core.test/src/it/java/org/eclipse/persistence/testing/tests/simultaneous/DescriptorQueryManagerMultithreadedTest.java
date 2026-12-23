/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2025 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.testing.tests.simultaneous;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorQueryManager;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.testing.framework.AutoVerifyTestCase;
import org.eclipse.persistence.testing.framework.TestErrorException;
import org.eclipse.persistence.testing.models.employee.domain.Employee;

import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Vector;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Bug 3355199
 * Test to ensure the multiple addQuery()s to DescriptorQueryManager in multiple threads
 * will not result in null queries being return by getQuery.
 */
public class DescriptorQueryManagerMultithreadedTest extends MultithreadTestCase {
    protected Vector queries = null;
    public static final String QUERY_STRING = "TestQuery";
    private static final int NUMBER_OF_THREADS = 10;
    /** The threads race to add the query this many times; one race seldom hits the bug. */
    private static final int ROUNDS = 10000;
    /** But they stop racing after this time, so that a slow machine does not take minutes. */
    private static final long MAX_MILLIS = 2000;
    /** How long a thread waits for the other ones before the test fails. */
    private static final long BARRIER_SECONDS = 5;
    /** All threads get the query before any of them adds it. */
    protected volatile CyclicBarrier queriesRead;
    /** All threads have added the query: check the result and start the next round. */
    protected volatile CyclicBarrier queriesAdded;
    protected volatile int round;
    protected volatile long deadline;
    /** Set by the last thread of the last round, before the other threads go on. */
    protected volatile boolean finished;
    protected volatile boolean failed;
    /** Why the threads stopped before the last round, if they did. */
    protected volatile Exception aborted;

    /**
     * Inner class to test DescriptorQueryManager
     * Defined as an inner class because this class cannot properly clean up the DescriptorQueryManager
     * without using the methods in Multithreaded test.
     */
    public class DescriptorQueryManagerAddQueryTest extends AutoVerifyTestCase {
        protected DescriptorQueryManager queryManager = null;

        public DescriptorQueryManagerAddQueryTest() {
            setDescription("Ensure DescriptorQueryManager works well with concurrent getQuery() and addQuery()");
        }

        @Override
        public void test() {
            queryManager = getSession().getDescriptor(Employee.class).getQueryManager();
            try {
                while (!finished) {
                    addQuery();
                    queriesAdded.await(BARRIER_SECONDS, TimeUnit.SECONDS);
                }
            } catch (InterruptedException exc) {
                aborted = exc;
                Thread.currentThread().interrupt();
            } catch (TimeoutException exc) {
                aborted = exc;
            } catch (BrokenBarrierException exc) {
                // another thread stopped, verify() fails because the race is not finished
            }
        }

        private void addQuery() throws InterruptedException, BrokenBarrierException, TimeoutException {
            // get the query to see if it exists and then wait for the other threads to get past this
            // line of code - all threads should find the query as null
            ReadObjectQuery query = (ReadObjectQuery)queryManager.getQuery(QUERY_STRING);
            queriesRead.await(BARRIER_SECONDS, TimeUnit.SECONDS);
            if (query == null) {
                ExpressionBuilder bld = new org.eclipse.persistence.expressions.ExpressionBuilder();
                Expression exp = bld.get("firstName").equal(bld.getParameter("myFirstName"));

                query = new ReadObjectQuery(Employee.class, exp);
                query.addArgument("myFirstName");
                // Add a query.  For the first thread, this should do a simple add, for all subsequent adds,
                // this should do a replace
                queryManager.addQuery(QUERY_STRING, query);
            }
        }

        @Override
        public void verify() {
            // without all threads in every round nothing is known about addQuery()
            if (!finished) {
                throw new TestErrorException("The threads did not complete the race, they stopped in round " + round + ".", aborted);
            }
            // getQuery() will return null if either there is no query in the list, or if there
            // are multiple queries in the list since we are not providing a list of arguments.
            if (failed || queryManager.getQuery(QUERY_STRING) == null) {
                throw new TestErrorException("QueryManager.addQuery() is having concurrency problems.");
            }
        }
    }

    // End of inner class definition
    public DescriptorQueryManagerMultithreadedTest() {
        super();
        setDescription("Tests adding queris to a DescriptorQueryManager with multiple simultaneous threads");
        Vector tests = new Vector();
        for (int i = 0; i < NUMBER_OF_THREADS; i++) {
            tests.add(new DescriptorQueryManagerAddQueryTest());
        }
        setTests(tests);
    }

    @Override
    public void setup() {
        super.setup();
        queriesRead = new CyclicBarrier(NUMBER_OF_THREADS);
        round = 0;
        failed = false;
        finished = false;
        aborted = null;
        deadline = System.currentTimeMillis() + MAX_MILLIS;
        queriesAdded = new CyclicBarrier(NUMBER_OF_THREADS, () -> {
            DescriptorQueryManager queryManager = getSession().getDescriptor(Employee.class).getQueryManager();
            if (queryManager.getQuery(QUERY_STRING) == null) {
                failed = true;
            }
            // keep the query of the last round for verify()
            if (++round >= ROUNDS || System.currentTimeMillis() >= deadline) {
                finished = true;
            } else {
                queryManager.removeQuery(QUERY_STRING);
            }
        });
        // save the current queries
        ClassDescriptor descriptor = getSession().getClassDescriptor(Employee.class);
        Map<String, List<DatabaseQuery>> queryTable = descriptor.getQueryManager().getQueries();
        if (queryTable != null) {
            queries = (Vector)queryTable.get(QUERY_STRING);
        }
    }

    @Override
    public void reset() {
        super.reset();
        // restore the current queries
        DescriptorQueryManager queryManager = getSession().getDescriptor(Employee.class).getQueryManager();
        queryManager.removeQuery(QUERY_STRING);
        if (queries != null) {
            Enumeration enumtr = queries.elements();
            while (enumtr.hasMoreElements()) {
                queryManager.addQuery((DatabaseQuery)enumtr.nextElement());
            }
        }
    }
}
