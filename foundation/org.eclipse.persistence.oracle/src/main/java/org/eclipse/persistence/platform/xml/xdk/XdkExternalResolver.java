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
//     EclipseLink contributors - initial API and implementation
package org.eclipse.persistence.platform.xml.xdk;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;

import org.xml.sax.EntityResolver;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/**
 * Entity resolver installed on the XDK document builder.
 * An in-memory source is returned. A scheme-less id returns null so XDK can
 * absolutize it. An absolute id is refused.
 */
final class XdkExternalResolver implements EntityResolver {
    private static final String DENIED = "external reference is not allowed: ";

    private EntityResolver application;

    EntityResolver getApplication() {
        return application;
    }

    void setApplication(EntityResolver application) {
        this.application = application;
    }

    @Override
    public InputSource resolveEntity(String publicId, String systemId) throws SAXException, IOException {
        InputSource supplied = null;
        if (application != null) {
            supplied = application.resolveEntity(publicId, systemId);
        }
        if (supplied != null && (supplied.getByteStream() != null || supplied.getCharacterStream() != null)) {
            return supplied;
        }
        String candidate = systemId;
        if (supplied != null && supplied.getSystemId() != null) {
            candidate = supplied.getSystemId();
        }
        if (candidate == null || candidate.isEmpty()) {
            throw new SAXException(DENIED + candidate);
        }
        // A scheme-less id is absolutized by XDK only after a null return.
        if (lacksScheme(candidate)) {
            return null;
        }
        throw new SAXException(DENIED + candidate);
    }

    private static boolean lacksScheme(String id) {
        try {
            return new URI(id).getScheme() == null;
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
