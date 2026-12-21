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

import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.testing.framework.AutoVerifyTestCase;
import org.eclipse.persistence.testing.framework.ThreadStates;
import org.eclipse.persistence.testing.models.employee.domain.Employee;
import org.eclipse.persistence.testing.models.employee.domain.SmallProject;

import java.util.concurrent.TimeUnit;

public class ConcurrencyTest extends AutoVerifyTestCase {

    Employee emp = null;
    SmallProject project = null;


    public ConcurrencyTest() {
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
            Object i = new Object();
            Runner1 runner1 = new Runner1(i,  emp.getId(),project.getId(),getSession());
            Thread thread1 = new Thread(runner1);
            thread1.setName("Runner1");
            Runner2 runner2 = new Runner2(i, emp.getId(),project.getId(),getSession());
            Thread thread2 = new Thread(runner2);
            thread2.setName("Runner2");
            runner1.other = thread2;
            runner1.otherWaiting = runner2.waiting;
            thread2.start();
            thread1.start();
            try {
                // wait until Runner1 waits for the notification and Runner2 was woken and waits for Runner1, at most 8 seconds
                long deadline = System.currentTimeMillis() + 8000;
                runner2.woken.await(8000, TimeUnit.MILLISECONDS);
                ThreadStates.awaitBlocked(thread1, Math.max(0, deadline - System.currentTimeMillis()));
                ThreadStates.awaitWaitingForLock(thread2, Math.max(0, deadline - System.currentTimeMillis()));
                synchronized (i) {
                    i.notifyAll();
                }
                thread2.join(30000);
                thread1.join(30000);
                if (thread2.isAlive() || thread1.isAlive()){
                    thread2.interrupt();
                    thread1.interrupt();
                    fail("Dead-lock occurred");
                }
            } finally {
                // also when this thread is interrupted, do not leave the other ones waiting
                stop(i, thread1, thread2);
            }
    }

    /**
     * Let the threads finish, and interrupt them if they do not. An interruption of the current thread does not stop
     * this, it is restored at the end.
     */
    private static void stop(Object waitOn, Thread... threads) {
        boolean interrupted = Thread.interrupted();
        long start = System.nanoTime();
        boolean stopping = false;
        for (Thread thread : threads) {
            while (thread.isAlive()) {
                long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                if (millis >= 20000) {
                    break;
                }
                if (millis >= 15000 && !stopping) {
                    stopping = true;
                    for (Thread other : threads) {
                        other.interrupt();
                    }
                }
                // a thread may start to wait only after a notification, so repeat it
                synchronized (waitOn) {
                    waitOn.notifyAll();
                }
                try {
                    thread.join(100);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void reset() throws Throwable {
        super.reset();
        UnitOfWork uow = getSession().acquireUnitOfWork();
        this.emp = (Employee)uow.readObject(emp);
        this.emp.getProjects().clear();
        uow.deleteObject(uow.readObject(project));
        uow.deleteObject(emp);
        uow.commit();
    }
}
