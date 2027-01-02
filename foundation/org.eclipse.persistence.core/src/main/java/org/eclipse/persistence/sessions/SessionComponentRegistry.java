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

package org.eclipse.persistence.sessions;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.security.AccessController;
import java.security.PrivilegedActionException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.internal.security.PrivilegedGetConstructorFor;
import org.eclipse.persistence.internal.security.PrivilegedInvokeConstructor;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.DefaultExclusiveIsolatedClientSessionFactory;
import org.eclipse.persistence.internal.sessions.SessionComponentBinding;
import org.eclipse.persistence.internal.sessions.DefaultIsolatedClientSessionFactory;
import org.eclipse.persistence.internal.sessions.ExclusiveIsolatedClientSession;
import org.eclipse.persistence.internal.sessions.IsolatedClientSession;
import org.eclipse.persistence.oxm.XMLDescriptor;
import org.eclipse.persistence.sessions.broker.DefaultSessionBrokerFactory;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.DefaultClientSessionFactory;
import org.eclipse.persistence.sessions.server.DefaultServerSessionFactory;
import org.eclipse.persistence.sessions.server.ServerSession;

/**
 * Maps session-component roles to factories. {@link #get(Class)} never returns
 * null: an unset role resolves through the parent pointer to {@link #defaults()}.
 * Persistence-unit properties and {@link #register(Class, Object)} bind a
 * factory on one registry instance. They do not copy {@link #global()}.
 */
public final class SessionComponentRegistry {

    private static final SessionComponentRegistry DEFAULTS = createDefaults();
    private static volatile SessionComponentRegistry GLOBAL;
    private static final ThreadLocal<ArrayDeque<SessionComponentRegistry>> STACK = new ThreadLocal<>();
    private static final IdentityWeakTable<ClassDescriptor, SessionComponentRegistry> DESCRIPTORS = new IdentityWeakTable<>();

    private static final Class<?>[][] SERVER_CTORS = {
            { Project.class },
            { Project.class, int.class, int.class },
            { Project.class, int.class, int.class, int.class },
            { Project.class, ConnectionPolicy.class }
    };
    private static final Class<?>[][] BROKER_CTORS = {
            { },
            { Map.class }
    };
    private static final Class<?>[][] CLIENT_CTORS = {
            { ServerSession.class, ConnectionPolicy.class, Map.class }
    };

    private final SessionComponentRegistry parent;
    private final boolean mutable;
    private volatile Map<Class<?>, Object> factories;

    private SessionComponentRegistry(SessionComponentRegistry parent, boolean mutable) {
        this.parent = parent;
        this.mutable = mutable;
        this.factories = Map.of();
    }

    public static SessionComponentRegistry global() {
        SessionComponentRegistry existing = GLOBAL;
        if (existing != null) {
            return existing;
        }
        synchronized (SessionComponentRegistry.class) {
            if (GLOBAL == null) {
                SessionComponentRegistry created = new SessionComponentRegistry(DEFAULTS, true);
                created.reseedSystemProperties();
                GLOBAL = created;
            }
            return GLOBAL;
        }
    }

    public static SessionComponentRegistry defaults() {
        return DEFAULTS;
    }

    public static void clearGlobal() {
        SessionComponentRegistry existing = GLOBAL;
        if (existing != null) {
            existing.factories = Map.of();
        }
    }

    /**
     * Reads component-class system properties into this registry. Tests that
     * change a system property after the first {@link #global()} call
     * {@link #clearGlobal()} and then this method. Does not replace the
     * {@link #global()} instance. Immutable registries, including {@link #defaults()},
     * throw and keep their factories.
     */
    public void reseedSystemProperties() {
        if (!this.mutable) {
            throw ValidationException.invalidSessionComponentClass(SessionComponentRegistry.class.getSimpleName(),
                    "reseedSystemProperties", "defaults", null);
        }
        Map<String, String> properties = new HashMap<>();
        copySystemProperty(properties, PersistenceUnitProperties.SESSION_SERVER_CLASS);
        copySystemProperty(properties, PersistenceUnitProperties.SESSION_BROKER_CLASS);
        copySystemProperty(properties, PersistenceUnitProperties.SESSION_CLIENT_CLASS);
        copySystemProperty(properties, PersistenceUnitProperties.SESSION_ISOLATED_CLIENT_CLASS);
        copySystemProperty(properties, PersistenceUnitProperties.SESSION_EXCLUSIVE_ISOLATED_CLIENT_CLASS);
        SessionComponentRegistry seed = new SessionComponentRegistry(this.parent == null ? DEFAULTS : this.parent, true);
        applyKnownProperties(seed, properties, SessionComponentRegistry.class.getClassLoader());
        this.factories = seed.factories;
    }

    public static SessionComponentRegistry fromProperties(Map<?, ?> properties, ClassLoader loader) {
        SessionComponentRegistry registry = new SessionComponentRegistry(global(), true);
        applyKnownProperties(registry, properties, loader);
        return registry;
    }

    /**
     * Rejects an illegal component class name and does not bind a factory.
     * Member maps under {@code eclipselink.composite-unit.properties} are checked the same way.
     */
    public static void checkClassNames(Map<?, ?> properties, ClassLoader loader) {
        if (properties == null) {
            return;
        }
        checkKnownClassNames(properties, loader);
        Object members = properties.get(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES);
        if (!(members instanceof Map<?, ?> memberMap)) {
            return;
        }
        for (Object value : memberMap.values()) {
            if (value instanceof Map<?, ?> memberProperties) {
                checkKnownClassNames(memberProperties, loader);
            }
        }
    }

    public static SessionComponentRegistry childOf(SessionComponentRegistry parent) {
        if (parent == null) {
            throw ValidationException.invalidSessionComponentClass(SessionComponentRegistry.class.getSimpleName(),
                    "parent", "null", null);
        }
        return new SessionComponentRegistry(parent, true);
    }

    public <T> void register(Class<T> role, T factory) {
        if (!this.mutable) {
            throw ValidationException.invalidSessionComponentClass(role == null ? SessionComponentRegistry.class.getSimpleName() : role.getSimpleName(),
                    "register", factory == null ? "null" : factory.getClass().getName(), null);
        }
        if (role == null || factory == null || !role.isInstance(factory)) {
            throw ValidationException.invalidSessionComponentClass(role == null ? "null" : role.getSimpleName(),
                    "register", factory == null ? "null" : factory.getClass().getName(), null);
        }
        synchronized (this) {
            Map<Class<?>, Object> next = new HashMap<>(this.factories);
            next.put(role, factory);
            this.factories = Map.copyOf(next);
        }
    }

    public <T> T get(Class<T> role) {
        if (role == null) {
            throw ValidationException.invalidSessionComponentClass("null", "get", "null", null);
        }
        T factory = resolve(role);
        return bindToThis(role, factory);
    }

    public static SessionComponentRegistry forSession(AbstractSession session) {
        if (session == null) {
            throw ValidationException.invalidSessionComponentClass(SessionComponentRegistry.class.getSimpleName(),
                    "session", "null", null);
        }
        AbstractSession node = session;
        while (node != null) {
            SessionComponentRegistry found = SessionComponentBinding.get(node);
            if (found != null) {
                return found;
            }
            node = node.getParent();
        }
        SessionComponentRegistry registry = registryForUnattached(session);
        attach(session, registry);
        return registry;
    }

    public static SessionComponentRegistry forDescriptor(ClassDescriptor descriptor) {
        if (descriptor == null) {
            throw ValidationException.invalidSessionComponentClass(SessionComponentRegistry.class.getSimpleName(),
                    "descriptor", "null", null);
        }
        SessionComponentRegistry bound = DESCRIPTORS.get(descriptor);
        if (bound != null) {
            return bound;
        }
        if (descriptor instanceof XMLDescriptor) {
            bind(descriptor, defaults());
            return defaults();
        }
        SessionComponentRegistry registry = constructionRegistry();
        bind(descriptor, registry);
        return registry;
    }

    public static void attach(AbstractSession session, SessionComponentRegistry registry) {
        if (session == null || registry == null) {
            throw ValidationException.invalidSessionComponentClass(SessionComponentRegistry.class.getSimpleName(),
                    "attach", session == null ? "null" : session.getClass().getName(), null);
        }
        SessionComponentBinding.set(session, registry);
    }

    public static void detach(AbstractSession session) {
        if (session != null) {
            SessionComponentBinding.set(session, null);
        }
    }

    public static void bind(ClassDescriptor descriptor, SessionComponentRegistry registry) {
        if (descriptor == null || registry == null) {
            throw ValidationException.invalidSessionComponentClass(SessionComponentRegistry.class.getSimpleName(),
                    "bind", descriptor == null ? "null" : descriptor.getClass().getName(), null);
        }
        DESCRIPTORS.put(descriptor, registry);
    }

    public static void enter(SessionComponentRegistry registry) {
        if (registry == null) {
            throw ValidationException.invalidSessionComponentClass(SessionComponentRegistry.class.getSimpleName(),
                    "enter", "null", null);
        }
        ArrayDeque<SessionComponentRegistry> stack = STACK.get();
        if (stack == null) {
            stack = new ArrayDeque<>();
            STACK.set(stack);
        }
        stack.push(registry);
    }

    public static void exit() {
        ArrayDeque<SessionComponentRegistry> stack = STACK.get();
        if (stack == null || stack.isEmpty()) {
            return;
        }
        stack.pop();
        if (stack.isEmpty()) {
            STACK.remove();
        }
    }

    public static SessionComponentRegistry current() {
        ArrayDeque<SessionComponentRegistry> stack = STACK.get();
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        return stack.peek();
    }

    public static SessionComponentRegistry constructionRegistry() {
        SessionComponentRegistry active = current();
        return active != null ? active : global();
    }

    /**
     * Registry for a new top-level server or broker.
     * {@link #current()} when one is entered, otherwise a new child of {@link #global()}.
     */
    public static SessionComponentRegistry sessionConstructionRegistry() {
        SessionComponentRegistry active = current();
        if (active != null) {
            return active;
        }
        return childOf(global());
    }

    private static SessionComponentRegistry registryForUnattached(AbstractSession session) {
        SessionComponentRegistry active = current();
        if (session.getClass() == DatabaseSessionImpl.class && active != null && active != global()) {
            return defaults();
        }
        if (active != null) {
            return active;
        }
        return childOf(global());
    }

    private <T> T resolve(Class<T> role) {
        Object found = this.factories.get(role);
        if (found != null) {
            return role.cast(found);
        }
        if (this.parent != null) {
            return this.parent.resolve(role);
        }
        throw ValidationException.invalidSessionComponentClass(role.getSimpleName(), "get", role.getName(), null);
    }

    @SuppressWarnings("unchecked")
    private <T> T bindToThis(Class<T> role, T factory) {
        if (role == ServerSessionFactory.class) {
            return (T) new BoundServerSessionFactory(this, (ServerSessionFactory) factory);
        }
        if (role == SessionBrokerFactory.class) {
            return (T) new BoundSessionBrokerFactory(this, (SessionBrokerFactory) factory);
        }
        if (role == ClientSessionFactory.class) {
            return (T) new BoundClientSessionFactory(this, (ClientSessionFactory) factory);
        }
        if (role == IsolatedClientSessionFactory.class) {
            return (T) new BoundIsolatedClientSessionFactory(this, (IsolatedClientSessionFactory) factory);
        }
        if (role == ExclusiveIsolatedClientSessionFactory.class) {
            return (T) new BoundExclusiveIsolatedClientSessionFactory(this, (ExclusiveIsolatedClientSessionFactory) factory);
        }
        return factory;
    }

    private static SessionComponentRegistry createDefaults() {
        SessionComponentRegistry defaults = new SessionComponentRegistry(null, false);
        Map<Class<?>, Object> map = new HashMap<>();
        map.put(ServerSessionFactory.class, DefaultServerSessionFactory.INSTANCE);
        map.put(SessionBrokerFactory.class, DefaultSessionBrokerFactory.INSTANCE);
        map.put(ClientSessionFactory.class, DefaultClientSessionFactory.INSTANCE);
        map.put(IsolatedClientSessionFactory.class, DefaultIsolatedClientSessionFactory.INSTANCE);
        map.put(ExclusiveIsolatedClientSessionFactory.class, DefaultExclusiveIsolatedClientSessionFactory.INSTANCE);
        defaults.factories = Map.copyOf(map);
        return defaults;
    }

    private static void copySystemProperty(Map<String, String> properties, String key) {
        String value = PrivilegedAccessHelper.getSystemProperty(key);
        if (value != null) {
            properties.put(key, value);
        }
    }

    private static void applyKnownProperties(SessionComponentRegistry registry, Map<?, ?> properties, ClassLoader loader) {
        if (properties == null) {
            return;
        }
        applyClassName(registry, ServerSessionFactory.class, PersistenceUnitProperties.SESSION_SERVER_CLASS,
                ServerSession.class, SERVER_CTORS, properties, loader);
        applyClassName(registry, SessionBrokerFactory.class, PersistenceUnitProperties.SESSION_BROKER_CLASS,
                SessionBroker.class, BROKER_CTORS, properties, loader);
        applyClassName(registry, ClientSessionFactory.class, PersistenceUnitProperties.SESSION_CLIENT_CLASS,
                ClientSession.class, CLIENT_CTORS, properties, loader);
        applyClassName(registry, IsolatedClientSessionFactory.class, PersistenceUnitProperties.SESSION_ISOLATED_CLIENT_CLASS,
                IsolatedClientSession.class, CLIENT_CTORS, properties, loader);
        applyClassName(registry, ExclusiveIsolatedClientSessionFactory.class,
                PersistenceUnitProperties.SESSION_EXCLUSIVE_ISOLATED_CLIENT_CLASS,
                ExclusiveIsolatedClientSession.class, CLIENT_CTORS, properties, loader);
    }

    private static void checkKnownClassNames(Map<?, ?> properties, ClassLoader loader) {
        checkClassName(ServerSessionFactory.class, PersistenceUnitProperties.SESSION_SERVER_CLASS,
                ServerSession.class, SERVER_CTORS, properties, loader);
        checkClassName(SessionBrokerFactory.class, PersistenceUnitProperties.SESSION_BROKER_CLASS,
                SessionBroker.class, BROKER_CTORS, properties, loader);
        checkClassName(ClientSessionFactory.class, PersistenceUnitProperties.SESSION_CLIENT_CLASS,
                ClientSession.class, CLIENT_CTORS, properties, loader);
        checkClassName(IsolatedClientSessionFactory.class, PersistenceUnitProperties.SESSION_ISOLATED_CLIENT_CLASS,
                IsolatedClientSession.class, CLIENT_CTORS, properties, loader);
        checkClassName(ExclusiveIsolatedClientSessionFactory.class,
                PersistenceUnitProperties.SESSION_EXCLUSIVE_ISOLATED_CLIENT_CLASS,
                ExclusiveIsolatedClientSession.class, CLIENT_CTORS, properties, loader);
    }

    private static void checkClassName(Class<?> role, String propertyKey, Class<?> concreteType,
            Class<?>[][] constructors, Map<?, ?> properties, ClassLoader loader) {
        String className = componentClassName(properties, propertyKey);
        if (className == null) {
            return;
        }
        validateComponentClass(role, propertyKey, concreteType, constructors, className, loader);
    }

    private static void applyClassName(SessionComponentRegistry registry, Class<?> role, String propertyKey,
            Class<?> concreteType, Class<?>[][] constructors, Map<?, ?> properties, ClassLoader loader) {
        String className = componentClassName(properties, propertyKey);
        if (className == null) {
            return;
        }
        Class<?> loaded = validateComponentClass(role, propertyKey, concreteType, constructors, className, loader);
        Object factory = classNameFactory(role, loaded, propertyKey);
        Map<Class<?>, Object> next = new HashMap<>(registry.factories);
        next.put(role, factory);
        registry.factories = Map.copyOf(next);
    }

    private static String componentClassName(Map<?, ?> properties, String propertyKey) {
        Object raw = configuredValue(properties, propertyKey);
        if (raw == null) {
            return null;
        }
        return raw instanceof String ? (String) raw : String.valueOf(raw);
    }

    /** A Properties default is part of the requested value. Map.get does not see it. */
    private static Object configuredValue(Map<?, ?> properties, String propertyKey) {
        if (properties == null) {
            return null;
        }
        Object direct = properties.get(propertyKey);
        if (direct != null) {
            return direct;
        }
        if (properties instanceof java.util.Properties propertiesWithDefaults) {
            return propertiesWithDefaults.getProperty(propertyKey);
        }
        return null;
    }

    private static Class<?> validateComponentClass(Class<?> role, String propertyKey, Class<?> concreteType,
            Class<?>[][] constructors, String className, ClassLoader loader) {
        if (className.isEmpty() || className.indexOf(':') >= 0 || className.indexOf('/') >= 0 || className.indexOf('\\') >= 0) {
            throw ValidationException.invalidSessionComponentClass(role.getSimpleName(), propertyKey, className, null);
        }
        Class<?> loaded;
        try {
            loaded = loadComponentClass(className, loader);
        } catch (ClassNotFoundException exception) {
            throw ValidationException.invalidSessionComponentClass(role.getSimpleName(), propertyKey, className, exception);
        }
        if (!concreteType.isAssignableFrom(loaded)
                || !Modifier.isPublic(loaded.getModifiers())
                || Modifier.isAbstract(loaded.getModifiers())
                || loaded.isInterface()
                || loaded.isEnum()
                || loaded.isArray()
                || loaded.isPrimitive()) {
            throw ValidationException.invalidSessionComponentClass(role.getSimpleName(), propertyKey, className, null);
        }
        for (Class<?>[] parameterTypes : constructors) {
            try {
                loaded.getConstructor(parameterTypes);
            } catch (NoSuchMethodException exception) {
                throw ValidationException.invalidSessionComponentClass(role.getSimpleName(), propertyKey, className, exception);
            }
        }
        return loaded;
    }

    private static Object classNameFactory(Class<?> role, Class<?> loaded, String propertyKey) {
        if (role == ServerSessionFactory.class) {
            return new ClassNameServerSessionFactory(loaded.asSubclass(ServerSession.class), propertyKey);
        }
        if (role == SessionBrokerFactory.class) {
            return new ClassNameSessionBrokerFactory(loaded.asSubclass(SessionBroker.class), propertyKey);
        }
        if (role == ClientSessionFactory.class) {
            return new ClassNameClientSessionFactory(loaded.asSubclass(ClientSession.class), propertyKey);
        }
        if (role == IsolatedClientSessionFactory.class) {
            return new ClassNameIsolatedClientSessionFactory(loaded.asSubclass(IsolatedClientSession.class), propertyKey);
        }
        if (role == ExclusiveIsolatedClientSessionFactory.class) {
            return new ClassNameExclusiveIsolatedClientSessionFactory(loaded.asSubclass(ExclusiveIsolatedClientSession.class), propertyKey);
        }
        throw ValidationException.invalidSessionComponentClass(role.getSimpleName(), propertyKey, loaded.getName(), null);
    }

    /**
     * The application loader is first. This class's loader is used only after that loader misses.
     * A miss is not a loaded class.
     */
    public static Class<?> loadComponentClass(String className, ClassLoader loader) throws ClassNotFoundException {
        ClassLoader eclipselinkLoader = SessionComponentRegistry.class.getClassLoader();
        ClassNotFoundException last = null;
        if (loader != null) {
            try {
                return PrivilegedAccessHelper.getClassForName(className, false, loader);
            } catch (ClassNotFoundException notFound) {
                last = notFound;
            }
        }
        if (eclipselinkLoader != null && eclipselinkLoader != loader) {
            try {
                return PrivilegedAccessHelper.getClassForName(className, false, eclipselinkLoader);
            } catch (ClassNotFoundException notFound) {
                last = notFound;
            }
        }
        if (last != null) {
            throw last;
        }
        throw new ClassNotFoundException(className);
    }

    static <T> T invokePublicConstructor(Class<T> type, Class<?>[] parameterTypes, Object[] args, String role, String propertyKey) {
        try {
            Constructor<T> constructor;
            if (PrivilegedAccessHelper.shouldUsePrivilegedAccess()) {
                constructor = AccessController.doPrivileged(new PrivilegedGetConstructorFor<>(type, parameterTypes, false));
                return AccessController.doPrivileged(new PrivilegedInvokeConstructor<>(constructor, args));
            }
            constructor = PrivilegedAccessHelper.getConstructorFor(type, parameterTypes, false);
            return PrivilegedAccessHelper.invokeConstructor(constructor, args);
        } catch (PrivilegedActionException exception) {
            throw ValidationException.invalidSessionComponentClass(role, propertyKey, type.getName(), exception.getException());
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException | InvocationTargetException exception) {
            throw ValidationException.invalidSessionComponentClass(role, propertyKey, type.getName(), exception);
        }
    }

    private static void failClosed(Class<?> role, String propertyKey, Object constructed) {
        String className = constructed == null ? "null" : constructed.getClass().getName();
        throw ValidationException.invalidSessionComponentClass(role.getSimpleName(), propertyKey, className, null);
    }

    private static final class BoundServerSessionFactory implements ServerSessionFactory {
        private final SessionComponentRegistry registry;
        private final ServerSessionFactory delegate;

        BoundServerSessionFactory(SessionComponentRegistry registry, ServerSessionFactory delegate) {
            this.registry = registry;
            this.delegate = delegate;
        }

        @Override
        public ServerSession create(Project project) {
            return complete(() -> this.delegate.create(project));
        }

        @Override
        public ServerSession create(Project project, int min, int max) {
            return complete(() -> this.delegate.create(project, min, max));
        }

        @Override
        public ServerSession create(Project project, int initial, int min, int max) {
            return complete(() -> this.delegate.create(project, initial, min, max));
        }

        @Override
        public ServerSession create(Project project, ConnectionPolicy defaultConnectionPolicy) {
            return complete(() -> this.delegate.create(project, defaultConnectionPolicy));
        }

        private ServerSession complete(Supplier<ServerSession> constructor) {
            enter(this.registry);
            try {
                ServerSession session = constructor.get();
                if (!(session instanceof ServerSession)) {
                    failClosed(ServerSessionFactory.class, PersistenceUnitProperties.SESSION_SERVER_CLASS, session);
                }
                attach(session, this.registry);
                return session;
            } finally {
                exit();
            }
        }
    }

    private static final class BoundSessionBrokerFactory implements SessionBrokerFactory {
        private final SessionComponentRegistry registry;
        private final SessionBrokerFactory delegate;

        BoundSessionBrokerFactory(SessionComponentRegistry registry, SessionBrokerFactory delegate) {
            this.registry = registry;
            this.delegate = delegate;
        }

        @Override
        public SessionBroker create() {
            return complete(() -> this.delegate.create());
        }

        @Override
        public SessionBroker create(Map sessionNamesByClass) {
            return complete(() -> this.delegate.create(sessionNamesByClass));
        }

        private SessionBroker complete(Supplier<SessionBroker> constructor) {
            enter(this.registry);
            try {
                SessionBroker session = constructor.get();
                if (!(session instanceof SessionBroker)) {
                    failClosed(SessionBrokerFactory.class, PersistenceUnitProperties.SESSION_BROKER_CLASS, session);
                }
                attach(session, this.registry);
                return session;
            } finally {
                exit();
            }
        }
    }

    private static final class BoundClientSessionFactory implements ClientSessionFactory {
        private final SessionComponentRegistry registry;
        private final ClientSessionFactory delegate;

        BoundClientSessionFactory(SessionComponentRegistry registry, ClientSessionFactory delegate) {
            this.registry = registry;
            this.delegate = delegate;
        }

        @Override
        public ClientSession create(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
            enter(this.registry);
            try {
                ClientSession session = this.delegate.create(parent, connectionPolicy, properties);
                if (!(session instanceof ClientSession)) {
                    failClosed(ClientSessionFactory.class, PersistenceUnitProperties.SESSION_CLIENT_CLASS, session);
                }
                attach(session, this.registry);
                return session;
            } finally {
                exit();
            }
        }
    }

    private static final class BoundIsolatedClientSessionFactory implements IsolatedClientSessionFactory {
        private final SessionComponentRegistry registry;
        private final IsolatedClientSessionFactory delegate;

        BoundIsolatedClientSessionFactory(SessionComponentRegistry registry, IsolatedClientSessionFactory delegate) {
            this.registry = registry;
            this.delegate = delegate;
        }

        @Override
        public IsolatedClientSession create(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
            enter(this.registry);
            try {
                IsolatedClientSession session = this.delegate.create(parent, connectionPolicy, properties);
                if (!(session instanceof IsolatedClientSession)) {
                    failClosed(IsolatedClientSessionFactory.class, PersistenceUnitProperties.SESSION_ISOLATED_CLIENT_CLASS, session);
                }
                attach(session, this.registry);
                return session;
            } finally {
                exit();
            }
        }
    }

    private static final class BoundExclusiveIsolatedClientSessionFactory implements ExclusiveIsolatedClientSessionFactory {
        private final SessionComponentRegistry registry;
        private final ExclusiveIsolatedClientSessionFactory delegate;

        BoundExclusiveIsolatedClientSessionFactory(SessionComponentRegistry registry, ExclusiveIsolatedClientSessionFactory delegate) {
            this.registry = registry;
            this.delegate = delegate;
        }

        @Override
        public ExclusiveIsolatedClientSession create(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
            enter(this.registry);
            try {
                ExclusiveIsolatedClientSession session = this.delegate.create(parent, connectionPolicy, properties);
                if (!(session instanceof ExclusiveIsolatedClientSession)) {
                    failClosed(ExclusiveIsolatedClientSessionFactory.class,
                            PersistenceUnitProperties.SESSION_EXCLUSIVE_ISOLATED_CLIENT_CLASS, session);
                }
                attach(session, this.registry);
                return session;
            } finally {
                exit();
            }
        }
    }

    private static final class ClassNameServerSessionFactory implements ServerSessionFactory {
        private final Class<? extends ServerSession> type;
        private final String propertyKey;

        ClassNameServerSessionFactory(Class<? extends ServerSession> type, String propertyKey) {
            this.type = type;
            this.propertyKey = propertyKey;
        }

        @Override
        public ServerSession create(Project project) {
            return invoke(new Class<?>[] { Project.class }, new Object[] { project });
        }

        @Override
        public ServerSession create(Project project, int min, int max) {
            return invoke(new Class<?>[] { Project.class, int.class, int.class }, new Object[] { project, min, max });
        }

        @Override
        public ServerSession create(Project project, int initial, int min, int max) {
            return invoke(new Class<?>[] { Project.class, int.class, int.class, int.class },
                    new Object[] { project, initial, min, max });
        }

        @Override
        public ServerSession create(Project project, ConnectionPolicy defaultConnectionPolicy) {
            return invoke(new Class<?>[] { Project.class, ConnectionPolicy.class },
                    new Object[] { project, defaultConnectionPolicy });
        }

        private ServerSession invoke(Class<?>[] parameterTypes, Object[] args) {
            return invokePublicConstructor(this.type, parameterTypes, args, ServerSessionFactory.class.getSimpleName(),
                    this.propertyKey);
        }
    }

    private static final class ClassNameSessionBrokerFactory implements SessionBrokerFactory {
        private final Class<? extends SessionBroker> type;
        private final String propertyKey;

        ClassNameSessionBrokerFactory(Class<? extends SessionBroker> type, String propertyKey) {
            this.type = type;
            this.propertyKey = propertyKey;
        }

        @Override
        public SessionBroker create() {
            return invokePublicConstructor(this.type, new Class<?>[] {}, new Object[] {},
                    SessionBrokerFactory.class.getSimpleName(), this.propertyKey);
        }

        @Override
        public SessionBroker create(Map sessionNamesByClass) {
            return invokePublicConstructor(this.type, new Class<?>[] { Map.class }, new Object[] { sessionNamesByClass },
                    SessionBrokerFactory.class.getSimpleName(), this.propertyKey);
        }
    }

    private static final class ClassNameClientSessionFactory implements ClientSessionFactory {
        private final Class<? extends ClientSession> type;
        private final String propertyKey;

        ClassNameClientSessionFactory(Class<? extends ClientSession> type, String propertyKey) {
            this.type = type;
            this.propertyKey = propertyKey;
        }

        @Override
        public ClientSession create(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
            return invokePublicConstructor(this.type,
                    new Class<?>[] { ServerSession.class, ConnectionPolicy.class, Map.class },
                    new Object[] { parent, connectionPolicy, properties },
                    ClientSessionFactory.class.getSimpleName(), this.propertyKey);
        }
    }

    private static final class ClassNameIsolatedClientSessionFactory implements IsolatedClientSessionFactory {
        private final Class<? extends IsolatedClientSession> type;
        private final String propertyKey;

        ClassNameIsolatedClientSessionFactory(Class<? extends IsolatedClientSession> type, String propertyKey) {
            this.type = type;
            this.propertyKey = propertyKey;
        }

        @Override
        public IsolatedClientSession create(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
            return invokePublicConstructor(this.type,
                    new Class<?>[] { ServerSession.class, ConnectionPolicy.class, Map.class },
                    new Object[] { parent, connectionPolicy, properties },
                    IsolatedClientSessionFactory.class.getSimpleName(), this.propertyKey);
        }
    }

    private static final class ClassNameExclusiveIsolatedClientSessionFactory implements ExclusiveIsolatedClientSessionFactory {
        private final Class<? extends ExclusiveIsolatedClientSession> type;
        private final String propertyKey;

        ClassNameExclusiveIsolatedClientSessionFactory(Class<? extends ExclusiveIsolatedClientSession> type, String propertyKey) {
            this.type = type;
            this.propertyKey = propertyKey;
        }

        @Override
        public ExclusiveIsolatedClientSession create(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
            return invokePublicConstructor(this.type,
                    new Class<?>[] { ServerSession.class, ConnectionPolicy.class, Map.class },
                    new Object[] { parent, connectionPolicy, properties },
                    ExclusiveIsolatedClientSessionFactory.class.getSimpleName(), this.propertyKey);
        }
    }

    private static final class IdentityWeakTable<K, V> {
        private final Object lock = new Object();
        private final ReferenceQueue<K> queue = new ReferenceQueue<>();
        private final HashMap<IdentityKey<K>, V> table = new HashMap<>();

        V get(K key) {
            if (key == null) {
                return null;
            }
            synchronized (this.lock) {
                expunge();
                return this.table.get(new IdentityKey<>(key, null));
            }
        }

        void put(K key, V value) {
            synchronized (this.lock) {
                expunge();
                this.table.put(new IdentityKey<>(key, this.queue), value);
            }
        }

        void remove(K key) {
            if (key == null) {
                return;
            }
            synchronized (this.lock) {
                expunge();
                this.table.remove(new IdentityKey<>(key, null));
            }
        }

        private void expunge() {
            for (Object collected = this.queue.poll(); collected != null; collected = this.queue.poll()) {
                this.table.remove(collected);
            }
        }
    }

    private static final class IdentityKey<K> extends WeakReference<K> {
        private final int hash;

        IdentityKey(K referent, ReferenceQueue<K> queue) {
            super(referent, queue);
            this.hash = System.identityHashCode(referent);
        }

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(Object other) {
            if (other == this) {
                return true;
            }
            if (!(other instanceof IdentityKey<?> key)) {
                return false;
            }
            K referent = get();
            Object otherReferent = key.get();
            return referent != null && referent == otherReferent;
        }
    }
}
