/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2020 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.testing.jaxb.xmladapter;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;

import org.eclipse.persistence.testing.jaxb.xmladapter.bytearray.ByteArrayTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.choice.AdapterWithElementsTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.choice.sibling.AdapterToSameTypeTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.choice.sibling.AdapterToSiblingTypeTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.classlevel.ClassLevelAdapterTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.composite.XmlAdapterCompositeTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.compositecollection.XmlAdapterCompositeCollectionTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.compositedirectcollection.CollapsedStringListTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.compositedirectcollection.NormalizedStringListTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.compositedirectcollection.XmlAdapterCompositeDirectCollectionTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.compositedirectcollection.XmlAdapterDirectCollectionArrayTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.direct.CollapsedStringTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.direct.ListToStringAdapterTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.direct.NormalizedStringTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.direct.XmlAdapterDirectExceptionTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.direct.XmlAdapterDirectNullTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.direct.XmlAdapterDirectTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.direct.XmlAdapterSchemaTypeTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.direct.objectlist.ObjectListTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.elementref.XmlAdapterElementRefListTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.elementref.XmlAdapterElementRefTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.enumeration.AdapterEnumMoreGenericTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.enumeration.AdapterEnumTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.generics.AdapterWithGenericsTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.hexbinary.XmlAdapterHexBinaryTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.inheritance.AdapterWithInheritanceTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.inheritance.generics.GenericAdapterTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.inheritance.override.AdapterOnOverriddenGetterTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.inheritance.override.AdapterVariantsRoundTripTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.inheritance.override.OverriddenGetterRoundTripTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.list.XmlAdapterListMultipleBarTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.list.XmlAdapterListSingleBarTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.list.XmlAdapterNestedListSingleBarTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.JAXBMapWithAdapterTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.AdapterKindsInMapTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.classlevel.ClassLevelAdapterInMapTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.container.AdapterToMapOfContainersTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.container.AdapterToUnsupportedTypeInMapTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.container.ContainerAdapterInMapTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel.PackageLevelAdapterInMapTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel.PackageLevelAdapterInMapXmlTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.noarg.NoArgCtorAdapterTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.packagelevel.PackageLevelAdapterTestCases;
import org.eclipse.persistence.testing.jaxb.xmladapter.packagelevel.adapters.PackageLevelAdaptersTestCases;

public class XmlAdapterTestSuite extends TestCase {
    public XmlAdapterTestSuite(String name) {
        super(name);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.main(new String[] { "-c", "org.eclipse.persistence.testing.jaxb.xmladapter.XmlAdapterTestSuite" });
    }

    public static Test suite() {
        TestSuite suite = new TestSuite("XmlAdapter Test Suite");
        suite.addTestSuite(XmlAdapterCompositeTestCases.class);
        suite.addTestSuite(XmlAdapterCompositeCollectionTestCases.class);
        suite.addTestSuite(XmlAdapterCompositeDirectCollectionTestCases.class);
        suite.addTestSuite(XmlAdapterDirectTestCases.class);
        suite.addTestSuite(XmlAdapterDirectNullTestCases.class);
        suite.addTestSuite(XmlAdapterDirectExceptionTestCases.class);
        suite.addTestSuite(ListToStringAdapterTestCases.class);
        suite.addTestSuite(PackageLevelAdapterTestCases.class);
        suite.addTestSuite(PackageLevelAdaptersTestCases.class);
        suite.addTestSuite(ClassLevelAdapterTestCases.class);
        suite.addTestSuite(JAXBMapWithAdapterTestCases.class);
        suite.addTestSuite(ClassLevelAdapterInMapTestCases.class);
        suite.addTestSuite(AdapterKindsInMapTestCases.class);
        suite.addTestSuite(ContainerAdapterInMapTestCases.class);
        suite.addTestSuite(AdapterToMapOfContainersTestCases.class);
        suite.addTestSuite(AdapterToUnsupportedTypeInMapTestCases.class);
        suite.addTestSuite(PackageLevelAdapterInMapTestCases.class);
        suite.addTestSuite(PackageLevelAdapterInMapXmlTestCases.class);
        suite.addTestSuite(ObjectListTestCases.class);
        suite.addTestSuite(XmlAdapterElementRefListTestCases.class);
        suite.addTestSuite(XmlAdapterElementRefTestCases.class);
        suite.addTestSuite(XmlAdapterHexBinaryTestCases.class);
        suite.addTestSuite(XmlAdapterListSingleBarTestCases.class);
        suite.addTestSuite(XmlAdapterNestedListSingleBarTestCases.class);
        suite.addTestSuite(XmlAdapterListMultipleBarTestCases.class);
        suite.addTestSuite(AdapterWithElementsTestCases.class);
        suite.addTestSuite(AdapterToSiblingTypeTestCases.class);
        suite.addTestSuite(AdapterToSameTypeTestCases.class);
        suite.addTestSuite(AdapterOnOverriddenGetterTestCases.class);
        suite.addTestSuite(OverriddenGetterRoundTripTestCases.class);
        suite.addTestSuite(AdapterVariantsRoundTripTestCases.class);
        suite.addTestSuite(AdapterWithGenericsTestCases.class);
        suite.addTestSuite(XmlAdapterDirectCollectionArrayTestCases.class);
        suite.addTestSuite(ByteArrayTestCases.class);
        suite.addTestSuite(CollapsedStringListTestCases.class);
        suite.addTestSuite(CollapsedStringTestCases.class);
        suite.addTestSuite(NormalizedStringListTestCases.class);
        suite.addTestSuite(NormalizedStringTestCases.class);
        suite.addTestSuite(AdapterWithInheritanceTestCases.class);
        suite.addTestSuite(AdapterEnumTestCases.class);
        suite.addTestSuite(AdapterEnumMoreGenericTestCases.class);
        suite.addTestSuite(GenericAdapterTestCases.class);
        suite.addTestSuite(NoArgCtorAdapterTestCases.class);
        suite.addTestSuite(XmlAdapterSchemaTypeTestCases.class);

        return suite;
    }
}
