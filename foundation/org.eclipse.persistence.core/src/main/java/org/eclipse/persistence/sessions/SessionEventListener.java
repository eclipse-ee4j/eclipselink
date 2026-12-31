/*
 * Copyright (c) 1998, 2023 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 2021 IBM Corporation. All rights reserved.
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
//     12/29/2026-6.0 Doug Clarke
//       - documented event contents and registration, written with assistance from
//         Claude Code (Anthropic), per the Eclipse Foundation generative AI policy
package org.eclipse.persistence.sessions;

import org.eclipse.persistence.core.sessions.CoreSessionEventListener;

/**
 * <p><b>Purpose</b>: Used to support session events.
 * To register for events notification an event listener must be registered with the session.
 * <p>
 * Extend {@link SessionEventAdapter} to implement only the events you need.
 * Register the listener with {@code session.getEventManager().addListener(listener)},
 * with an {@code <event-listener-classes>} entry in {@code sessions.xml}, or in JPA
 * with the {@code eclipselink.session-event-listener} persistence unit property.
 * <p>
 * Register listeners with the server session (or the database session). A client session
 * and a unit of work raise their events to the listeners of the session they were acquired
 * from, so a server session listener also receives the events of every client session and
 * unit of work. {@link SessionEvent#getSession()} returns the session that raised the event,
 * for example the client session or unit of work.
 * <p>
 * Unless a method says otherwise, the event carries only its session. The events that carry
 * more data use {@link SessionEvent#getResult()}, {@link SessionEvent#getQuery()},
 * {@link SessionEvent#getCall()} or {@link SessionEvent#getProperty(String)}, as each
 * method describes.
 *
 * @see SessionEventManager#addListener(SessionEventListener)
 * @see Session#getEventManager()
 * @see SessionEvent
 */
public interface SessionEventListener extends CoreSessionEventListener {

    /**
     * PUBLIC:
     * This event is raised on the session if a descriptor is missing for a class being persisted.
     * This can be used to lazy register the descriptor or set of descriptors.
     * The event "result" is the {@code Class} that has no descriptor.
     */
    void missingDescriptor(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the session after read object query detected more than a single row back from the database.
     * The "result" of the event will be the call.  Some applications may want to interpret this as an error or warning condition.
     */
    void moreRowsDetected(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the session after update or delete SQL has been sent to the database
     * but a row count of zero was returned.
     * The event "query" is the modify query and the "result" is the object it wrote.
     * With an Oracle Virtual Private Database policy, a zero row count can mean that the
     * policy hid the row rather than that another user changed it.
     */
    void noRowsModified(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the session after a stored procedure call has been executed that had output parameters.
     * If the proc was used to override an insert/update/delete operation then EclipseLink will not be expecting any return value.
     * This event mechanism allows for a listener to be registered before the proc is call to process the output values.
     * The event "result" will contain a Record of the output values, and property "call" will be the StoredProcedureCall.
     */
    void outputParametersDetected(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the client session after creation/acquiring.
     */
    void postAcquireClientSession(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on when using the server/client sessions.
     * This event is raised after a connection is acquired from a connection pool.
     * The event "result" is the internal accessor that wraps the connection.
     */
    void postAcquireConnection(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised each time a ClientSession whose connection policy uses
     * {@link org.eclipse.persistence.sessions.server.ConnectionPolicy.ExclusiveMode#Isolated Isolated}
     * or {@link org.eclipse.persistence.sessions.server.ConnectionPolicy.ExclusiveMode#Always Always}
     * exclusive mode acquires its exclusive connection. The connection is acquired lazily, at the
     * first query, unless the policy is not lazy. Usually this happens once for each client session,
     * but a listener should not assume so.
     * It is raised only to the listeners of the server session, not to a listener added to the
     * client session itself.
     * <p>
     * {@link SessionEvent#getSession()} returns the ClientSession, and SQL run through it uses the
     * exclusive connection, so this event can prepare the connection for one user, for example by
     * setting the application context that an Oracle Virtual Private Database policy reads.
     * The event "result" is the internal accessor that wraps the connection.
     * <p>
     * An exclusive connection does not isolate the shared cache: another client session can get
     * an object from the shared cache by primary key without SQL, before its connection is
     * acquired or this event is raised. Isolate every class whose rows depend on the database
     * user or session context ({@code CacheIsolationType.ISOLATED}, or in JPA
     * {@code eclipselink.cache.shared.<entity>=false}).
     * <p>
     * Values set with {@code ConnectionPolicy.setProperty} are read with
     * {@code clientSession.getConnectionPolicy().getProperty(name)}. In JPA, the properties
     * passed to {@code createEntityManager} are session properties: read them with
     * {@code clientSession.getProperty(name)}.
     *
     * @see #preReleaseExclusiveConnection(SessionEvent)
     */
    void postAcquireExclusiveConnection(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the unit of work after creation/acquiring.
     * This will be raised on nest units of work.
     */
    void postAcquireUnitOfWork(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised after a database transaction is started.
     * It is not raised for nested transactions.
     */
    void postBeginTransaction(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised after the commit has begun on the UnitOfWork but before
     * the changes are calculated.
     */
    void preCalculateUnitOfWorkChangeSet(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised after the commit has begun on the UnitOfWork and
     * after the changes are calculated.  The UnitOfWorkChangeSet, at this point,
     * will contain changeSets without the version fields updated and without
     * IdentityField type primary keys.  These will be updated after the insert, or
     * update, of the object.
     * The event property "UnitOfWorkChangeSet" is the change set.
     */
    void postCalculateUnitOfWorkChangeSet(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised after a database transaction is commited.
     * It is not raised for nested transactions.
     */
    void postCommitTransaction(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the unit of work after commit.
     * This will be raised on nest units of work.
     */
    void postCommitUnitOfWork(SessionEvent event);

    /**
     * PUBLIC: This event is raised on the unit of work after a flush.
     */
    void postFlushUnitOfWork(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised after the session connects to the database.
     * In a server session this event is raised on every new connection established.
     * The event "result" is the internal accessor that wraps the connection.
     */
    void postConnect(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised after the execution of every call against the session.
     * The event contains the call and call result.
     * This differs from query execution in that the call has been translated.
     */
    void postExecuteCall(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised after the execution of every query against the session.
     * The event contains the query and query result.
     */
    void postExecuteQuery(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the client session after releasing.
     */
    void postReleaseClientSession(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the unit of work after release.
     * This will be raised on nest units of work.
     */
    void postReleaseUnitOfWork(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the unit of work after resuming.
     * This occurs after pre/postCommit.
     */
    void postResumeUnitOfWork(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised after a database transaction is rolledback.
     * It is not raised for nested transactions.
     */
    void postRollbackTransaction(SessionEvent event);

    /**
     * PUBLIC:
     * This even will be raised after a UnitOfWorkChangeSet has been merged
     * When that changeSet has been received from a distributed session,
     * for example through cache coordination.
     * The event property "UnitOfWorkChangeSet" is the change set.
     */
    void postDistributedMergeUnitOfWorkChangeSet(SessionEvent event);

    /**
     * PUBLIC:
     * This even will be raised after a UnitOfWorkChangeSet has been merged
     * The event property "UnitOfWorkChangeSet" is the change set.
     */
    void postMergeUnitOfWorkChangeSet(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised before a database transaction is started.
     * It is not raised for nested transactions.
     */
    void preBeginTransaction(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised before a database transaction is commited.
     * It is not raised for nested transactions.
     */
    void preCommitTransaction(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the unit of work before commit.
     * This will be raised on nest units of work.
     */
    void preCommitUnitOfWork(SessionEvent event);

    /**
     * PUBLIC: This event is raised on the unit of work before a flush.
     */
    void preFlushUnitOfWork(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised before the execution of every call against the session.
     * The event contains the call to be executed.
     * This differs from query execution in that the call has been translated.
     */
    void preExecuteCall(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised before the execution of every query against the session.
     * The event contains the query to be executed.
     */
    void preExecuteQuery(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the unit of work after the SQL has been flushed, but the commit transaction has not been executed.
     * It is similar to the JTS prepare phase.
     */
    void prepareUnitOfWork(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the client session before releasing.
     */
    void preReleaseClientSession(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on when using the server/client sessions.
     * This event is raised before a connection is released into a connection pool.
     * The event "result" is the internal accessor that wraps the connection.
     */
    void preReleaseConnection(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised each time before a ClientSession returns its exclusive connection
     * to the pool, usually on {@code release()}. It is raised only if the client session acquired an
     * exclusive connection (see {@link #postAcquireExclusiveConnection(SessionEvent)}), and,
     * like that event, only to the listeners of the server session.
     * {@link SessionEvent#getSession()} returns the ClientSession, and SQL run through it still
     * uses the exclusive connection, so this event can clear what the acquire event set.
     * The event "result" is the internal accessor that wraps the connection.
     */
    void preReleaseExclusiveConnection(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised on the unit of work before release.
     * This will be raised on nest units of work.
     */
    void preReleaseUnitOfWork(SessionEvent event);

    /**
     * PUBLIC:
     * This event is raised before a database transaction is rolledback.
     * It is not raised for nested transactions.
     */
    void preRollbackTransaction(SessionEvent event);

    /**
     * PUBLIC:
     * This even will be raised before a UnitOfWorkChangeSet has been merged
     * When that changeSet has been received from a distributed session,
     * for example through cache coordination.
     * The event property "UnitOfWorkChangeSet" is the change set.
     */
    void preDistributedMergeUnitOfWorkChangeSet(SessionEvent event);

    /**
     * PUBLIC:
     * This even will be raised before a UnitOfWorkChangeSet has been merged
     * The event property "UnitOfWorkChangeSet" is the change set.
     */
    void preMergeUnitOfWorkChangeSet(SessionEvent event);

    /**
     * PUBLIC:
     * This Event is raised before the session logs in.
     */
    void preLogin(SessionEvent event);

    /**
     * PUBLIC:
     * This Event is raised after the session logs in.
     */
    void postLogin(SessionEvent event);

    /**
     * PUBLIC:
     * This Event is raised before the session logs out.
     */
    void preLogout(SessionEvent event);

    /**
     * PUBLIC:
     * This Event is raised after the session logs out.
     */
    void postLogout(SessionEvent event);
}
