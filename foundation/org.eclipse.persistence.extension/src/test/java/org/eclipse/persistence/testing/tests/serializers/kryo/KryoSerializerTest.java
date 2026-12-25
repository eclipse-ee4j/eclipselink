/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation
package org.eclipse.persistence.testing.tests.serializers.kryo;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Registration;
import com.esotericsoftware.kryo.io.Output;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.identitymaps.CacheId;
import org.eclipse.persistence.internal.sessions.CollectionChangeRecord;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.DirectToFieldChangeRecord;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.ObjectReferenceChangeRecord;
import org.eclipse.persistence.internal.sessions.UnitOfWorkChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.internal.sessions.coordination.ConnectToHostCommand;
import org.eclipse.persistence.internal.sessions.remote.Transporter;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.queries.ReportQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.coordination.MergeChangeSetCommand;
import org.eclipse.persistence.sessions.coordination.ServiceId;
import org.eclipse.persistence.sessions.serializers.JavaSerializer;
import org.eclipse.persistence.sessions.serializers.kryo.KryoSerializer;
import org.junit.Assert;
import org.junit.Test;

/**
 * Kryo registration stays required. Trusted classes share one id across threads.
 * The writer in the rejection test is a separate permissive Kryo, because the
 * product Kryo rejects an unregistered class while writing.
 * Nested application types beyond the mapped class need {@link KryoSerializer#register(Class)};
 * primitive arrays are registered automatically.
 * Remote sessions register descriptor classes by class name, so order in the
 * descriptor map cannot swap two types. Cache coordination includes a
 * direct-to-field change, and a remote read-all query can round-trip with
 * its vector result.
 */
public class KryoSerializerTest {

    private static final int PAYLOAD_ID = 100;

    /**
     * Application type registered for a mapped value.
     */
    public static class Payload {
        public String label;

        public Payload() {
        }

        public Payload(String label) {
            this.label = label;
        }
    }

    /**
     * Application type that product Kryo must not accept.
     */
    public static class UnregisteredPayload {
        public String value = "test";

        public UnregisteredPayload() {
        }
    }

    /**
     * Mapped value with a primitive array field. byte[] is auto-registered;
     * BinaryPayload itself is the mapped type passed to initialize.
     */
    public static class BinaryPayload {
        public byte[] content = new byte[] {2, 4, 6};

        public BinaryPayload() {
        }
    }

    /**
     * Same fields as {@link Supplier}. Opposite registration order must still
     * come back as this class.
     */
    public static class Customer {
        public int id;
        public String name;

        public Customer() {
        }
    }

    /**
     * Same fields as {@link Customer}. A swapped Kryo id would decode a
     * customer value as this class.
     */
    public static class Supplier {
        public int id;
        public String name;

        public Supplier() {
        }
    }

    @Test
    public void testRegistrationRequired() {
        KryoSerializer serializer = new KryoSerializer();
        Kryo kryo = (Kryo) serializer.getKryo();
        Assert.assertTrue(kryo.isRegistrationRequired());
    }

    @Test
    public void testSerializeRejectsUnregisteredClass() {
        KryoSerializer serializer = new KryoSerializer();
        try {
            serializer.serialize(new UnregisteredPayload(), null);
            Assert.fail("unregistered class was written");
        } catch (RuntimeException thrown) {
            assertUnregistered(thrown, UnregisteredPayload.class);
        }
    }

    @Test
    public void testDeserializeRejectsPermissiveClassNameBytes() throws Exception {
        byte[] input = classNameBytes(new UnregisteredPayload());
        KryoSerializer serializer = new KryoSerializer();
        try {
            Object result = serializer.deserialize(input, null);
            Assert.fail("unregistered class came back from deserialize: " + result);
        } catch (RuntimeException thrown) {
            assertUnregistered(thrown, UnregisteredPayload.class);
        }
    }

    @Test
    public void testBuiltInStringRoundTrip() {
        KryoSerializer serializer = new KryoSerializer();
        Assert.assertEquals("abc", serializer.deserialize(serializer.serialize("abc", null), null));
    }

    @Test
    public void testMappedStringRoundTrip() {
        KryoSerializer serializer = new KryoSerializer();
        serializer.initialize(String.class, null, null);
        Assert.assertEquals("text", serializer.deserialize(serializer.serialize("text", null), null));
    }

    @Test
    public void testMappedValueRoundTripAndPreviouslyStoredBytes() throws Exception {
        KryoSerializer serializer = new KryoSerializer();
        serializer.initialize(Payload.class, null, null);
        serializer.initialize(Payload.class, null, null);

        Payload mapped = (Payload) serializer.deserialize(serializer.serialize(new Payload("mapped"), null), null);
        Assert.assertEquals("mapped", mapped.label);
        Assert.assertNotNull(((Kryo) serializer.getKryo()).getRegistration(Payload.class));

        Payload previous = (Payload) serializer.deserialize(classNameBytes(new Payload("previous")), null);
        Assert.assertEquals("previous", previous.label);
    }

    @Test
    public void testConsecutiveLegacyValues() throws Exception {
        KryoSerializer serializer = new KryoSerializer();
        serializer.initialize(Payload.class, null, null);
        Assert.assertEquals("one", ((Payload) serializer.deserialize(classNameBytes(new Payload("one")), null)).label);
        Assert.assertEquals("two", ((Payload) serializer.deserialize(classNameBytes(new Payload("two")), null)).label);
    }

    @Test
    public void testIndependentReadAfterUnregistered() throws Exception {
        KryoSerializer serializer = new KryoSerializer();
        serializer.initialize(Payload.class, null, null);
        try {
            serializer.deserialize(classNameBytes(new UnregisteredPayload()), null);
            Assert.fail("unregistered class came back from deserialize");
        } catch (RuntimeException thrown) {
            assertUnregistered(thrown, UnregisteredPayload.class);
        }
        Assert.assertEquals("known",
                ((Payload) serializer.deserialize(classNameBytes(new Payload("known")), null)).label);
    }

    @Test
    public void testNewValueRoundTripTwice() {
        KryoSerializer serializer = new KryoSerializer();
        serializer.initialize(Payload.class, null, null);
        for (String text : new String[] {"one", "two"}) {
            Assert.assertEquals(text,
                    ((Payload) serializer.deserialize(serializer.serialize(new Payload(text), null), null)).label);
        }
    }

    @Test
    public void testMappedBinaryPayloadRoundTrip() {
        KryoSerializer serializer = new KryoSerializer();
        serializer.initialize(BinaryPayload.class, null, null);
        BinaryPayload result = (BinaryPayload) serializer.deserialize(
                serializer.serialize(new BinaryPayload(), null), null);
        Assert.assertArrayEquals(new byte[] {2, 4, 6}, result.content);
    }

    @Test
    public void testCacheCoordinationCommandRoundTrip() throws Exception {
        KryoSerializer serializer = new KryoSerializer();
        serializer.initialize(UnitOfWorkChangeSet.class, null, null);
        serializer.initialize(UnitOfWorkChangeSet.class, null, null);
        Kryo kryo = (Kryo) serializer.getKryo();
        Assert.assertNotNull(kryo.getRegistration(ServiceId.class));
        Assert.assertNotNull(kryo.getRegistration(MergeChangeSetCommand.class));
        Assert.assertNotNull(kryo.getRegistration(ConnectToHostCommand.class));
        Assert.assertNotNull(kryo.getRegistration(UnitOfWorkChangeSet.class));
        Assert.assertNotNull(kryo.getRegistration(ObjectChangeSet.class));
        Assert.assertNotNull(kryo.getRegistration(DirectToFieldChangeRecord.class));
        Assert.assertNull(kryo.getClassResolver().getRegistration(Payload.class));

        int serviceId = kryo.getRegistration(ServiceId.class).getId();
        Assert.assertEquals(serviceId + 1, kryo.getRegistration(MergeChangeSetCommand.class).getId());
        Assert.assertEquals(serviceId + 2, kryo.getRegistration(ConnectToHostCommand.class).getId());
        Assert.assertEquals(serviceId + 3, kryo.getRegistration(UnitOfWorkChangeSet.class).getId());
        Assert.assertEquals(serviceId + 4, kryo.getRegistration(ObjectChangeSet.class).getId());
        Assert.assertEquals(serviceId + 5, kryo.getRegistration(DirectToFieldChangeRecord.class).getId());
        Assert.assertTrue(serviceId >= KryoSerializer.FRAMEWORK_REGISTRATION_ID);

        MergeChangeSetCommand command = command("channel", "id", "url");
        byte[] bytes = (byte[]) JavaSerializer.serializeRemote(serializer, command, null);
        MergeChangeSetCommand result = (MergeChangeSetCommand) JavaSerializer.deserializeRemoteCommand(serializer, bytes, null);
        Assert.assertEquals("channel", result.getServiceId().getChannel());
        Assert.assertEquals("id", result.getServiceId().getId());
        Assert.assertEquals("url", result.getServiceId().getURL());

        MergeChangeSetCommand stored = (MergeChangeSetCommand) serializer.deserialize(classNameBytes(command), null);
        Assert.assertEquals("id", stored.getServiceId().getId());

        ConnectToHostCommand connect = new ConnectToHostCommand();
        connect.setServiceId(new ServiceId("channel", "id", "url"));
        ConnectToHostCommand connectResult = (ConnectToHostCommand) serializer.deserialize(serializer.serialize(connect, null), null);
        Assert.assertEquals("url", connectResult.getServiceId().getURL());
    }

    @Test
    public void testPopulatedInvalidationRoundTrip() throws Exception {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Payload.class);
        UnitOfWorkChangeSet uow = new UnitOfWorkChangeSet();
        ObjectChangeSet change = new ObjectChangeSet(7L, descriptor, null, uow, false);
        change.setSynchronizationType(ClassDescriptor.INVALIDATE_CHANGED_OBJECTS);
        uow.getAllChangeSets().put(change, change);

        MergeChangeSetCommand command = new MergeChangeSetCommand();
        command.setServiceId(new ServiceId("channel", "id", "url"));
        command.setChangeSet(uow);

        KryoSerializer sender = new KryoSerializer();
        sender.initialize(UnitOfWorkChangeSet.class, null, null);
        KryoSerializer receiver = new KryoSerializer();
        receiver.initialize(UnitOfWorkChangeSet.class, null, null);

        byte[] bytes = (byte[]) JavaSerializer.serializeRemote(sender, command, null);
        MergeChangeSetCommand read = (MergeChangeSetCommand) JavaSerializer.deserializeRemoteCommand(receiver, bytes, null);
        Assert.assertEquals(1, read.getChangeSet(null).getAllChangeSets().size());
        Assert.assertEquals(7L, read.getChangeSet(null).getAllChangeSets().keySet().iterator().next().getId());
    }

    @Test
    public void testMappedRemoteSessionValue() {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Payload.class);
        session.getProject().addDescriptor(descriptor);
        KryoSerializer serializer = new KryoSerializer();
        session.setSerializer(serializer);
        serializer.initialize(null, null, session);

        Transporter transporter = new Transporter(new Payload("value"));
        transporter.prepare(session);
        transporter.expand(session);
        Assert.assertEquals("value", ((Payload) transporter.getObject()).label);
    }

    @Test
    public void reverseDescriptorOrder() {
        Customer value = new Customer();
        value.name = "Ann";
        DatabaseSessionImpl sender = remoteSession(Customer.class, Supplier.class);
        DatabaseSessionImpl receiver = remoteSession(Supplier.class, Customer.class);
        Assert.assertEquals(registrationId(sender, Customer.class), registrationId(receiver, Customer.class));
        Assert.assertEquals(registrationId(sender, Supplier.class), registrationId(receiver, Supplier.class));
        Object result = transport(sender, receiver, value);
        Assert.assertEquals(Customer.class, result.getClass());
        Assert.assertEquals("Ann", ((Customer) result).name);
    }

    @Test
    public void matchingDescriptorOrder() {
        Customer value = new Customer();
        value.name = "Ann";
        Object result = transport(remoteSession(Customer.class, Supplier.class),
                remoteSession(Customer.class, Supplier.class), value);
        Assert.assertEquals(Customer.class, result.getClass());
        Assert.assertEquals("Ann", ((Customer) result).name);
    }

    @Test
    public void remoteQuery() {
        Object result = transport(remoteSession(Customer.class, Supplier.class),
                remoteSession(Customer.class, Supplier.class), new ReadAllQuery(Customer.class));
        Assert.assertEquals(Customer.class, ((ReadAllQuery) result).getReferenceClass());
    }

    @Test
    public void remoteQueriesKeepApplicationIdsFree() {
        KryoSerializer fresh = new KryoSerializer();
        fresh.register(Payload.class, KryoSerializer.FIRST_REGISTRATION_ID);
        Assert.assertEquals(KryoSerializer.FIRST_REGISTRATION_ID,
                ((Kryo) fresh.getKryo()).getRegistration(Payload.class).getId());
        Assert.assertTrue(((Kryo) fresh.getKryo()).getRegistration(boolean[].class).getId()
                >= KryoSerializer.FRAMEWORK_REGISTRATION_ID);

        DatabaseSessionImpl sender = remoteSession(Customer.class, Supplier.class);
        DatabaseSessionImpl receiver = remoteSession(Supplier.class, Customer.class);
        Kryo senderKryo = (Kryo) ((KryoSerializer) sender.getSerializer()).getKryo();
        Assert.assertTrue(senderKryo.getRegistration(Customer.class).getId()
                >= KryoSerializer.FRAMEWORK_REGISTRATION_ID);
        KryoSerializer application = new KryoSerializer();
        application.initialize(UnitOfWorkChangeSet.class, null, null);
        application.register(Payload.class);
        Assert.assertEquals(KryoSerializer.FIRST_REGISTRATION_ID,
                ((Kryo) application.getKryo()).getRegistration(Payload.class).getId());

        ReadObjectQuery byId = new ReadObjectQuery(Customer.class);
        byId.setSelectionId(7);
        ReadObjectQuery byIdCopy = (ReadObjectQuery) transport(sender, receiver, byId);
        Assert.assertEquals(Customer.class, byIdCopy.getReferenceClass());
        Assert.assertEquals(7, byIdCopy.getSelectionId());

        ReadAllQuery filtered = new ReadAllQuery(Customer.class);
        ExpressionBuilder builder = filtered.getExpressionBuilder();
        filtered.setSelectionCriteria(builder.get("id").equal(7).and(
                builder.get("name").equal(builder.getParameter("name"))));
        ReadAllQuery filteredCopy = (ReadAllQuery) transport(sender, receiver, filtered);
        Assert.assertNotNull(filteredCopy.getSelectionCriteria());

        ReadAllQuery ordered = new ReadAllQuery(Customer.class);
        ordered.addAscendingOrdering("name");
        ReadAllQuery orderedCopy = (ReadAllQuery) transport(sender, receiver, ordered);
        Assert.assertEquals(1, orderedCopy.getOrderByExpressions().size());

        ReportQuery report = new ReportQuery(Customer.class, new ExpressionBuilder());
        report.addAttribute("id");
        ReportQuery reportCopy = (ReportQuery) transport(sender, receiver, report);
        Assert.assertEquals(Customer.class, reportCopy.getReferenceClass());
        Assert.assertEquals(1, reportCopy.getItems().size());
    }

    @Test
    public void testLegacyKryoIdTenRoundTrip() throws Exception {
        Kryo writer = new Kryo();
        Registration registration = writer.register(Payload.class);
        Assert.assertEquals(KryoSerializer.FIRST_REGISTRATION_ID, registration.getId());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Output output = new Output(bytes)) {
            writer.writeClassAndObject(output, new Payload("legacy"));
        }
        KryoSerializer reader = new KryoSerializer();
        reader.register(Payload.class, registration.getId());
        Assert.assertEquals("legacy",
                ((Payload) reader.deserialize(bytes.toByteArray(), null)).label);
    }

    @Test
    public void coordinationChanges() throws Exception {
        CacheId cacheId = new CacheId(new Object[] {1, 2});
        ObjectChangeSet invalidated = transferChange(cacheId, change -> {
            change.setSynchronizationType(ClassDescriptor.INVALIDATE_CHANGED_OBJECTS);
        });
        Assert.assertEquals(cacheId, invalidated.getId());

        ObjectChangeSet reference = transferChange(7, change -> {
            change.setSynchronizationType(ClassDescriptor.SEND_OBJECT_CHANGES);
            ObjectReferenceChangeRecord record = new ObjectReferenceChangeRecord(change);
            record.setAttribute("supplier");
            record.setNewValue(new ObjectChangeSet(8, descriptor(Supplier.class), null,
                    (UnitOfWorkChangeSet) change.getUOWChangeSet(), false));
            change.addChange(record);
        });
        Assert.assertEquals(8, ((ObjectReferenceChangeRecord) reference.getChanges().get(0)).getNewValue().getId());

        ObjectChangeSet collection = transferChange(7, change -> {
            change.setSynchronizationType(ClassDescriptor.SEND_OBJECT_CHANGES);
            ObjectChangeSet added = new ObjectChangeSet(8, descriptor(Supplier.class), null,
                    (UnitOfWorkChangeSet) change.getUOWChangeSet(), false);
            CollectionChangeRecord record = new CollectionChangeRecord(change);
            record.setAttribute("suppliers");
            record.getAddObjectList().put(added, added);
            change.addChange(record);
        });
        Assert.assertEquals(1, ((CollectionChangeRecord) collection.getChanges().get(0)).getAddObjectList().size());

        ObjectChangeSet dated = transferChange(7, change -> {
            change.setSynchronizationType(ClassDescriptor.SEND_OBJECT_CHANGES);
            DirectToFieldChangeRecord record = new DirectToFieldChangeRecord(change);
            record.setAttribute("updatedOn");
            record.setNewValue(new Timestamp(100));
            change.addChange(record);
        });
        Assert.assertEquals(new Timestamp(100),
                ((DirectToFieldChangeRecord) dated.getChanges().get(0)).getNewValue());

        Kryo kryo = (Kryo) coordination().getKryo();
        Assert.assertNotNull(kryo.getRegistration(BigDecimal.class));
        Assert.assertNotNull(kryo.getRegistration(Date.class));
        Assert.assertTrue(kryo.getRegistration(boolean[].class).getId() >= KryoSerializer.FRAMEWORK_REGISTRATION_ID);
    }

    @Test
    public void remoteResults() {
        DatabaseSessionImpl session = openDatabase();
        try {
            Object results = session.executeQuery(new ReadAllQuery(Customer.class));
            Transporter transporter = new Transporter(results);
            transporter.prepare(session);
            transporter.expand(session);
            List<?> received = (List<?>) transporter.getObject();
            Assert.assertEquals(1, received.size());
            Assert.assertEquals("Ann", ((Customer) received.get(0)).name);
        } finally {
            session.logout();
        }
    }

    @Test
    public void scalarChange() {
        DatabaseSessionImpl session = openDatabase();
        try {
            Assert.assertEquals(ClassDescriptor.SEND_OBJECT_CHANGES,
                    session.getDescriptor(Customer.class).getCacheSynchronizationType());
            UnitOfWorkImpl unitOfWork = session.acquireUnitOfWork();
            try {
                Customer customer = (Customer) unitOfWork.readObject(Customer.class);
                customer.name = "Updated";
                UnitOfWorkChangeSet changes = (UnitOfWorkChangeSet) unitOfWork.getCurrentChanges();
                MergeChangeSetCommand command = new MergeChangeSetCommand();
                command.setServiceId(new ServiceId("channel", "id", "url"));
                command.setChangeSet(changes.buildCacheCoordinationMergeChangeSet(session));
                byte[] bytes = (byte[]) JavaSerializer.serializeRemote(coordination(), command, session);
                MergeChangeSetCommand result = (MergeChangeSetCommand) JavaSerializer.deserializeRemoteCommand(
                        coordination(), bytes, session);
                ObjectChangeSet received = result.getChangeSet(session).getAllChangeSets().values().iterator().next();
                Assert.assertEquals(Integer.valueOf(7), received.getId());
                DirectToFieldChangeRecord record = (DirectToFieldChangeRecord) received.getChanges().get(0);
                Assert.assertEquals("name", record.getAttribute());
                Assert.assertEquals("Updated", record.getNewValue());
            } finally {
                unitOfWork.release();
            }
        } finally {
            session.logout();
        }
    }

    @Test
    public void testJavaSerializationOfSerializer() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ObjectOutputStream stream = new ObjectOutputStream(out)) {
            stream.writeObject(new KryoSerializer());
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            Assert.assertTrue(in.readObject() instanceof KryoSerializer);
        }
    }

    @Test
    public void testApplicationSerializerDoesNotWriteCacheCommand() {
        KryoSerializer serializer = new KryoSerializer();
        serializer.initialize(Payload.class, null, null);
        Assert.assertEquals("mapped",
                ((Payload) serializer.deserialize(serializer.serialize(new Payload("mapped"), null), null)).label);
        try {
            serializer.serialize(command("channel", "id", "url"), null);
            Assert.fail("cache command was written by an application serializer");
        } catch (RuntimeException thrown) {
            assertUnregistered(thrown, MergeChangeSetCommand.class);
        }
    }

    @Test
    public void testRegistrationIdIsVisibleOnAnotherThread() throws Exception {
        KryoSerializer serializer = new KryoSerializer();
        serializer.register(Payload.class, PAYLOAD_ID);
        byte[] bytes = (byte[]) serializer.serialize(new Payload("registered"), null);
        byte[] stored = classNameBytes(new Payload("previous"));
        Assert.assertEquals(PAYLOAD_ID, ((Kryo) serializer.getKryo()).getRegistration(Payload.class).getId());

        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            String[] labels = worker.submit(() -> {
                Payload written = (Payload) serializer.deserialize(bytes, null);
                Payload previous = (Payload) serializer.deserialize(stored, null);
                int id = ((Kryo) serializer.getKryo()).getRegistration(Payload.class).getId();
                return new String[] {written.label, previous.label, Integer.toString(id)};
            }).get();
            Assert.assertEquals("registered", labels[0]);
            Assert.assertEquals("previous", labels[1]);
            Assert.assertEquals(Integer.toString(PAYLOAD_ID), labels[2]);
        } catch (ExecutionException exception) {
            throw unwrap(exception);
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    public void testRegistrationAfterKryoCreationReachesANewThread() throws Exception {
        KryoSerializer serializer = new KryoSerializer();
        Kryo first = (Kryo) serializer.getKryo();
        serializer.register(Payload.class, PAYLOAD_ID);
        Assert.assertEquals(PAYLOAD_ID, first.getRegistration(Payload.class).getId());
        byte[] bytes = (byte[]) serializer.serialize(new Payload("later"), null);

        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            String label = worker.submit(() -> ((Payload) serializer.deserialize(bytes, null)).label).get();
            Assert.assertEquals("later", label);
        } catch (ExecutionException exception) {
            throw unwrap(exception);
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    public void testSecondRegistrationWithADifferentIdIsRejected() {
        KryoSerializer serializer = new KryoSerializer();
        serializer.register(Payload.class, PAYLOAD_ID);
        serializer.register(Payload.class, PAYLOAD_ID);
        try {
            serializer.register(Payload.class, PAYLOAD_ID + 1);
            Assert.fail("a second id was accepted");
        } catch (IllegalArgumentException rejected) {
            Assert.assertTrue(rejected.getMessage(), rejected.getMessage().contains(Integer.toString(PAYLOAD_ID)));
            Assert.assertTrue(rejected.getMessage(), rejected.getMessage().contains(Payload.class.getName()));
        }
        try {
            serializer.register(UnregisteredPayload.class, PAYLOAD_ID);
            Assert.fail("an id already in use was accepted");
        } catch (IllegalArgumentException rejected) {
            Assert.assertTrue(rejected.getMessage(), rejected.getMessage().contains(Payload.class.getName()));
        }
        Assert.assertEquals(PAYLOAD_ID, ((Kryo) serializer.getKryo()).getRegistration(Payload.class).getId());
        Assert.assertNull(((Kryo) serializer.getKryo()).getClassResolver().getRegistration(UnregisteredPayload.class));
        try {
            serializer.register(UnregisteredPayload.class, 1);
            Assert.fail("Kryo's id for String was reused");
        } catch (IllegalArgumentException rejected) {
            Assert.assertTrue(rejected.getMessage(), rejected.getMessage().contains("java.lang.String"));
        }

        KryoSerializer commands = new KryoSerializer();
        commands.initialize(UnitOfWorkChangeSet.class, null, null);
        int commandId = ((Kryo) commands.getKryo()).getRegistration(MergeChangeSetCommand.class).getId();
        commands.register(MergeChangeSetCommand.class, commandId);
        try {
            commands.register(MergeChangeSetCommand.class, commandId + 1);
            Assert.fail("a second command id was accepted");
        } catch (IllegalArgumentException rejected) {
            Assert.assertTrue(rejected.getMessage(), rejected.getMessage().contains(MergeChangeSetCommand.class.getName()));
        }
    }

    @Test
    public void testRegistrationsAreNotSharedAcrossSerializers() {
        KryoSerializer first = new KryoSerializer();
        first.register(Payload.class, PAYLOAD_ID);
        KryoSerializer second = new KryoSerializer();
        try {
            second.serialize(new Payload("other"), null);
            Assert.fail("registration leaked to another serializer");
        } catch (RuntimeException thrown) {
            assertUnregistered(thrown, Payload.class);
        }
    }

    private static RelationalDescriptor descriptor(Class<?> type) {
        RelationalDescriptor mapped = new RelationalDescriptor();
        mapped.setJavaClass(type);
        mapped.setTableName(type.getSimpleName());
        mapped.addPrimaryKeyFieldName("ID");
        mapped.addDirectMapping("id", "ID");
        mapped.addDirectMapping("name", "NAME");
        return mapped;
    }

    /**
     * Descriptor insertion order is fixed here. Product registration must not
     * follow that order, or the reversed session would assign different ids.
     */
    private static DatabaseSessionImpl remoteSession(Class<?>... types) {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        Map<Class<?>, ClassDescriptor> descriptors = new LinkedHashMap<>();
        for (Class<?> type : types) {
            descriptors.put(type, descriptor(type));
        }
        session.getProject().setDescriptors(descriptors);
        KryoSerializer serializer = new KryoSerializer();
        session.setSerializer(serializer);
        serializer.initialize(null, null, session);
        return session;
    }

    private static Object transport(DatabaseSessionImpl sender, DatabaseSessionImpl receiver, Object value) {
        Transporter transporter = new Transporter(value);
        transporter.prepare(sender);
        transporter.expand(receiver);
        return transporter.getObject();
    }

    private static int registrationId(DatabaseSessionImpl session, Class<?> type) {
        KryoSerializer serializer = (KryoSerializer) session.getSerializer();
        return ((Kryo) serializer.getKryo()).getRegistration(type).getId();
    }

    private static DatabaseSessionImpl openDatabase() {
        DatabaseLogin login = new DatabaseLogin(new H2Platform());
        login.setDriverClassName("org.h2.Driver");
        login.setConnectionString("jdbc:h2:mem:");
        DatabaseSessionImpl session = new DatabaseSessionImpl(login);
        session.getProject().addDescriptor(descriptor(Customer.class));
        session.getProject().addDescriptor(descriptor(Supplier.class));
        session.setSerializer(new KryoSerializer());
        session.login();
        session.executeNonSelectingSQL("CREATE TABLE CUSTOMER (ID INT PRIMARY KEY, NAME VARCHAR(40))");
        session.executeNonSelectingSQL("INSERT INTO CUSTOMER VALUES (7, 'Ann')");
        return session;
    }

    private static KryoSerializer coordination() {
        KryoSerializer serializer = new KryoSerializer();
        serializer.initialize(UnitOfWorkChangeSet.class, null, null);
        return serializer;
    }

    private static ObjectChangeSet transferChange(Object id, Consumer<ObjectChangeSet> fill) {
        UnitOfWorkChangeSet unitOfWork = new UnitOfWorkChangeSet();
        ObjectChangeSet change = new ObjectChangeSet(id, descriptor(Customer.class), null, unitOfWork, false);
        unitOfWork.getAllChangeSets().put(change, change);
        fill.accept(change);
        MergeChangeSetCommand command = new MergeChangeSetCommand();
        command.setServiceId(new ServiceId("channel", "id", "url"));
        command.setChangeSet(unitOfWork);
        KryoSerializer serializer = coordination();
        byte[] bytes = (byte[]) JavaSerializer.serializeRemote(serializer, command, null);
        MergeChangeSetCommand result = (MergeChangeSetCommand) JavaSerializer.deserializeRemoteCommand(
                serializer, bytes, null);
        return result.getChangeSet(null).getAllChangeSets().values().iterator().next();
    }

    private static MergeChangeSetCommand command(String channel, String id, String url) {
        MergeChangeSetCommand command = new MergeChangeSetCommand();
        command.setServiceId(new ServiceId(channel, id, url));
        return command;
    }

    /**
     * Bytes written with registration turned off, which is how older values stored a class name.
     */
    private static byte[] classNameBytes(Object value) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Kryo writer = new Kryo();
        writer.setRegistrationRequired(false);
        try (Output output = new Output(bytes)) {
            writer.writeClassAndObject(output, value);
        }
        return bytes.toByteArray();
    }

    private static void assertUnregistered(Throwable thrown, Class<?> type) {
        IllegalArgumentException rejected = illegalArgumentCause(thrown);
        if (rejected == null) {
            throw new AssertionError(thrown.toString(), thrown);
        }
        Assert.assertNotNull(rejected.getMessage());
        Assert.assertTrue(rejected.getMessage(), rejected.getMessage().contains("Class is not registered"));
        Assert.assertTrue(rejected.getMessage(), rejected.getMessage().contains(type.getName()));
    }

    /**
     * {@code serialize} wraps reflective failures, so the Kryo rejection is nested.
     */
    private static IllegalArgumentException illegalArgumentCause(Throwable thrown) {
        Throwable current = thrown;
        while (current != null) {
            if (current instanceof IllegalArgumentException illegalArgument) {
                return illegalArgument;
            }
            Throwable next = current.getCause();
            if (next == current) {
                return null;
            }
            current = next;
        }
        return null;
    }

    private static Exception unwrap(ExecutionException exception) {
        Throwable cause = exception.getCause();
        if (cause instanceof Exception nested) {
            return nested;
        }
        return exception;
    }
}
