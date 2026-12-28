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

// Contributors:
//     12/27/2026 - Doug Clarke
//       - #3186: OXM coverage formerly provided only by the SDO tests,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.oxm.mappings.sequenced;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.persistence.oxm.XMLContext;
import org.eclipse.persistence.oxm.XMLDescriptor;
import org.eclipse.persistence.oxm.mappings.XMLCompositeCollectionMapping;
import org.eclipse.persistence.oxm.mappings.XMLCompositeDirectCollectionMapping;
import org.eclipse.persistence.oxm.mappings.XMLDirectMapping;
import org.eclipse.persistence.oxm.sequenced.Setting;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.testing.oxm.OXTestCase;

/**
 * Unmarshalling into a sequenced object: collection values go through Setting.addValue, and
 * unmapped elements leave no Setting behind (SequencedUnmarshalContext.unmappedContent).
 * Also Setting.copy and its variants, which keep or replace the object and value.
 */
public class SequencedUnmarshalTestCases extends OXTestCase {
    private XMLContext context;

    public SequencedUnmarshalTestCases(String name) {
        super(name);
    }

    private static Project project() {
        Project project = new Project();
        XMLDescriptor order = new XMLDescriptor();
        order.setJavaClass(Order.class);
        order.setDefaultRootElement("order");
        order.setSequencedObject(true);

        XMLDirectMapping id = new XMLDirectMapping();
        id.setAttributeName("id");
        id.setXPath("id/text()");
        order.addMapping(id);

        XMLDirectMapping customer = new XMLDirectMapping();
        customer.setAttributeName("customer");
        customer.setXPath("info/customer/text()");
        order.addMapping(customer);

        XMLCompositeDirectCollectionMapping items = new XMLCompositeDirectCollectionMapping();
        items.setAttributeName("items");
        items.setXPath("item/text()");
        items.useCollectionClass(ArrayList.class);
        order.addMapping(items);

        XMLCompositeCollectionMapping addresses = new XMLCompositeCollectionMapping();
        addresses.setAttributeName("addresses");
        addresses.setXPath("address");
        addresses.setReferenceClass(Address.class);
        addresses.useCollectionClass(ArrayList.class);
        order.addMapping(addresses);
        project.addDescriptor(order);

        XMLDescriptor address = new XMLDescriptor();
        address.setJavaClass(Address.class);
        XMLDirectMapping street = new XMLDirectMapping();
        street.setAttributeName("street");
        street.setXPath("street/text()");
        address.addMapping(street);
        project.addDescriptor(address);
        return project;
    }

    @Override
    public void setUp() {
        context = new XMLContext(project());
    }

    private Order unmarshal(String xml) {
        return (Order) context.createUnmarshaller().unmarshal(new StringReader(xml));
    }

    private static List<String> names(List<Setting> settings) {
        List<String> names = new ArrayList<>();
        for (Setting setting : settings) {
            names.add(setting.getName());
        }
        return names;
    }

    public void testCollectionValuesAndUnmappedElements() {
        Order order = unmarshal("<order><item>a</item><junk>x</junk><item>b</item>"
                + "<address><street>1 Main</street></address><junk/><address><street>2 King</street></address>"
                + "<id>7</id></order>");
        assertEquals(List.of("a", "b"), order.getItems());
        assertEquals(2, order.getAddresses().size());
        assertEquals("1 Main", order.getAddresses().get(0).getStreet());
        assertEquals("2 King", order.getAddresses().get(1).getStreet());
        assertEquals("7", order.getId());

        // one setting per mapped element, in document order; the unmapped junk elements leave none
        List<Setting> settings = order.getSettings();
        assertEquals(List.of("item", "item", "address", "address", "id"), names(settings));
        assertEquals("a", settings.get(0).getValue());
        assertEquals("b", settings.get(1).getValue());
        assertSame(order.getAddresses().get(1), settings.get(3).getValue());
        for (Setting setting : settings.subList(0, 4)) {
            assertSame(setting.getName(), order, setting.getObject());
            assertNotNull(setting.getName(), setting.getMapping());
        }
        // a direct mapping to id/text() records the text as a child of the id setting
        Setting id = settings.get(4);
        assertNull(id.getValue());
        assertEquals(1, id.getChildren().size());
        Setting text = id.getChildren().get(0);
        assertEquals("text()", text.getName());
        assertEquals("7", text.getValue());
        assertSame(order, text.getObject());
        assertSame(settings.get(0).getMapping(), settings.get(1).getMapping());
        assertEquals("items", settings.get(0).getMapping().getAttributeName());
    }

    /** Unmapped content inside a grouping element leaves the grouping element's setting in place. */
    public void testUnmappedElementInsideGroupingElement() {
        Order order = unmarshal("<order><info><junk>x</junk><customer>Jane</customer></info><id>1</id></order>");
        assertEquals("Jane", order.getCustomer());
        List<Setting> settings = order.getSettings();
        assertEquals(List.of("info", "id"), names(settings));
        Setting info = settings.get(0);
        assertEquals(1, info.getChildren().size());
        Setting customer = info.getChildren().get(0);
        assertEquals("customer", customer.getName());
        assertSame(info, customer.getParent());
    }

    /** Only unmapped content: no settings at all. */
    public void testOnlyUnmappedContent() {
        Order order = unmarshal("<order><junk/><other><deeper/></other></order>");
        assertTrue(names(order.getSettings()).toString(), order.getSettings().isEmpty());
        assertTrue(String.valueOf(order.getItems()), order.getItems() == null || order.getItems().isEmpty());
    }

    /** The settings drive marshalling: the document order of the input is kept. */
    public void testMarshalKeepsDocumentOrder() {
        Order order = unmarshal("<order><item>a</item><id>7</id><item>b</item></order>");
        StringWriter writer = new StringWriter();
        context.createMarshaller().marshal(order, writer);
        String xml = writer.toString();
        int a = xml.indexOf("<item>a</item>");
        int id = xml.indexOf("<id>7</id>");
        int b = xml.indexOf("<item>b</item>");
        assertTrue(xml, a > 0 && a < id && id < b);
    }

    /** addValue with updateObject creates the collection when there is none yet, then adds to it. */
    public void testAddValueCreatesContainer() {
        Order order = new Order();
        Setting setting = new Setting(null, "item");
        setting.setObject(order);
        setting.setMapping(context.getSession().getDescriptor(Order.class).getMappingForAttributeName("items"));

        setting.addValue("x", true, null);
        assertEquals(List.of("x"), order.getItems());
        assertEquals("x", setting.getValue());

        setting.addValue("y", true, order.getItems());
        assertEquals(List.of("x", "y"), order.getItems());

        setting.addValue("z", false, order.getItems());
        assertEquals("object not updated", List.of("x", "y"), order.getItems());
        assertEquals("z", setting.getValue());
    }

    /** addValue on a setting with children only records the value. */
    public void testAddValueWithChildren() {
        Order order = new Order();
        Setting setting = new Setting(null, "item");
        setting.setObject(order);
        setting.setMapping(context.getSession().getDescriptor(Order.class).getMappingForAttributeName("items"));
        setting.addChild(new Setting(null, "text()"));
        setting.addValue("x", true, null);
        assertNull(order.getItems());
        assertEquals("x", setting.getValue());
    }

    private Setting tree(Order order) {
        Setting info = new Setting("urn:x", "info");
        info.setObject(order);
        Setting customer = new Setting(null, "customer");
        customer.setObject(order);
        customer.setMapping(context.getSession().getDescriptor(Order.class).getMappingForAttributeName("customer"));
        customer.setValue("Jane", false);
        info.addChild(customer);
        return info;
    }

    public void testCopy() {
        Order order = new Order();
        Setting original = tree(order);
        Setting copy = original.copy();
        assertNotSame(original, copy);
        assertEquals("urn:x", copy.getNamespaceURI());
        assertEquals("info", copy.getName());
        assertSame(order, copy.getObject());
        assertNull(copy.getParent());
        assertEquals(1, copy.getChildren().size());
        Setting child = copy.getChildren().get(0);
        assertNotSame(original.getChildren().get(0), child);
        assertSame(copy, child.getParent());
        assertSame(original.getChildren().get(0).getMapping(), child.getMapping());
        assertEquals("Jane", child.getValue());
        assertSame(order, child.getObject());
        assertNull("copying doesn't set the object's value", order.getCustomer());
    }

    public void testCopyToNewParent() {
        Order order = new Order();
        Order other = new Order();
        Setting copy = tree(order).copy(other);
        assertSame(other, copy.getObject());
        Setting child = copy.getChildren().get(0);
        assertSame(other, child.getObject());
        assertEquals("Jane", child.getValue());

        // a setting with no object keeps none
        Setting unowned = new Setting(null, "text()");
        unowned.setValue("t", false);
        Setting unownedCopy = unowned.copy(other);
        assertNull(unownedCopy.getObject());
        assertEquals("t", unownedCopy.getValue());
        assertNull(unownedCopy.getChildren());
    }

    public void testCopyToNewParentWithValue() {
        Order order = new Order();
        Order other = new Order();
        Setting copy = tree(order).copy(other, "Joe");
        assertSame(other, copy.getObject());
        assertEquals("Joe", copy.getValue());
        Setting child = copy.getChildren().get(0);
        assertSame(other, child.getObject());
        assertEquals("Joe", child.getValue());
        assertNull(other.getCustomer());
    }
}
