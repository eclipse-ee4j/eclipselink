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
package org.eclipse.persistence.internal.jpa;

import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metadata.xml.XMLEntityMappingsReader;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.oxm.XMLContext;
import org.eclipse.persistence.sessions.ClientSessionFactory;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.ServerSessionFactory;
import org.eclipse.persistence.sessions.SessionBrokerFactory;
import org.eclipse.persistence.sessions.SessionComponentRegistry;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityManagerSetupImplSessionClassTest {

    @AfterEach
    void cleanup() {
        while (SessionComponentRegistry.current() != null) {
            SessionComponentRegistry.exit();
        }
        SessionComponentRegistry.clearGlobal();
    }

    @Test
    void createRegistryDefaultUsesHistoricServerSession() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("default-class", "default-class");
        SessionComponentRegistry registry = setup.createRegistry(new HashMap<>(), getClass().getClassLoader());
        ServerSession session = registry.get(ServerSessionFactory.class).create(new Project(new DatabaseLogin()));
        assertEquals(ServerSession.class, session.getClass());
        assertEquals(SessionBroker.class, registry.get(SessionBrokerFactory.class).create().getClass());
    }

    @Test
    void createRegistrySelectsServerSessionSubclass() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("session-class", "session-class");
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, RecordingServerSession.class.getName());
        SessionComponentRegistry registry = setup.createRegistry(properties, getClass().getClassLoader());
        SessionComponentRegistry.enter(registry);
        try {
            ServerSession session = registry.get(ServerSessionFactory.class).create(new Project(new DatabaseLogin()));
            assertEquals(RecordingServerSession.class, session.getClass());
            SessionComponentRegistry.attach(session, registry);
            assertSame(registry, SessionComponentRegistry.forSession(session));
        } finally {
            SessionComponentRegistry.exit();
        }
    }

    @Test
    void createRegistrySelectsSessionBrokerSubclass() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("broker-class", "broker-class");
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_BROKER_CLASS, RecordingSessionBroker.class.getName());
        SessionComponentRegistry registry = setup.createRegistry(properties, getClass().getClassLoader());
        SessionBroker broker = registry.get(SessionBrokerFactory.class).create();
        assertEquals(RecordingSessionBroker.class, broker.getClass());
    }

    @Test
    void createRegistryBadClassThrows() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("bad-class", "bad-class");
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, "java.lang.String");
        ValidationException failure = assertThrows(ValidationException.class,
                () -> setup.createRegistry(properties, getClass().getClassLoader()));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
        assertTrue(failure.getMessage().contains("ServerSessionFactory"));
        assertTrue(failure.getMessage().contains("java.lang.String"));
    }

    @Test
    void createRegistryMissingClassThrows() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("missing-class", "missing-class");
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, "org.eclipse.persistence.testing.NoSuchSession3452");
        ValidationException failure = assertThrows(ValidationException.class,
                () -> setup.createRegistry(properties, getClass().getClassLoader()));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
        assertTrue(failure.getMessage().contains("org.eclipse.persistence.testing.NoSuchSession3452"));
    }

    @Test
    void createRegistryMissingConstructorThrows() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("no-ctor", "no-ctor");
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, NoCtorServerSession.class.getName());
        ValidationException failure = assertThrows(ValidationException.class,
                () -> setup.createRegistry(properties, getClass().getClassLoader()));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
        assertTrue(failure.getMessage().contains(NoCtorServerSession.class.getName()));
    }

    @Test
    void generatedNameIncludesEachComponentKey() {
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName("registry");
        Map<String, Object> connectionOnly = new HashMap<>();
        connectionOnly.put(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:registry");
        Map<String, Object> connectionAgain = new HashMap<>();
        connectionAgain.put(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:registry");
        String plain = EntityManagerSetupImpl.getOrBuildSessionName(connectionOnly, info, "registry");
        assertEquals(plain, EntityManagerSetupImpl.getOrBuildSessionName(connectionAgain, info, "registry"));
        assertFalse(plain.contains("eclipselink.session."));

        Map<String, Object> absent = new HashMap<>(connectionOnly);
        absent.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, null);
        assertEquals(plain, EntityManagerSetupImpl.getOrBuildSessionName(absent, info, "registry"));

        String[] keys = {
                PersistenceUnitProperties.SESSION_SERVER_CLASS,
                PersistenceUnitProperties.SESSION_BROKER_CLASS,
                PersistenceUnitProperties.SESSION_CLIENT_CLASS,
                PersistenceUnitProperties.SESSION_ISOLATED_CLIENT_CLASS,
                PersistenceUnitProperties.SESSION_EXCLUSIVE_ISOLATED_CLIENT_CLASS
        };
        String[] values = {
                RecordingServerSession.class.getName(),
                RecordingSessionBroker.class.getName(),
                RecordingClientSession.class.getName(),
                "isolated.Client",
                "exclusive.Client"
        };
        Map<String, Object> all = new HashMap<>(connectionOnly);
        for (int i = 0; i < keys.length; i++) {
            Map<String, Object> one = new HashMap<>(connectionOnly);
            one.put(keys[i], values[i]);
            String named = EntityManagerSetupImpl.getOrBuildSessionName(one, info, "registry");
            assertNotEquals(plain, named);
            assertTrue(named.contains("_" + keys[i] + "=" + values[i]), named);
            all.put(keys[i], values[i]);
        }
        String allName = EntityManagerSetupImpl.getOrBuildSessionName(all, info, "registry");
        int serverAt = allName.indexOf(keys[0]);
        int brokerAt = allName.indexOf(keys[1]);
        int clientAt = allName.indexOf(keys[2]);
        int isolatedAt = allName.indexOf(keys[3]);
        int exclusiveAt = allName.indexOf(keys[4]);
        assertTrue(serverAt >= 0 && serverAt < brokerAt && brokerAt < clientAt && clientAt < isolatedAt
                && isolatedAt < exclusiveAt, allName);

        Map<String, Object> same = new HashMap<>();
        same.put(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:registry");
        same.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        assertEquals(EntityManagerSetupImpl.getOrBuildSessionName(same, info, "registry"),
                EntityManagerSetupImpl.getOrBuildSessionName(new HashMap<>(same), info, "registry"));

        Map<String, Object> builtin = new HashMap<>(connectionOnly);
        builtin.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, ClientSession.class.getName());
        assertNotEquals(plain, EntityManagerSetupImpl.getOrBuildSessionName(builtin, info, "registry"));

        Map<String, Object> empty = new HashMap<>(connectionOnly);
        empty.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, "");
        String emptyName = EntityManagerSetupImpl.getOrBuildSessionName(empty, info, "registry");
        assertNotEquals(plain, emptyName);
        assertTrue(emptyName.contains("_" + PersistenceUnitProperties.SESSION_CLIENT_CLASS + "="), emptyName);

        Map<String, Object> invalid = new HashMap<>(connectionOnly);
        invalid.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, "java.lang.String");
        String invalidName = EntityManagerSetupImpl.getOrBuildSessionName(invalid, info, "registry");
        assertNotEquals(plain, invalidName);
        assertTrue(invalidName.contains("java.lang.String"), invalidName);
        assertFalse(plain.contains("java.lang.String"));

        SEPersistenceUnitInfo withPu = new SEPersistenceUnitInfo();
        withPu.setPersistenceUnitName("registry");
        Properties puProperties = new Properties();
        puProperties.setProperty(PersistenceUnitProperties.SESSION_CLIENT_CLASS, "from.pu.Client");
        withPu.setProperties(puProperties);
        String fromPu = EntityManagerSetupImpl.getOrBuildSessionName(new HashMap<>(), withPu, "registry");
        assertTrue(fromPu.contains("from.pu.Client"), fromPu);
        Map<String, Object> extended = new HashMap<>();
        extended.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, "from.extended.Client");
        String fromExtended = EntityManagerSetupImpl.getOrBuildSessionName(extended, withPu, "registry");
        assertTrue(fromExtended.contains("from.extended.Client"), fromExtended);
        assertFalse(fromExtended.contains("from.pu.Client"), fromExtended);

        Map<String, Object> explicitA = new HashMap<>();
        explicitA.put(PersistenceUnitProperties.SESSION_NAME, "explicit-a");
        explicitA.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        explicitA.put(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:registry");
        assertEquals("explicit-a", EntityManagerSetupImpl.getOrBuildSessionName(explicitA, info, "registry"));
        Map<String, Object> explicitB = new HashMap<>(explicitA);
        explicitB.put(PersistenceUnitProperties.SESSION_NAME, "explicit-b");
        assertEquals("explicit-b", EntityManagerSetupImpl.getOrBuildSessionName(explicitB, info, "registry"));
        Map<String, Object> plainExplicit = new HashMap<>();
        plainExplicit.put(PersistenceUnitProperties.SESSION_NAME, "explicit-a");
        assertEquals("explicit-a", EntityManagerSetupImpl.getOrBuildSessionName(plainExplicit, info, "registry"));
    }

    @Test
    void compositeNameIncludesBrokerAndMemberClient() {
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName("composite-pu");
        Properties pu = new Properties();
        pu.setProperty(PersistenceUnitProperties.COMPOSITE_UNIT, "true");
        info.setProperties(pu);

        Map<String, Object> plain = new HashMap<>();
        plain.put(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:registry");
        assertEquals("/composite-pu", EntityManagerSetupImpl.getOrBuildSessionName(plain, info, "composite-pu"));

        Map<String, Object> alpha = new HashMap<>();
        alpha.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, "alpha.Client");
        alpha.put("eclipselink.session.servers", "ignored.Server");
        Map<String, Object> zeta = new HashMap<>();
        zeta.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, "zeta.Server");
        Map<String, Object> members = new HashMap<>();
        members.put("zeta", zeta);
        members.put("alpha", alpha);
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:registry");
        properties.put(PersistenceUnitProperties.SESSION_BROKER_CLASS, "composite.Broker");
        properties.put(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES, members);
        String name = EntityManagerSetupImpl.getOrBuildSessionName(properties, info, "composite-pu");
        assertTrue(name.startsWith("/composite-pu_"), name);
        assertFalse(name.contains("jdbc"), name);
        assertTrue(name.contains("_" + PersistenceUnitProperties.SESSION_BROKER_CLASS + "=composite.Broker"), name);
        assertTrue(name.contains("_member.alpha." + PersistenceUnitProperties.SESSION_CLIENT_CLASS + "=alpha.Client"), name);
        assertTrue(name.contains("_member.zeta." + PersistenceUnitProperties.SESSION_SERVER_CLASS + "=zeta.Server"), name);
        assertFalse(name.contains("ignored.Server"), name);
        assertTrue(name.indexOf(PersistenceUnitProperties.SESSION_BROKER_CLASS) < name.indexOf("member.alpha."), name);
        assertTrue(name.indexOf("member.alpha.") < name.indexOf("member.zeta."), name);
    }

    @Test
    void deployedStateRejectsIncompatibleSecondFactory() throws Exception {
        EntityManagerSetupImpl setup = deployedSetup("shared-session");
        SEPersistenceUnitInfo info = (SEPersistenceUnitInfo) setup.getPersistenceUnitInfo();
        int initial = setup.getFactoryCount();

        assertNull(setup.predeploy(info, new HashMap<>()));
        assertEquals(initial + 1, setup.getFactoryCount());
        assertEquals(ServerSession.class, setup.getSession().getClass());

        Map<String, Object> connectionOnly = new HashMap<>();
        connectionOnly.put(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:registry");
        assertNull(setup.predeploy(info, connectionOnly));
        assertEquals(initial + 2, setup.getFactoryCount());
        assertEquals(ServerSession.class, setup.getSession().getClass());

        Map<String, Object> emptyClass = new HashMap<>();
        emptyClass.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, "");
        int beforeReject = setup.getFactoryCount();
        ValidationException emptyFailure = assertThrows(ValidationException.class, () -> setup.predeploy(info, emptyClass));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, emptyFailure.getErrorCode());
        assertEquals(beforeReject, setup.getFactoryCount());

        Map<String, Object> invalid = new HashMap<>();
        invalid.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, "java.lang.String");
        ValidationException invalidFailure = assertThrows(ValidationException.class, () -> setup.predeploy(info, invalid));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, invalidFailure.getErrorCode());
        assertTrue(invalidFailure.getMessage().contains("java.lang.String"), invalidFailure.getMessage());
        assertEquals(beforeReject, setup.getFactoryCount());
        assertEquals(ServerSession.class, setup.getSession().getClass());

        Map<String, Object> badMember = new HashMap<>();
        badMember.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, "java.lang.String");
        Map<String, Object> badMembers = new HashMap<>();
        badMembers.put("alpha", badMember);
        Map<String, Object> badMemberProperties = new HashMap<>();
        badMemberProperties.put(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES, badMembers);
        ValidationException memberFailure = assertThrows(ValidationException.class,
                () -> setup.predeploy(info, badMemberProperties));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, memberFailure.getErrorCode());
        assertEquals(beforeReject, setup.getFactoryCount());

        Map<String, Object> customClient = new HashMap<>();
        customClient.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        ValidationException clientFailure = assertThrows(ValidationException.class, () -> setup.predeploy(info, customClient));
        assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, clientFailure.getErrorCode());
        assertNull(clientFailure.getCause());
        assertTrue(clientFailure.getMessage().contains("shared-session"), clientFailure.getMessage());
        assertTrue(clientFailure.getMessage().contains(PersistenceUnitProperties.SESSION_CLIENT_CLASS), clientFailure.getMessage());
        assertTrue(clientFailure.getMessage().contains(RecordingClientSession.class.getName()), clientFailure.getMessage());
        assertTrue(clientFailure.getMessage().contains("default"), clientFailure.getMessage());
        assertEquals(beforeReject, setup.getFactoryCount());
        assertEquals(ServerSession.class, setup.getSession().getClass());

        Map<String, Object> customServer = new HashMap<>();
        customServer.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, RecordingServerSession.class.getName());
        ValidationException serverFailure = assertThrows(ValidationException.class, () -> setup.predeploy(info, customServer));
        assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, serverFailure.getErrorCode());
        assertTrue(serverFailure.getMessage().contains(PersistenceUnitProperties.SESSION_SERVER_CLASS), serverFailure.getMessage());
        assertTrue(serverFailure.getMessage().contains(RecordingServerSession.class.getName()), serverFailure.getMessage());
        assertTrue(serverFailure.getMessage().contains("default"), serverFailure.getMessage());
        assertEquals(beforeReject, setup.getFactoryCount());

        Map<String, Object> deployedClient = new HashMap<>();
        deployedClient.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        setup.installSessionComponentIdentity(deployedClient);
        Map<String, Object> matching = new HashMap<>();
        matching.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        assertNull(setup.predeploy(info, matching));
        int matched = setup.getFactoryCount();
        Map<String, Object> matchingCopy = new HashMap<>();
        matchingCopy.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        matchingCopy.put(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:other");
        assertNull(setup.predeploy(info, matchingCopy));
        assertEquals(matched + 1, setup.getFactoryCount());
        assertEquals(ServerSession.class, setup.getSession().getClass());

        Map<String, Object> serverAndClient = new HashMap<>();
        serverAndClient.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, RecordingServerSession.class.getName());
        serverAndClient.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        ValidationException firstKey = assertThrows(ValidationException.class, () -> setup.predeploy(info, serverAndClient));
        assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, firstKey.getErrorCode());
        assertTrue(firstKey.getMessage().contains(PersistenceUnitProperties.SESSION_SERVER_CLASS), firstKey.getMessage());
        assertTrue(firstKey.getMessage().contains("default"), firstKey.getMessage());
        assertTrue(firstKey.getMessage().contains(RecordingServerSession.class.getName()), firstKey.getMessage());
        assertEquals(matched + 1, setup.getFactoryCount());

        Map<String, Object> otherClient = new HashMap<>();
        otherClient.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, AlternateClientSession.class.getName());
        ValidationException changed = assertThrows(ValidationException.class, () -> setup.predeploy(info, otherClient));
        assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, changed.getErrorCode());
        assertTrue(changed.getMessage().contains(RecordingClientSession.class.getName()), changed.getMessage());
        assertTrue(changed.getMessage().contains(AlternateClientSession.class.getName()), changed.getMessage());
        assertEquals(matched + 1, setup.getFactoryCount());

        Map<String, Object> deployedMemberClient = new HashMap<>();
        deployedMemberClient.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, "a.Client");
        Map<String, Object> deployedMembers = new HashMap<>();
        deployedMembers.put("alpha", deployedMemberClient);
        Map<String, Object> deployedMember = new HashMap<>();
        deployedMember.put(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES, deployedMembers);
        setup.installSessionComponentIdentity(deployedMember);
        Map<String, Object> member = new HashMap<>();
        member.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        Map<String, Object> members = new HashMap<>();
        members.put("alpha", member);
        Map<String, Object> memberProperties = new HashMap<>();
        memberProperties.put(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES, members);
        ValidationException memberShare = assertThrows(ValidationException.class, () -> setup.predeploy(info, memberProperties));
        assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, memberShare.getErrorCode());
        assertTrue(memberShare.getMessage().contains("alpha"), memberShare.getMessage());
        assertTrue(memberShare.getMessage().contains(PersistenceUnitProperties.SESSION_CLIENT_CLASS), memberShare.getMessage());
        assertTrue(memberShare.getMessage().contains("a.Client"), memberShare.getMessage());
        assertTrue(memberShare.getMessage().contains(RecordingClientSession.class.getName()), memberShare.getMessage());
        assertEquals(matched + 1, setup.getFactoryCount());
        assertEquals(ServerSession.class, setup.getSession().getClass());
    }

    @Test
    void sharingMessageKeepsClassNameContainingMemberToken() {
        EntityManagerSetupImpl setup = deployedSetup("shared-session");
        SEPersistenceUnitInfo info = (SEPersistenceUnitInfo) setup.getPersistenceUnitInfo();
        Map<String, Object> deployed = new HashMap<>();
        deployed.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        setup.installSessionComponentIdentity(deployed);
        Map<String, Object> requested = new HashMap<>();
        requested.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, com.acme._member.Client.class.getName());
        int before = setup.getFactoryCount();
        ValidationException failure = assertThrows(ValidationException.class, () -> setup.predeploy(info, requested));
        assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, failure.getErrorCode());
        assertNull(failure.getCause());
        assertTrue(failure.getMessage().contains(PersistenceUnitProperties.SESSION_CLIENT_CLASS), failure.getMessage());
        assertTrue(failure.getMessage().contains(RecordingClientSession.class.getName()), failure.getMessage());
        assertTrue(failure.getMessage().contains("com.acme._member.Client"), failure.getMessage());
        assertFalse(failure.getMessage().contains(PersistenceUnitProperties.SESSION_SERVER_CLASS), failure.getMessage());
        assertEquals(before, setup.getFactoryCount());
        assertEquals(ServerSession.class, setup.getSession().getClass());
    }

    @Test
    void sharedNameUsesTheIncomingDescriptor() {
        String sessionName = "incoming-" + UUID.randomUUID();
        String puName = "registry-" + sessionName;
        EntityManagerFactoryImpl first = open(unit(puName, RecordingClientSession.class.getName()), sessionName);
        try {
            RuntimeException other = assertThrows(RuntimeException.class,
                    () -> open(unit(puName, AlternateClientSession.class.getName()), sessionName));
            assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, errorCode(other));
            RuntimeException invalid = assertThrows(RuntimeException.class,
                    () -> open(unit(puName, "java.lang.String"), sessionName));
            assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, errorCode(invalid));
            assertEquals(RecordingClientSession.class, clientType(first));
        } finally {
            first.close();
        }
    }

    @Test
    void generatedNameKeepsTheRequestedClient() {
        String puName = "registry-generated-" + UUID.randomUUID();
        EntityManagerFactoryImpl first = open(unit(puName, RecordingClientSession.class.getName()), null);
        EntityManagerFactoryImpl second = null;
        try {
            second = open(unit(puName, AlternateClientSession.class.getName()), null);
            assertEquals(RecordingClientSession.class, clientType(first));
            assertEquals(AlternateClientSession.class, clientType(second));
        } finally {
            if (second != null) {
                second.close();
            }
            first.close();
        }
    }

    @Test
    void refreshOfAGeneratedNameLeavesTheOriginalClientFree() {
        String puName = "registry-refresh-" + UUID.randomUUID();
        EntityManagerFactoryImpl first = open(unit(puName, RecordingClientSession.class.getName()), null);
        EntityManagerFactoryImpl again = null;
        try {
            String original = first.unwrap().getSetupImpl().getSessionName();
            first.refreshMetadata(Map.of(PersistenceUnitProperties.SESSION_CLIENT_CLASS, AlternateClientSession.class.getName()));
            assertEquals(AlternateClientSession.class, clientType(first));
            assertNotEquals(original, first.unwrap().getSetupImpl().getSessionName());
            again = open(unit(puName, RecordingClientSession.class.getName()), null);
            assertEquals(RecordingClientSession.class, clientType(again));
        } finally {
            if (again != null) {
                again.close();
            }
            first.close();
        }
    }

    @Test
    void failedApplicationLookupStillMatchesTheProviderClass() throws Exception {
        EntityManagerSetupImpl setup = deployedSetup("fallback-session");
        ClassLoader hiding = hidingLoader(RecordingClientSession.class.getName());
        ((SEPersistenceUnitInfo) setup.getPersistenceUnitInfo()).setClassLoader(hiding);
        Map<String, Object> client = new HashMap<>();
        client.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        setup.installSessionComponentIdentity(client);
        int matched = setup.getFactoryCount();
        assertNull(setup.predeploy(setup.getPersistenceUnitInfo(), new HashMap<>(client)));
        assertEquals(matched + 1, setup.getFactoryCount());

        byte[] bytes = classBytes(RecordingClientSession.class);
        try (CopyingLoader copying = new CopyingLoader(RecordingClientSession.class.getName(), bytes)) {
            SEPersistenceUnitInfo incoming = new SEPersistenceUnitInfo();
            incoming.setPersistenceUnitName("fallback-session");
            incoming.setClassLoader(copying);
            incoming.setProperties(new Properties());
            int before = setup.getFactoryCount();
            ValidationException failure = assertThrows(ValidationException.class,
                    () -> setup.predeploy(incoming, new HashMap<>(client)));
            assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, failure.getErrorCode());
            assertEquals(before, setup.getFactoryCount());
        }

        EntityManagerSetupImpl localFirst = deployedSetup("fallback-reverse");
        try (CopyingLoader local = new CopyingLoader(RecordingClientSession.class.getName(), bytes)) {
            ((SEPersistenceUnitInfo) localFirst.getPersistenceUnitInfo()).setClassLoader(local);
            localFirst.installSessionComponentIdentity(new HashMap<>(client));
            SEPersistenceUnitInfo providerIncoming = new SEPersistenceUnitInfo();
            providerIncoming.setPersistenceUnitName("fallback-reverse");
            providerIncoming.setClassLoader(hiding);
            providerIncoming.setProperties(new Properties());
            int beforeReverse = localFirst.getFactoryCount();
            ValidationException reverse = assertThrows(ValidationException.class,
                    () -> localFirst.predeploy(providerIncoming, new HashMap<>(client)));
            assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, reverse.getErrorCode());
            assertEquals(beforeReverse, localFirst.getFactoryCount());
        }
    }

    @Test
    void unloadableNameIsRejectedBeforeReuse() {
        EntityManagerSetupImpl setup = deployedSetup("missing-share");
        Map<String, Object> missing = new HashMap<>();
        missing.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, "no.such.Client");
        setup.installSessionComponentIdentity(missing);
        int before = setup.getFactoryCount();
        ValidationException failure = assertThrows(ValidationException.class,
                () -> setup.predeploy((SEPersistenceUnitInfo) setup.getPersistenceUnitInfo(), new HashMap<>(missing)));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
        assertEquals(before, setup.getFactoryCount());
        assertEquals(ServerSession.class, setup.getSession().getClass());
    }

    @Test
    void memberDescriptorSeparatesLoadersAndRejectsADifferentClass() throws Exception {
        Path jar = memberJar(RecordingClientSession.class.getName());
        Path missingJar = memberJar("no.such.Client");
        try (URLClassLoader firstLoader = new URLClassLoader(new URL[0], getClass().getClassLoader());
                URLClassLoader secondLoader = new URLClassLoader(new URL[0], getClass().getClassLoader())) {
            SEPersistenceUnitInfo first = compositeJar(jar, getClass().getClassLoader());
            String firstName = EntityManagerSetupImpl.getOrBuildSessionName(new HashMap<>(), first, "composite-pu");
            SEPersistenceUnitInfo otherLoader = compositeJar(jar, firstLoader);
            String otherName = EntityManagerSetupImpl.getOrBuildSessionName(new HashMap<>(), otherLoader, "composite-pu");
            assertTrue(firstName.contains(RecordingClientSession.class.getName()), firstName);
            assertTrue(firstName.contains("_loader="), firstName);
            assertNotEquals(firstName, otherName);
            assertEquals(firstName, EntityManagerSetupImpl.getOrBuildSessionName(new HashMap<>(), compositeJar(jar, getClass().getClassLoader()), "composite-pu"));

            Map<String, Object> explicit = new HashMap<>();
            explicit.put(PersistenceUnitProperties.SESSION_NAME, "explicit-member");
            assertEquals("explicit-member", EntityManagerSetupImpl.getOrBuildSessionName(explicit, otherLoader, "composite-pu"));

            EntityManagerSetupImpl setup = deployedSetup("explicit-member");
            setup.persistenceUnitInfo = first;
            int before = setup.getFactoryCount();
            assertNull(setup.predeploy(compositeJar(jar, getClass().getClassLoader()), new HashMap<>()));
            assertEquals(before + 1, setup.getFactoryCount());
            CopyingLoader copying = new CopyingLoader(RecordingClientSession.class.getName(), classBytes(RecordingClientSession.class));
            try {
                ValidationException different = assertThrows(ValidationException.class,
                        () -> setup.predeploy(compositeJar(jar, copying), new HashMap<>()));
                assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, different.getErrorCode());
                assertEquals(before + 1, setup.getFactoryCount());
            } finally {
                copying.close();
            }
            ValidationException missing = assertThrows(ValidationException.class,
                    () -> setup.predeploy(compositeJar(missingJar, secondLoader), new HashMap<>()));
            assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, missing.getErrorCode());
            assertEquals(before + 1, setup.getFactoryCount());
        } finally {
            Files.deleteIfExists(jar);
            Files.deleteIfExists(missingJar);
        }
    }

    @Test
    void compositeMemberPersistenceUnitClassDoesNotBlockSecondFactory() {
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName("composite-share");
        info.setClassLoader(getClass().getClassLoader());
        Properties pu = new Properties();
        pu.setProperty(PersistenceUnitProperties.COMPOSITE_UNIT, "true");
        info.setProperties(pu);
        Map<String, Object> caller = new HashMap<>();
        caller.put(PersistenceUnitProperties.WEAVING, "false");
        CompositeWithMemberClass setup = new CompositeWithMemberClass();
        assertNull(setup.predeploy(info, caller));
        AbstractSession session = setup.getSession();
        int count = setup.getFactoryCount();
        assertNull(setup.predeploy(info, new HashMap<>(caller)));
        assertEquals(count + 1, setup.getFactoryCount());
        assertSame(session, setup.getSession());
    }

    @Test
    void ormParserSessionDoesNotKeepUnitRegistry() {
        SessionComponentRegistry unit = SessionComponentRegistry.fromProperties(new HashMap<>(), getClass().getClassLoader());
        XMLEntityMappingsReader.clear();
        SessionComponentRegistry.enter(unit);
        try {
            XMLContext context = XMLEntityMappingsReader.getOrm4_0Project();
            AbstractSession parserSession = (AbstractSession) context.getSession(0);
            assertEquals(org.eclipse.persistence.internal.sessions.DatabaseSessionImpl.class, parserSession.getClass());
            assertSame(SessionComponentRegistry.defaults(), SessionComponentRegistry.forSession(parserSession));
            assertNotSame(unit, SessionComponentRegistry.forSession(parserSession));
            assertSame(unit, SessionComponentRegistry.current());
            ServerSession server = (ServerSession) new Project(new DatabaseLogin()).createServerSession();
            assertSame(unit, SessionComponentRegistry.forSession(server));
        } finally {
            SessionComponentRegistry.exit();
            XMLEntityMappingsReader.clear();
        }
    }

    private static EntityManagerFactoryImpl open(SEPersistenceUnitInfo info, String sessionName) {
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.WEAVING, "false");
        properties.put(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        if (sessionName != null) {
            properties.put(PersistenceUnitProperties.SESSION_NAME, sessionName);
        }
        return new DirectProvider().open(info, properties);
    }

    private static SEPersistenceUnitInfo unit(String name, String client) {
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName(name);
        info.setClassLoader(EntityManagerSetupImplSessionClassTest.class.getClassLoader());
        info.setNewTempClassLoader(info.getClassLoader());
        info.setExcludeUnlistedClasses(true);
        info.setPersistenceUnitRootUrl(EntityManagerSetupImplSessionClassTest.class.getProtectionDomain().getCodeSource().getLocation());
        Properties properties = new Properties();
        properties.setProperty(PersistenceUnitProperties.WEAVING, "false");
        properties.setProperty(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        if (client != null) {
            properties.setProperty(PersistenceUnitProperties.SESSION_CLIENT_CLASS, client);
        }
        info.setProperties(properties);
        return info;
    }

    private static Class<?> clientType(EntityManagerFactoryImpl factory) {
        ServerSession server = (ServerSession) factory.unwrap().getSetupImpl().getSession();
        ClientSession client = SessionComponentRegistry.forSession(server).get(ClientSessionFactory.class)
                .create(server, server.getDefaultConnectionPolicy(), new HashMap<>());
        return client.getClass();
    }

    private static int errorCode(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof ValidationException validation) {
                return validation.getErrorCode();
            }
        }
        throw new AssertionError(failure);
    }

    private static SEPersistenceUnitInfo compositeJar(Path jar, ClassLoader loader) throws Exception {
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName("composite-pu");
        info.setClassLoader(loader);
        info.setNewTempClassLoader(loader);
        info.setJarFileUrls(java.util.List.of(jar.toUri().toURL()));
        Properties properties = new Properties();
        properties.setProperty(PersistenceUnitProperties.COMPOSITE_UNIT, "true");
        properties.setProperty(PersistenceUnitProperties.WEAVING, "false");
        info.setProperties(properties);
        return info;
    }

    private static Path memberJar(String client) throws Exception {
        Path jar = Files.createTempFile("member-client-", ".jar");
        String xml = "<persistence xmlns=\"https://jakarta.ee/xml/ns/persistence\""
                + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\""
                + " xsi:schemaLocation=\"https://jakarta.ee/xml/ns/persistence https://jakarta.ee/xml/ns/persistence/persistence_4_0.xsd\""
                + " version=\"4.0\">"
                + "<persistence-unit name=\"member\" transaction-type=\"RESOURCE_LOCAL\">"
                + "<provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>"
                + "<exclude-unlisted-classes>true</exclude-unlisted-classes>"
                + "<properties>"
                + "<property name=\"eclipselink.composite-unit.member\" value=\"true\"/>"
                + "<property name=\"eclipselink.session.client\" value=\"" + client + "\"/>"
                + "</properties></persistence-unit></persistence>";
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("META-INF/persistence.xml"));
            out.write(xml.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jar;
    }

    private static byte[] classBytes(Class<?> type) throws Exception {
        String resource = type.getName().replace('.', '/') + ".class";
        try (InputStream in = type.getClassLoader().getResourceAsStream(resource)) {
            return in.readAllBytes();
        }
    }

    private static ClassLoader hidingLoader(String binaryName) {
        return new ClassLoader(EntityManagerSetupImplSessionClassTest.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (binaryName.equals(name)) {
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name, resolve);
            }
        };
    }

    private static EntityManagerSetupImpl deployedSetup(String name) {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl(name, name);
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName(name);
        info.setClassLoader(EntityManagerSetupImplSessionClassTest.class.getClassLoader());
        setup.persistenceUnitInfo = info;
        ServerSession session = new ServerSession(new Project(new DatabaseLogin()));
        session.setName(name);
        setup.session = session;
        setup.state = EntityManagerSetupImpl.STATE_DEPLOYED;
        setup.factoryCount = 1;
        return setup;
    }

    @Test
    void misspelledKeyDoesNotBind() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("misspelled", "misspelled");
        Map<String, Object> properties = new HashMap<>();
        properties.put("eclipselink.session.servers", RecordingServerSession.class.getName());
        SessionComponentRegistry registry = setup.createRegistry(properties, getClass().getClassLoader());
        ServerSession session = registry.get(ServerSessionFactory.class).create(new Project(new DatabaseLogin()));
        assertEquals(ServerSession.class, session.getClass());
    }

    static final class CompositeWithMemberClass extends EntityManagerSetupImpl {
        CompositeWithMemberClass() {
            super("composite-share", "composite-share");
        }

        @Override
        protected void predeployCompositeMembers(Map predeployProperties, ClassLoader tempClassLoader) {
            SEPersistenceUnitInfo member = new SEPersistenceUnitInfo();
            member.setPersistenceUnitName("member-a");
            Properties memberProperties = new Properties();
            memberProperties.setProperty(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
            member.setProperties(memberProperties);
            updateCompositeMembersProperties(Set.of(member), predeployProperties);
            this.compositeMemberEmSetupImpls = new LinkedHashSet<>();
        }
    }

    public static class RecordingClientSession extends ClientSession {
        public RecordingClientSession(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
            super(parent, connectionPolicy, properties);
        }
    }

    public static class AlternateClientSession extends ClientSession {
        public AlternateClientSession(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
            super(parent, connectionPolicy, properties);
        }
    }

    public static class RecordingServerSession extends ServerSession {
        public RecordingServerSession(Project project) {
            super(project);
        }

        public RecordingServerSession(Project project, int min, int max) {
            super(project, min, max);
        }

        public RecordingServerSession(Project project, int initial, int min, int max) {
            super(project, initial, min, max);
        }

        public RecordingServerSession(Project project, org.eclipse.persistence.sessions.server.ConnectionPolicy policy) {
            super(project, policy);
        }
    }

    public static class RecordingSessionBroker extends SessionBroker {
        public RecordingSessionBroker() {
            super();
        }

        public RecordingSessionBroker(Map sessionNames) {
            super(sessionNames);
        }
    }

    public static class NoCtorServerSession extends ServerSession {
        public NoCtorServerSession() {
            super();
        }
    }

    private static final class DirectProvider extends PersistenceProvider {
        private EntityManagerFactoryImpl open(SEPersistenceUnitInfo info, Map<String, Object> properties) {
            return createEntityManagerFactoryImpl(info, properties, false);
        }
    }

    private static final class CopyingLoader extends ClassLoader implements AutoCloseable {
        private final String binaryName;
        private final byte[] bytes;

        private CopyingLoader(String binaryName, byte[] bytes) {
            super(EntityManagerSetupImplSessionClassTest.class.getClassLoader());
            this.binaryName = binaryName;
            this.bytes = bytes;
        }

        @Override
        public void close() {
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!binaryName.equals(name)) {
                return super.loadClass(name, resolve);
            }
            synchronized (this) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    loaded = defineClass(name, bytes, 0, bytes.length);
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
        }
    }
}
