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

package org.eclipse.persistence.internal.sessions.factories;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.io.StringWriter;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Calendar;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.descriptors.invalidation.DailyCacheInvalidationPolicy;
import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.oxm.Constants;
import org.eclipse.persistence.internal.oxm.XMLConversionManager;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.oxm.XMLField;
import org.eclipse.persistence.oxm.mappings.XMLDirectMapping;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.factories.XMLProjectReader;
import org.eclipse.persistence.sessions.factories.XMLProjectWriter;
import org.junit.jupiter.api.Test;

class DailyCacheExpiryXmlTest {
    private static final Pattern EXPIRY = Pattern.compile(
            "(<[^<>]*expiry-time)([^<>]*)(>)([^<]*)(</[^<>]*expiry-time>)");

    @Test
    void marshalTextMatchesStringFromCalendar() {
        assertMarshalText(0);
        assertMarshalText(4);
    }

    @Test
    void unmarshalWithAndWithoutXsiType() {
        for (int millisecond : new int[] {0, 4}) {
            DailyCacheInvalidationPolicy policy = new DailyCacheInvalidationPolicy(1, 2, 3, millisecond);
            String xml = writeProject(policy);
            assertTrue(expiryAttributes(xml).contains("dateTime"), xml);
            assertEquals(policy.getExpiryTimeOfDay(), readPolicy(xml).getExpiryTimeOfDay());

            String withoutType = stripExpiryType(xml);
            assertFalse(expiryAttributes(withoutType).contains(":type="), withoutType);
            assertEquals(policy.getExpiryTimeOfDay(), readPolicy(withoutType).getExpiryTimeOfDay());
        }
    }

    @Test
    void missingAndEmptyExpiryTimeIdentifyTheMapping() {
        String xml = writeProject(new DailyCacheInvalidationPolicy(1, 2, 3, 4));
        String omitted = xml.replaceFirst(EXPIRY.pattern(), "");
        String empty = replaceExpiryText(xml, "");
        String nil = nilExpiry(xml);
        for (String invalid : new String[] {omitted, empty, nil}) {
            DescriptorException failure = assertThrows(DescriptorException.class, () -> readPolicy(invalid));
            assertEquals(DescriptorException.TARGET_INVOCATION_WHILE_SETTING_VALUE_THRU_METHOD_ACESSOR, failure.getErrorCode());
            assertEquals("expiryTime", failure.getMapping().getAttributeName());
            assertEquals(DailyCacheInvalidationPolicy.class, failure.getDescriptor().getJavaClass());
            assertTrue(failure.toString().contains("EclipseLink-106"), failure.toString());
        }
    }

    @Test
    void foreignZoneOffsetDoesNotChangeExpiryInstant() {
        String foreignOffset = ZoneId.systemDefault().getRules().getOffset(Instant.now()).getTotalSeconds() == 5 * 3600
                ? "-08:00"
                : "+05:00";
        for (int millisecond : new int[] {0, 4}) {
            String fraction = millisecond == 0 ? "" : String.format(Locale.ROOT, ".%03d", millisecond);
            String foreignText = "1999-01-02T01:02:03" + fraction + foreignOffset;
            String xml = replaceExpiryText(writeProject(new DailyCacheInvalidationPolicy(1, 2, 3, millisecond)), foreignText);
            assertTrue(xml.contains(foreignOffset), xml);
            assertOffsetIgnored(millisecond, xml);
            String withoutType = stripExpiryType(xml);
            assertTrue(withoutType.contains(foreignOffset), withoutType);
            assertOffsetIgnored(millisecond, withoutType);
        }
    }

    @Test
    void cloneAndMergeKeepTimeOfDay() {
        EclipseLinkObjectPersistenceRuntimeXMLProject oxProject = new EclipseLinkObjectPersistenceRuntimeXMLProject();
        XMLDirectMapping mapping = expiryMapping(oxProject);
        assertNull(mapping.getConverter());
        assertFalse(mapping.hasConverter());
        assertEquals(Calendar.class, mapping.getAttributeClassification());
        assertInstanceOf(DailyCacheExpiryCalendarAccessor.class, mapping.getAttributeAccessor());
        assertEquals(Calendar.class, mapping.getAttributeAccessor().getAttributeClass());
        assertTrue(((XMLField) mapping.getField()).isTypedTextField());

        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        mapping.preInitialize(session);

        DailyCacheInvalidationPolicy original = new DailyCacheInvalidationPolicy(1, 2, 3, 4);
        DailyCacheInvalidationPolicy copy = new DailyCacheInvalidationPolicy(9, 9, 9, 9);
        mapping.buildClone(original, null, copy, null, session);
        assertEquals(original.getExpiryTimeOfDay(), copy.getExpiryTimeOfDay());

        DailyCacheInvalidationPolicy merged = new DailyCacheInvalidationPolicy(8, 8, 8, 8);
        mapping.mergeIntoObject(merged, false, original, new MergeManager(session), session);
        assertEquals(original.getExpiryTimeOfDay(), merged.getExpiryTimeOfDay());
    }

    @SuppressWarnings({"deprecation", "removal"})
    private static void assertMarshalText(int millisecond) {
        DailyCacheInvalidationPolicy policy = new DailyCacheInvalidationPolicy(1, 2, 3, millisecond);
        String xml = writeProject(policy);
        XMLConversionManager conversion = new XMLConversionManager();
        assertFalse(conversion.isTimeZoneQualified());
        String text = expiryText(xml);
        assertEquals(conversion.stringFromCalendar(policy.getExpiryTime(), Constants.DATE_TIME_QNAME), text, xml);
        assertLocalTimeWithoutOffset(text, millisecond);
        assertTrue(expiryAttributes(xml).contains("dateTime"), xml);
    }

    private static void assertLocalTimeWithoutOffset(String text, int millisecond) {
        String clock = millisecond == 0 ? "T01:02:03" : "T01:02:03." + String.format(Locale.ROOT, "%03d", millisecond);
        assertTrue(text.contains(clock), text);
        assertFalse(text.contains("Z"), text);
        assertFalse(text.contains("+"), text);
        assertFalse(Pattern.compile("T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?-").matcher(text).find(), text);
    }

    private static void assertOffsetIgnored(int millisecond, String xml) {
        DailyCacheInvalidationPolicy restored = readPolicy(xml);
        DailyCacheInvalidationPolicy byInts = new DailyCacheInvalidationPolicy(1, 2, 3, millisecond);
        assertEquals(byInts.getExpiryTimeOfDay(), restored.getExpiryTimeOfDay());
        assertEquals(byInts.getExpiryTimeInMillis(new CacheKey(1)), restored.getExpiryTimeInMillis(new CacheKey(1)));
    }

    private static XMLDirectMapping expiryMapping(EclipseLinkObjectPersistenceRuntimeXMLProject oxProject) {
        ClassDescriptor descriptor = oxProject.getDescriptor(DailyCacheInvalidationPolicy.class);
        return (XMLDirectMapping) descriptor.getMappingForAttributeName("expiryTime");
    }

    private static String writeProject(DailyCacheInvalidationPolicy policy) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Holder.class);
        descriptor.setTableName("HOLDER");
        descriptor.addPrimaryKeyFieldName("ID");
        descriptor.addDirectMapping("id", "ID");
        descriptor.setCacheInvalidationPolicy(policy);
        Project project = new Project();
        project.addDescriptor(descriptor);
        StringWriter writer = new StringWriter();
        XMLProjectWriter.write(project, writer);
        return writer.toString();
    }

    private static DailyCacheInvalidationPolicy readPolicy(String xml) {
        Project restored = XMLProjectReader.read(new StringReader(xml), DailyCacheExpiryXmlTest.class.getClassLoader());
        return (DailyCacheInvalidationPolicy) restored.getDescriptor(Holder.class).getCacheInvalidationPolicy();
    }

    private static String expiryAttributes(String xml) {
        return expiry(xml).group(2);
    }

    private static String expiryText(String xml) {
        return expiry(xml).group(4);
    }

    private static String stripExpiryType(String xml) {
        Matcher matcher = expiry(xml);
        String attributes = matcher.group(2).replaceAll("\\s+[\\w.-]+:type=\"[^\"]*\"", "");
        return xml.substring(0, matcher.start(2)) + attributes + xml.substring(matcher.end(2));
    }

    private static String nilExpiry(String xml) {
        Matcher matcher = expiry(xml);
        Matcher typePrefix = Pattern.compile("([\\w.-]+):type=").matcher(matcher.group(2));
        assertTrue(typePrefix.find(), matcher.group(2));
        String attributes = matcher.group(2) + " " + typePrefix.group(1) + ":nil=\"true\"";
        return xml.substring(0, matcher.start(2)) + attributes
                + xml.substring(matcher.end(2), matcher.start(4))
                + xml.substring(matcher.end(4));
    }

    private static String replaceExpiryText(String xml, String replacement) {
        Matcher matcher = expiry(xml);
        return xml.substring(0, matcher.start(4)) + replacement + xml.substring(matcher.end(4));
    }

    private static Matcher expiry(String xml) {
        Matcher matcher = EXPIRY.matcher(xml);
        assertTrue(matcher.find(), xml);
        return matcher;
    }

    public static class Holder {
        public int id;
    }
}
