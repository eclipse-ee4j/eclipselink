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
package org.eclipse.persistence.jpa.rs.resources.common;

import java.lang.reflect.Proxy;
import java.util.Map;

import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.UriInfo;

import org.eclipse.persistence.config.QueryHints;
import org.junit.Assert;
import org.junit.Test;

public class AbstractResourceHintFilterTest {

    @Test
    public void classLoadingHintsAreRejected() {
        Assert.assertTrue(AbstractResource.loadsClassFromHint(QueryHints.QUERY_REDIRECTOR));
        Assert.assertTrue(AbstractResource.loadsClassFromHint(QueryHints.QUERY_TYPE));
        Assert.assertTrue(AbstractResource.loadsClassFromHint(QueryHints.RESULT_COLLECTION_TYPE));
    }

    @Test
    public void pagingHintsAreKept() {
        Assert.assertFalse(AbstractResource.loadsClassFromHint("offset"));
        Assert.assertFalse(AbstractResource.loadsClassFromHint("limit"));
        Assert.assertFalse(AbstractResource.loadsClassFromHint("eclipselink.jdbc.fetch-size"));
    }

    @Test
    public void getQueryParametersOmitsClassLoadingHintsAndKeepsFirstValues() {
        MultivaluedHashMap<String, String> parameters = new MultivaluedHashMap<>();
        parameters.addAll(QueryHints.QUERY_REDIRECTOR, "first", "second");
        parameters.add(QueryHints.QUERY_TYPE, "ReadAll");
        parameters.add(QueryHints.RESULT_COLLECTION_TYPE, "collection");
        parameters.add("offset", "10");
        parameters.add("limit", "20");
        parameters.add(QueryHints.JDBC_FETCH_SIZE, "50");
        parameters.add(QueryHints.BIND_PARAMETERS, "true");
        parameters.addAll("name", "Alice", "Bob");
        MultivaluedHashMap<String, String> original = new MultivaluedHashMap<>(parameters);
        UriInfo uri = (UriInfo) Proxy.newProxyInstance(UriInfo.class.getClassLoader(), new Class<?>[] { UriInfo.class },
                (proxy, method, args) -> {
                    if (method.getName().equals("getQueryParameters") && method.getParameterCount() == 0) {
                        return parameters;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });

        Assert.assertEquals(Map.of("offset", "10", "limit", "20", QueryHints.JDBC_FETCH_SIZE, "50",
                QueryHints.BIND_PARAMETERS, "true", "name", "Alice"), AbstractResource.getQueryParameters(uri));
        Assert.assertEquals(original, parameters);
    }
}
