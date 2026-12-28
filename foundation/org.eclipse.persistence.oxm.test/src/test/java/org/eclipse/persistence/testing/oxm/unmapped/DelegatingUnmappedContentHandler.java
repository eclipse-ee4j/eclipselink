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
package org.eclipse.persistence.testing.oxm.unmapped;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import javax.xml.namespace.QName;

import org.eclipse.persistence.internal.oxm.TreeObjectBuilder;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.oxm.XMLContext;
import org.eclipse.persistence.oxm.XMLDescriptor;
import org.eclipse.persistence.oxm.XMLUnmarshaller;
import org.eclipse.persistence.oxm.record.UnmarshalRecord;
import org.eclipse.persistence.oxm.unmapped.UnmappedContentHandler;
import org.xml.sax.Attributes;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;

/**
 * Hands each element nested in unmapped content that has a descriptor of its own back to OXM,
 * using the public {@link UnmarshalRecord} API the way an extension does: an inheritance probe
 * record built from the descriptor's object builder, then a child record that takes over the XML
 * reader until the element ends. The unmapped element itself can't be handed over, because the
 * parent record installs this handler only after its first startElement returns.
 * Records what it saw, so tests can check every callback.
 */
public class DelegatingUnmappedContentHandler implements UnmappedContentHandler {
    public static final List<Object> OBJECTS = new ArrayList<>();
    public static final List<String> EVENTS = new ArrayList<>();
    public static final List<Object> PARENT_OBJECTS = new ArrayList<>();

    private UnmarshalRecord parentRecord;
    private int depth;

    public static void reset() {
        OBJECTS.clear();
        EVENTS.clear();
        PARENT_OBJECTS.clear();
    }

    @Override
    public void setUnmarshalRecord(UnmarshalRecord unmarshalRecord) {
        this.parentRecord = unmarshalRecord;
        EVENTS.add("setUnmarshalRecord");
    }

    @Override
    public void startElement(String uri, String localName, String qName, Attributes atts) throws SAXException {
        EVENTS.add("startElement " + localName);
        if (++depth == 1) {
            return;
        }
        XMLUnmarshaller unmarshaller = (XMLUnmarshaller) parentRecord.getUnmarshaller();
        XMLContext context = unmarshaller.getXMLContext();
        XMLDescriptor descriptor = context.getDescriptor(new QName(uri, localName));
        if (descriptor == null) {
            return;
        }
        AbstractSession session = context.getReadSession(descriptor);
        if (descriptor.hasInheritance()) {
            UnmarshalRecord probe = new UnmarshalRecord((TreeObjectBuilder) descriptor.getObjectBuilder());
            probe.setUnmarshalNamespaceResolver(parentRecord.getUnmarshalNamespaceResolver());
            probe.setAttributes(atts);
            probe.setXMLReader(parentRecord.getXMLReader());
            Class<?> javaClass = descriptor.getInheritancePolicy().classFromRow(probe, session);
            if (javaClass != null) {
                descriptor = (XMLDescriptor) session.getDescriptor(javaClass);
            } else if (Modifier.isAbstract(descriptor.getJavaClass().getModifiers())) {
                throw new SAXException("No class indicator for " + localName);
            }
        }
        UnmarshalRecord child = (UnmarshalRecord) descriptor.getObjectBuilder().createRecord(session);
        child.setParentRecord(parentRecord);
        child.setUnmarshaller(parentRecord.getUnmarshaller());
        child.setXMLReader(parentRecord.getXMLReader());
        child.startDocument();
        child.setUnmarshalNamespaceResolver(parentRecord.getUnmarshalNamespaceResolver());
        child.startElement(uri, localName, qName, atts);
        parentRecord.getXMLReader().setContentHandler(child);
        // the child record ends the element on this handler (endElement), which balances depth
        OBJECTS.add(child.getCurrentObject());
        PARENT_OBJECTS.add(parentRecord.getParentRecord() == null ? null : parentRecord.getParentRecord().getCurrentObject());
    }

    @Override
    public void endElement(String uri, String localName, String qName) throws SAXException {
        EVENTS.add("endElement " + localName);
        depth--;
    }

    @Override
    public void startPrefixMapping(String prefix, String uri) throws SAXException {
        EVENTS.add("startPrefixMapping " + prefix + "=" + uri);
    }

    @Override
    public void endPrefixMapping(String prefix) throws SAXException {
        EVENTS.add("endPrefixMapping " + prefix);
    }

    @Override
    public void characters(char[] ch, int start, int length) throws SAXException {
    }

    @Override
    public void endDocument() throws SAXException {
        EVENTS.add("endDocument");
    }

    @Override
    public void ignorableWhitespace(char[] ch, int start, int length) throws SAXException {
    }

    @Override
    public void processingInstruction(String target, String data) throws SAXException {
    }

    @Override
    public void setDocumentLocator(Locator locator) {
    }

    @Override
    public void skippedEntity(String name) throws SAXException {
    }

    @Override
    public void startDocument() throws SAXException {
        EVENTS.add("startDocument");
    }
}
