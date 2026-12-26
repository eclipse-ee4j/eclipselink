/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2018, 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.test.modelgen;

import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metadata.MetadataLogger;
import org.eclipse.persistence.internal.jpa.modelgen.MetadataMirrorFactory;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnit;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnitReader;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.junit.Assert;
import org.junit.Test;

import javax.annotation.processing.ProcessingEnvironment;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tests for the additions of Jakarta Persistence 4.0.
 */
public class TestProcessor40 extends ProcessorTestBase {

    @Test
    public void testPackageDescriptorsInPersistenceXml() {
        String descriptor = """
                        <persistence xmlns="https://jakarta.ee/xml/ns/persistence" version="4.0">
                            <persistence-unit name="packages">
                                <class>example.Entity</class>
                                <package-descriptor>example.metadata</package-descriptor>
                                <package-descriptor>example.metadata</package-descriptor>
                                <package-descriptor>example.other</package-descriptor>
                            </persistence-unit>
                        </persistence>
                        """;
        ProcessingEnvironment environment = (ProcessingEnvironment) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {ProcessingEnvironment.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getOptions")) {
                        return Map.of();
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        MetadataLogger logger = new MetadataLogger(new DatabaseSessionImpl());
        AtomicReference<SEPersistenceUnitInfo> parsed = new AtomicReference<>();
        MetadataMirrorFactory factory = new MetadataMirrorFactory(logger, getClass().getClassLoader()) {
            @Override
            public ProcessingEnvironment getProcessingEnvironment() {
                return environment;
            }

            @Override
            public void addPersistenceUnit(SEPersistenceUnitInfo info, PersistenceUnit unit) {
                parsed.set(info);
            }
        };
        PersistenceUnitReader reader = new PersistenceUnitReader(logger, environment) {
            @Override
            protected InputStream getInputStream(String filename, boolean persistenceXml) {
                return persistenceXml ? new ByteArrayInputStream(descriptor.getBytes(StandardCharsets.UTF_8)) : null;
            }
        };
        reader.initPersistenceUnits(factory);
        SEPersistenceUnitInfo info = parsed.get();
        Assert.assertNotNull(info);
        Assert.assertEquals("4.0", info.getPersistenceXMLSchemaVersion());
        Assert.assertEquals(List.of("example.Entity"), info.getManagedClassNames());
        Assert.assertEquals(List.of("example.metadata", "example.other"), info.getManagedPackageDescriptors());
    }

    @Test
    public void testDistributedNamedGraphsRetainOwnerTypedCanonicalFields() throws Exception {
        TestFO root = new TestFO("org.graphs.GraphRoot", """
                package org.graphs;
                import jakarta.persistence.*;
                @Entity(name = "GraphRootDefault")
                @NamedEntityGraph
                @NamedEntityGraph(name = "rootDistinct")
                @NamedEntityGraph(name = "shared")
                public class GraphRoot {
                    @Id int id;
                    @ManyToOne(fetch = FetchType.LAZY)
                    @Fetch(graph = "GraphRootDefault", subgraph = "childDistinct")
                    @Fetch(graph = "rootDistinct", subgraph = "childDistinct")
                    @Fetch(graph = "shared", subgraph = "shared")
                    GraphChild child;
                    static {
                        if (System.nanoTime() != Long.MIN_VALUE) {
                            throw new AssertionError("Model generation must not initialize the entity class");
                        }
                    }
                }
                """);
        TestFO child = new TestFO("org.graphs.GraphChild", """
                package org.graphs;
                import jakarta.persistence.*;
                @Entity
                @NamedEntityGraph(name = "childDistinct")
                @NamedEntityGraph(name = "shared")
                public class GraphChild {
                    @Id int id;
                    @Fetch(graph = "childDistinct")
                    @Fetch(graph = "shared")
                    String label;
                }
                """);
        List<String> options = getJavacOptions("-Aeclipselink.logging.level.processor=OFF");
        options.remove("-proc:only");
        options.add("-proc:full");
        Result result = runProject("distributedNamedGraphs", options, Arrays.asList(root, child), PXML32, OXML32);
        Assert.assertTrue("Source and generated canonical models must compile together", result.success);
        String rootModel = Files.readString(new File(result.srcOut, "org/graphs/GraphRoot_.java").toPath());
        String childModel = Files.readString(new File(result.srcOut, "org/graphs/GraphChild_.java").toPath());
        Assert.assertTrue(rootModel.contains("public static volatile EntityGraph<GraphRoot> _GraphRootDefault;"));
        Assert.assertTrue(rootModel.contains("public static final String GRAPH_GRAPH_ROOT_DEFAULT = \"GraphRootDefault\";"));
        Assert.assertTrue(rootModel.contains("public static volatile EntityGraph<GraphRoot> _rootDistinct;"));
        Assert.assertTrue(rootModel.contains("public static volatile EntityGraph<GraphRoot> _shared;"));
        Assert.assertTrue(childModel.contains("public static volatile EntityGraph<GraphChild> _childDistinct;"));
        // The shared name denotes a public root at runtime, but both declarations belong in their owner's metamodel.
        Assert.assertTrue(childModel.contains("public static volatile EntityGraph<GraphChild> _shared;"));
        Assert.assertTrue(childModel.contains("public static final String GRAPH_SHARED = \"shared\";"));
        Assert.assertFalse(childModel.contains("EntityGraph<GraphRoot>"));
        Assert.assertTrue(new File(result.binOut, "org/graphs/GraphRoot_.class").isFile());
        Assert.assertTrue(new File(result.binOut, "org/graphs/GraphChild_.class").isFile());
    }

}
