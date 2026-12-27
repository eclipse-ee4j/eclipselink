/*
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.sdo.helper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.xml.transform.Source;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stax.StAXSource;
import javax.xml.transform.stream.StreamSource;

import org.eclipse.persistence.sdo.SDOException;
import org.xml.sax.InputSource;

/**
 * <p><b>Purpose</b>: Allow the contained schema resolver to resolve a schema based on a given namespace and schema location, and
 * return either the resolved schema source or null, depending on whether the schema had been processed previously.
 * <p><b>Responsibilities</b>:<ul>
 * <li> Allow the contained schema resolver to return the referenced Schema given the source schema and namespace and
 * schemaLocation values from an import or include
 * <li> Keep track of previously processed schemas to avoid multiple processing and infinite looping
 * </ul>
 *
 * @see org.eclipse.persistence.sdo.helper.SchemaResolver
 * @see org.eclipse.persistence.sdo.helper.DefaultSchemaResolver
 */
public class SchemaResolverWrapper {
    private final SchemaResolver schemaResolver;
    private final List<String> systemIdList;
    /** Locations this define refused. A later lookup must not hand them back to the parser. */
    private final Set<String> deniedIds;
    /** Not a real schema. Callers turn this into a skip instead of reopening the URL. */
    private static final Source DENIED = new StreamSource();
    /** The id was already recorded. The caller still holds the source that must be read. */
    private static final Source DUPLICATE = new StreamSource();
    /** Definition for this define. Nested includes share it. Another define does not. */
    private final DefaultSchemaResolver.Definition definition;

    /**
     * This constructor sets schemaResolver to the given value.
     *
     * @param resolver the SchemaResolver implementation that will be used to resolve
     * imports/includes from a give source schema.
     */
    public SchemaResolverWrapper(SchemaResolver resolver) {
        schemaResolver = resolver;
        systemIdList = new ArrayList<>();
        deniedIds = new HashSet<>();
        if (resolver instanceof DefaultSchemaResolver defaultResolver) {
            definition = defaultResolver.openDefinition();
        } else {
            definition = null;
        }
    }

    /**
     * End this define. The resolver no longer publishes {@link #definition} on this thread.
     */
    void close() {
        if (schemaResolver instanceof DefaultSchemaResolver defaultResolver && definition != null) {
            defaultResolver.closeDefinition(definition);
        }
    }

    /**
     * Resolve the Source if only a system ID is specified.
     * A supplied SAX reader is the application's parser and is not replaced.
     * A StAX reader is the document. Its system id remains the base URI.
     */
    public Source resolveSchema(Source sourceXSD) {
        if (sourceXSD instanceof SAXSource saxSource && saxSource.getXMLReader() != null) {
            return sourceXSD;
        }
        if (sourceXSD instanceof StAXSource) {
            return sourceXSD;
        }
        if (!systemIdOnly(sourceXSD)) {
            return sourceXSD;
        }
        try {
            Source resolved = resolveIdentified(publicIdOf(sourceXSD), sourceXSD.getSystemId());
            if (resolved == DENIED) {
                return null;
            }
            if (resolved == DUPLICATE) {
                // A StreamSource, or a SAXSource that already has an InputSource, can be read.
                // An empty DOM or SAX source cannot, so the application gets one resolveEntity call.
                if (needsEntityOnDuplicate(sourceXSD)) {
                    return resolvedEntity(publicIdOf(sourceXSD), sourceXSD.getSystemId());
                }
                return sourceXSD;
            }
            if (resolved != null) {
                return resolved;
            }
        } catch (Exception ex) {
            throw SDOException.errorResolvingSchema(ex);
        }
        return sourceXSD;
    }

    /** The unmarshaller throws if it is given a DOM node or SAX input that is still null. */
    private static boolean needsEntityOnDuplicate(Source source) {
        if (source instanceof DOMSource domSource) {
            return domSource.getNode() == null;
        }
        if (source instanceof SAXSource saxSource) {
            return saxSource.getInputSource() == null;
        }
        return false;
    }

    private Source resolvedEntity(String publicId, String systemId) throws Exception {
        InputSource application = schemaResolver.resolveEntity(publicId, systemId);
        if (application == null) {
            return null;
        }
        if (application.getSystemId() == null) {
            application.setSystemId(systemId);
        }
        return new SAXSource(application);
    }

    private static boolean systemIdOnly(Source source) {
        if (source instanceof StreamSource streamSource) {
            return streamSource.getInputStream() == null && streamSource.getReader() == null
                    && streamSource.getSystemId() != null;
        }
        if (source instanceof SAXSource saxSource) {
            InputSource inputSource = saxSource.getInputSource();
            if (inputSource == null) {
                return saxSource.getSystemId() != null;
            }
            return inputSource.getByteStream() == null && inputSource.getCharacterStream() == null
                    && (inputSource.getSystemId() != null || saxSource.getSystemId() != null);
        }
        if (source instanceof DOMSource domSource) {
            return domSource.getNode() == null && domSource.getSystemId() != null;
        }
        return source.getSystemId() != null;
    }

    private static String publicIdOf(Source source) {
        if (source instanceof StreamSource streamSource) {
            return streamSource.getPublicId();
        }
        if (source instanceof SAXSource saxSource && saxSource.getInputSource() != null) {
            return saxSource.getInputSource().getPublicId();
        }
        return null;
    }


    /**
     * Allow the SchemaResolver implementation to attempt to return the referenced Schema based on
     * given source schema, namespace and schemaLocation values from an import or include.  If the
     * resolver fails, this method will attempt to resolve the schema
     *
     * @param sourceXSD The Source object of the source schema
     * @param namespace The namespace portion of the import/include
     * @param schemaLocation The schemaLocation portion of the import/include
     * @return Source for the referenced Schema or null if processing the referenced
     * schema should be skipped
     */
    public Source resolveSchema(Source sourceXSD, String namespace, String schemaLocation) {
        // Add sourceXSD's SystemId to the processed schema list to avoid re-processing
        addSchemaToList(sourceXSD.getSystemId());

        Source schemaSource = schemaResolver.resolveSchema(sourceXSD, namespace, schemaLocation);
        if (schemaSource != null) {
            String sysId = schemaSource.getSystemId();
            if (shouldProcessSchema(sysId)) {
                return schemaSource;
            }
        }
        return null;
    }

    public Source resolveSchema(String systemId) {
        return resolveSchema(null, systemId);
    }

    public Source resolveSchema(String publicId, String systemId) {
        try {
            Source resolved = resolveIdentified(publicId, systemId);
            if (resolved == DENIED || resolved == DUPLICATE) {
                return null;
            }
            return resolved;
        } catch (Exception ex) {
            throw SDOException.errorResolvingSchema(ex);
        }
    }

    /**
     * Honor {@link SchemaResolver#resolveEntity} before any URL is opened.
     * Null from the application is an unhandled lookup, not a refusal.
     * A recorded denial stays closed so the parser cannot fetch it later.
     * A duplicate id is null when the caller does not already hold that source.
     */
    private Source resolveIdentified(String publicId, String systemId) throws Exception {
        if (systemId == null || deniedIds.contains(systemId)) {
            return DENIED;
        }
        if (!addSchemaToList(systemId)) {
            return DUPLICATE;
        }
        InputSource application = schemaResolver.resolveEntity(publicId, systemId);
        if (application != null) {
            if (application.getSystemId() == null) {
                application.setSystemId(systemId);
            }
            return new SAXSource(application);
        }
        if (schemaResolver instanceof DefaultSchemaResolver defaultResolver) {
            defaultResolver.setCallerSuppliedSchema(true);
            try {
                DefaultSchemaResolver.Loaded loaded = defaultResolver.loadCallerSchema(publicId, systemId);
                if (loaded.denied()) {
                    deniedIds.add(systemId);
                    return DENIED;
                }
                return loaded.source();
            } finally {
                defaultResolver.setCallerSuppliedSchema(false);
            }
        }
        return null;
    }

    /**
     * Indicates if the schema represented by the given systemId (schema URL string) should be processed.
     * If systemId exists in the list, it should not be processed; otherwise, it will be added to the
     * list and true returned to indicate processing is required.
     *
     * @param systemId a String that conforms to the URI syntax
     * @return true if systemId is null or does not exist in the list of previously processed schemas,
     * false otherwise
     */
    private boolean shouldProcessSchema(String systemId) {
        if (systemId == null) {
            return true;
        }
        return addSchemaToList(systemId);
    }

    /**
     * Add the given SystemId to the list of processed schemas, if it isn't already in the list.
     *
     * @param systemId a String that conforms to the URI syntax
     * @return true if systemId was added to the list (hence the associated schema should be processed),
     * false if the id was not added to the list or systemId is null.
     */
    private boolean addSchemaToList(String systemId) {
        if (systemId == null || systemIdList.contains(systemId)) {
            return false;
        }
        systemIdList.add(systemId);
        return true;
    }

    /**
     * Return the SchemaResolver for this wrapper instance.
     *
     * @return
     */
    public SchemaResolver getSchemaResolver() {
        return schemaResolver;
    }
}
