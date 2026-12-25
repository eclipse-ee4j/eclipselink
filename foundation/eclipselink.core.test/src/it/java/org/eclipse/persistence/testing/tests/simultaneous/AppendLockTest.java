/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2011, 2025 Oracle and/or its affiliates. All rights reserved.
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
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.testing.framework.AutoVerifyTestCase;
import org.eclipse.persistence.testing.framework.ThreadStates;
import org.eclipse.persistence.testing.models.employee.domain.Address;
import org.eclipse.persistence.testing.models.employee.domain.Employee;
import org.eclipse.persistence.testing.models.employee.domain.Project;
import org.eclipse.persistence.testing.models.employee.domain.SmallProject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

//see bug 305611

public class AppendLockTest extends AutoVerifyTestCase {

    Employee emp = null;
    SmallProject project = null;
    Address address = null;

    public AppendLockTest() {
        super();
    }


    @Override
    protected void setup() throws Throwable {
        super.setup();
        getExecutor().swapServerSession();
        UnitOfWork uow = getSession().acquireUnitOfWork();
        project = new SmallProject();
        uow.registerNewObject(project);
        emp = new Employee();
        address = new Address();
        uow.registerNewObject(address);
        uow.registerNewObject(emp);
        uow.commit();
    }

    @Override
    protected void test() throws Throwable {
        super.test();
        Steps steps = new Steps();
        Thread locker = new Thread(new Locker(getSession(), address, steps));
        Thread writer1 = new Thread(new Writer1(getSession(), emp, project, address, steps));
        Thread writer2 = new Thread (new Writer2(getSession(), project, steps));
        steps.writer1 = writer1;
        steps.writer2 = writer2;
        locker.start();
        writer1.start();
        writer2.start();
        writer2.join(60000);
        if (writer2.isAlive()){
            try{
            writer2.interrupt();
            writer1.interrupt();
            locker.interrupt();
            }catch (Exception e) {
            }
            fail("Bug 9484687 - deadlock occured.");
        }
    }

    @Override
    public void reset() throws Throwable {
        super.reset();
        getExecutor().resetSession();
        getSession().getIdentityMapAccessor().initializeAllIdentityMaps();
        UnitOfWork uow = getSession().acquireUnitOfWork();
        this.project = (SmallProject) uow.refreshObject(project);
        this.emp = (Employee)uow.refreshObject(emp);
        uow.deleteObject(project);
        uow.deleteObject(emp);
        uow.commit();
    }

    /**
     * The order of the steps of the threads: writer1 prepares its commit, the locker locks the address,
     * writer1 commits and waits for the lock on the address, writer2 refreshes the project, and the locker
     * releases the address once the refresh waits.
     */
    static class Steps {
        final CountDownLatch writer1Ready = new CountDownLatch(1);
        final CountDownLatch addressLocked = new CountDownLatch(1);
        final CountDownLatch refreshStarted = new CountDownLatch(1);
        volatile Thread writer1;
        volatile Thread writer2;

        static void await(CountDownLatch latch, long millis) {
            try {
                latch.await(millis, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static class Writer1 implements Runnable{
        protected Project project;
        protected Employee emp;
        protected Session session;
        protected Address address;
        protected Steps steps;

        Writer1(Session session, Employee emp, Project project, Address address, Steps steps){
            this.session = session;
            this.project = project;
            this.emp = emp;
            this.address =address;
            this.steps = steps;
        }

        @Override
        public void run() {
            UnitOfWork uow = session.acquireUnitOfWork();
            Project p = (Project) uow.readObject(project);
            Address address = (Address) uow.readObject(this.address);
            Employee emp = (Employee) uow.readObject(this.emp);
            emp.setAddress(address);
            p.setDescription("SomeBigLongDescription");
            ((AbstractSession)this.session).getIdentityMapAccessorInstance().getCacheKeyForObject(this.project).setObject(null);
            ((UnitOfWorkImpl)uow).getCloneToOriginals().remove(p);
            steps.writer1Ready.countDown();
            Steps.await(steps.addressLocked, 20000);
            uow.commit();
        }

    }

    public static class Locker implements Runnable{
        protected Address address;
        protected Session session;
        protected Steps steps;

        Locker(Session session, Address address, Steps steps){
            this.session = session;
            this.address = address;
            this.steps = steps;
        }

        @Override
        public void run() {
            Steps.await(steps.writer1Ready, 20000);
            CacheKey cacheKey = ((AbstractSession)this.session).getIdentityMapAccessorInstance().acquireLock(this.address.getId(), this.address.getClass(), this.session.getClassDescriptor(this.address), false);
            try{
                steps.addressLocked.countDown();
                // keep the lock until the refresh of writer2 waits, at most 5 seconds
                long deadline = System.currentTimeMillis() + 5000;
                Steps.await(steps.refreshStarted, 5000);
                ThreadStates.awaitWaitingForLock(steps.writer2, Math.max(0, deadline - System.currentTimeMillis()));
            }finally{
                cacheKey.release();
            }
        }

    }

    public static class Writer2 implements Runnable{
        protected Session session;
        protected Project project;
        protected Steps steps;

        Writer2(Session session, Project project, Steps steps){
            this.session = session;
            this.project = project;
            this.steps = steps;
        }

        @Override
        public void run() {
            Steps.await(steps.addressLocked, 20000);
            // wait until writer1 commits and waits for the lock on the address
            ThreadStates.awaitWaitingForLock(steps.writer1, 20000);
            UnitOfWork uow = this.session.acquireUnitOfWork();
            try{
                steps.refreshStarted.countDown();
                this.project = (Project) uow.refreshObject(this.project); // should block
                uow.release();
            }catch(Exception ex){
                System.out.println("Thread was interrupted");
            }
        }

    }

}
