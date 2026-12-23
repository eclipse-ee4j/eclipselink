/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2011, 2021 Oracle and/or its affiliates. All rights reserved.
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

import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.IdentityMapAccessor;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.testing.framework.AutoVerifyTestCase;
import org.eclipse.persistence.testing.framework.ThreadStates;
import org.eclipse.persistence.testing.models.employee.domain.Employee;
import org.eclipse.persistence.testing.models.employee.domain.Project;
import org.eclipse.persistence.testing.models.employee.domain.SmallProject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class UpdateCacheKeyPropertiesTest extends AutoVerifyTestCase {

    Employee emp = null;
    SmallProject project = null;


    public UpdateCacheKeyPropertiesTest() {
        super();
    }


    @Override
    protected void setup() throws Throwable {
        super.setup();
        UnitOfWork uow = getSession().acquireUnitOfWork();
        project = new SmallProject();
        uow.registerNewObject(project);
        emp = new Employee();
        uow.registerNewObject(emp);
        uow.commit();
    }

    @Override
    protected void test() throws Throwable {
        // TODO Auto-generated method stub
        super.test();
        UnitOfWork uow = getSession().acquireUnitOfWork();
        Steps steps = new Steps();
        Thread reader = new Thread(new Reader(uow, emp, project, steps));
        Thread writer = new Thread (new Writer(uow, emp, project, steps));
        steps.writer = writer;
        reader.start();
        writer.start();
        writer.join(60000);
        if (writer.isAlive()){
            try{
            writer.interrupt();
            reader.interrupt();
            }catch (Exception e) {
                // TODO: handle exception
            }
            fail("Bug 9484687 - deadlock occured.");
        }
    }

    /**
     * The order of the steps of the threads: the writer changes the project, the reader gets a deferred lock
     * on the employee, the writer commits and waits for the employee, then the reader gets a deferred lock on
     * the project.
     */
    static class Steps {
        final CountDownLatch writerReady = new CountDownLatch(1);
        final CountDownLatch employeeLocked = new CountDownLatch(1);
        volatile Thread writer;

        static void await(CountDownLatch latch, long millis) {
            try {
                latch.await(millis, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public void reset() throws Throwable {
        super.reset();
        UnitOfWork uow = getSession().acquireUnitOfWork();
        this.project = (SmallProject) uow.readObject(project);
        this.emp = (Employee)uow.readObject(emp);
        uow.deleteObject(project);
        uow.deleteObject(emp);
        uow.commit();
    }

    public static class Reader implements Runnable{
        protected UnitOfWork uow;
        protected Project project;
        protected Employee emp;
        protected Steps steps;

        Reader(UnitOfWork uow, Employee emp, Project project, Steps steps){
            this.uow = uow;
            this.project = project;
            this.emp = emp;
            this.steps = steps;
        }

        @Override
        public void run() {
            Steps.await(steps.writerReady, 5000);
            Session session = uow.getParent();
            CacheKey zonKey = ((IdentityMapAccessor)session.getIdentityMapAccessor()).getCacheKeyForObject(emp);
            zonKey.acquireDeferredLock();
            steps.employeeLocked.countDown();
            // wait until the writer commits and waits for the employee
            ThreadStates.awaitWaitingForLock(steps.writer, 5000);
            CacheKey empKey = ((IdentityMapAccessor)session.getIdentityMapAccessor()).getCacheKeyForObject(project);
            empKey.acquireDeferredLock();
            empKey.releaseDeferredLock();
            zonKey.releaseDeferredLock();


        }

    }

    public static class Writer implements Runnable{
        protected UnitOfWork uow;
        protected Project project;
        protected Employee emp;
        protected Steps steps;

        Writer(UnitOfWork uow, Employee emp, Project project, Steps steps){
            this.uow = uow;
            this.project = project;
            this.emp = emp;
            this.steps = steps;
        }

        @Override
        public void run() {
            this.project = (Project) uow.readObject(this.project);
            this.project.setTeamLeader((org.eclipse.persistence.testing.models.employee.interfaces.Employee) uow.readObject(emp));
            try{
                steps.writerReady.countDown();
                Steps.await(steps.employeeLocked, 6000);
                uow.commit();
            }catch(Exception ex){
                System.out.println("Thread was interrupted");
            }

        }

    }

}
