/*
 * Copyright (c) 1998, 2023 Oracle and/or its affiliates. All rights reserved.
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
//       - documented how to write a custom broadcast transport, written with assistance from
//         Claude Code (Anthropic), per the Eclipse Foundation generative AI policy
package org.eclipse.persistence.sessions.coordination.broadcast;

import org.eclipse.persistence.internal.sessions.coordination.RemoteConnection;
import org.eclipse.persistence.sessions.coordination.DiscoveryManager;
import org.eclipse.persistence.sessions.coordination.RemoteCommandManager;
import org.eclipse.persistence.sessions.coordination.ServiceId;
import org.eclipse.persistence.sessions.coordination.TransportManager;

/**
 * <p>
 * <b>Purpose</b>: Base class transport manager for broadcasting RCM protocols: JMS and JGroups.
 * </p><p>
 * <b>Description</b>: The class doesn't use DiscoveryManager - instead
 * the class (and it's ancestors) implement createConnections method
 * that creates all the necessary connections. This method is called
 * by RemoteCommendManager during initialization.
 * </p><p>
 * <b>Custom transports</b>: extend this class to coordinate caches over a messaging system
 * that EclipseLink does not support, with one connection that publishes each message to
 * every member of the channel and receives the messages of the other members.
 * The connection extends the internal class
 * {@code org.eclipse.persistence.internal.sessions.coordination.broadcast.BroadcastRemoteConnection},
 * which can change between releases.
 * </p>
 * <ul>
 * <li>Give the transport a public no-argument constructor. It is then usable as the value of
 * the {@code eclipselink.cache.coordination.protocol} persistence unit property, in a
 * {@code sessions.xml} {@code user-defined-transport} element, or with
 * {@link RemoteCommandManager#setTransportManager(TransportManager)} before login.
 * <li>{@link #createLocalConnection()} creates the connection and sets {@code localConnection}.
 * Override {@link #createConnections()} to also put it into
 * {@code connectionsToExternalServices} under {@code rcm.getServiceId().getId()}: the remote
 * command manager sends commands only through the connections in that map.
 * <li>When a session commits, the remote command manager serializes each command with its
 * serializer and passes the bytes to the connection's {@code executeCommandInternal(Object)},
 * which publishes them.
 * <li>When a message arrives, the connection deserializes it with
 * {@link org.eclipse.persistence.sessions.serializers.JavaSerializer#deserializeRemoteCommand}
 * and passes the result to {@code processReceivedObject}, which ignores other channels and
 * runs the command. With the default {@code JavaSerializer}, that method applies EclipseLink's
 * deserialization filter; another serializer set with
 * {@link RemoteCommandManager#setSerializer} is called directly and must restrict its own input.
 * Never deserialize received bytes with a plain {@code ObjectInputStream}.
 * <li>At logout the remote command manager calls {@link #removeLocalConnection()} and then
 * closes every connection in {@code connectionsToExternalServices} ({@code closeInternal()}).
 * When the local connection is also in that map, {@code removeLocalConnection()} should only
 * clear the field, so that the connection is closed once.
 * </ul>
 * @author Andrei Ilitchev
 * @since OracleAS TopLink 11<i>g</i> (11.1.1)
 */
public abstract class BroadcastTransportManager extends TransportManager {

    // JNDI topic name
    protected String topicName;

    protected BroadcastTransportManager() {
        initialize();
    }

    protected BroadcastTransportManager(RemoteCommandManager rcm) {
        this.rcm = rcm;
        rcm.setTransportManager(this);
        initialize();
    }

    /**
     * ADVANCED:
     * BroadcastTransportManager doesn't use DiscoveryManager - instead RemoteCommandManager
     * calls createConnections method during initialization.
     */
    @Override
    public DiscoveryManager createDiscoveryManager() {
        return null;
    }

    /**
     * INTERNAL:
     * BroadcastTransportManager doesn't use DiscoveryManager
     * (createDiscoveryManager method returns null) therefore
     * this method called during RCM initialization to create all the necessary connections.
     * BroadcastTransportManager ancestors may need to override this method.
     */
    @Override
    public void createConnections() {
        createLocalConnection();
    }

    /**
     * INTERNAL:
     * No-op implementation of super abstract method since there is only one connection to a known topic.
     */
    @Override
    public RemoteConnection createConnection(ServiceId serviceId) {
        return null;
    }

    /**
     * INTERNAL:
     * Add a remote Connection to a remote service.
     */
    @Override
    public void addConnectionToExternalService(RemoteConnection connection) {
        // nothing to do
    }

    /**
     * INTERNAL:
     * Prepare receiving messages by registering this connection as a listener to the Subscriber.
     * This method is called by the remote command manager when this service should connect back
     * ('handshake') to the service from which this remote connection came.
     */
    @Override
    public void connectBackToRemote(RemoteConnection connection) throws Exception {
        // nothing to do
    }

    /**
     * PUBLIC:
     * Return the topic name that this TransportManager will be connecting to.
     */
    public String getTopicName() {
        return topicName;
    }

    /**
     * PUBLIC:
     * Configure the Topic name for the Topic that this TransportManager will be connecting to.
     * For some subclasses (JMS) this is a required setting and must be set;
     * for other (Oc4jJGroups) it's typically not set.
     */
    public void setTopicName(String newTopicName) {
        topicName = newTopicName;
    }
}
