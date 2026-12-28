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
package org.eclipse.persistence.testing.oxm.mappings.anyobject;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.persistence.oxm.XMLContext;
import org.eclipse.persistence.oxm.XMLDescriptor;
import org.eclipse.persistence.oxm.mappings.XMLAnyCollectionMapping;
import org.eclipse.persistence.oxm.mappings.XMLAnyObjectMapping;
import org.eclipse.persistence.oxm.mappings.UnmarshalKeepAsElementPolicy;
import org.eclipse.persistence.oxm.mappings.XMLDirectMapping;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.testing.oxm.OXTestCase;
import org.w3c.dom.Element;

/**
 * XMLDescriptor.setIsWrapper(true) marks a descriptor that any mappings must not use: an element
 * that matches its root element is treated as unknown (here kept as a DOM element) instead of
 * becoming an instance of it.
 */
public class AnyWrapperDescriptorTestCases extends OXTestCase {

    public AnyWrapperDescriptorTestCases(String name) {
        super(name);
    }

    public static class Holder {
        private Object any;
        private List<Object> anys;

        public Object getAny() {
            return any;
        }

        public void setAny(Object any) {
            this.any = any;
        }

        public List<Object> getAnys() {
            return anys;
        }

        public void setAnys(List<Object> anys) {
            this.anys = anys;
        }
    }

    public static class Wrapped {
        private String value;

        public String getValue() {
            return value;
        }

        public void setValue(String value) {
            this.value = value;
        }
    }

    private static XMLContext context(boolean wrapper, boolean collection) {
        Project project = new Project();
        XMLDescriptor holder = new XMLDescriptor();
        holder.setJavaClass(Holder.class);
        holder.setDefaultRootElement("holder");
        if (collection) {
            XMLAnyCollectionMapping anys = new XMLAnyCollectionMapping();
            anys.setAttributeName("anys");
            anys.useCollectionClass(ArrayList.class);
            anys.setKeepAsElementPolicy(UnmarshalKeepAsElementPolicy.KEEP_UNKNOWN_AS_ELEMENT);
            holder.addMapping(anys);
        } else {
            XMLAnyObjectMapping any = new XMLAnyObjectMapping();
            any.setAttributeName("any");
            any.setKeepAsElementPolicy(UnmarshalKeepAsElementPolicy.KEEP_UNKNOWN_AS_ELEMENT);
            holder.addMapping(any);
        }
        project.addDescriptor(holder);

        XMLDescriptor wrapped = new XMLDescriptor();
        wrapped.setJavaClass(Wrapped.class);
        wrapped.setDefaultRootElement("wrapped");
        wrapped.setIsWrapper(wrapper);
        XMLDirectMapping value = new XMLDirectMapping();
        value.setAttributeName("value");
        value.setXPath("text()");
        wrapped.addMapping(value);
        project.addDescriptor(wrapped);
        return new XMLContext(project);
    }

    private static Holder unmarshal(XMLContext context, String xml) {
        return (Holder) context.createUnmarshaller().unmarshal(new StringReader(xml));
    }

    public void testDescriptorFlag() {
        XMLDescriptor descriptor = new XMLDescriptor();
        assertFalse(descriptor.isWrapper());
        descriptor.setIsWrapper(true);
        assertTrue(descriptor.isWrapper());
        descriptor.setIsWrapper(false);
        assertFalse(descriptor.isWrapper());
    }

    public void testAnyObjectUsesOrdinaryDescriptor() {
        Holder holder = unmarshal(context(false, false), "<holder><wrapped>x</wrapped></holder>");
        assertTrue(String.valueOf(holder.getAny()), holder.getAny() instanceof Wrapped);
        assertEquals("x", ((Wrapped) holder.getAny()).getValue());
    }

    public void testAnyObjectSkipsWrapperDescriptor() {
        Holder holder = unmarshal(context(true, false), "<holder><wrapped>x</wrapped></holder>");
        assertTrue(String.valueOf(holder.getAny()), holder.getAny() instanceof Element);
        Element element = (Element) holder.getAny();
        assertEquals("wrapped", element.getLocalName());
        assertEquals("x", element.getTextContent());
    }

    public void testAnyCollectionUsesOrdinaryDescriptor() {
        Holder holder = unmarshal(context(false, true), "<holder><wrapped>x</wrapped><other/></holder>");
        assertEquals(2, holder.getAnys().size());
        assertTrue(String.valueOf(holder.getAnys()), holder.getAnys().get(0) instanceof Wrapped);
        assertTrue(holder.getAnys().get(1) instanceof Element);
    }

    public void testAnyCollectionSkipsWrapperDescriptor() {
        Holder holder = unmarshal(context(true, true), "<holder><wrapped>x</wrapped><wrapped>y</wrapped></holder>");
        assertEquals(2, holder.getAnys().size());
        for (Object item : holder.getAnys()) {
            assertTrue(String.valueOf(item), item instanceof Element);
        }
        assertEquals("y", ((Element) holder.getAnys().get(1)).getTextContent());
    }
}
