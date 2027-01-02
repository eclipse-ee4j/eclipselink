/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.jpa.jpql.parser;

import org.eclipse.persistence.jpa.jpql.EclipseLinkVersion;
import org.eclipse.persistence.jpa.jpql.JPAVersion;

/**
 * <p>This {@link JPQLGrammar} provides support for parsing JPQL queries defined
 * in Jakarta Persistence 4.0 and the additional support provided by EclipseLink 6.0.</p>
 */
public class EclipseLinkJPQLGrammar6_0 extends AbstractJPQLGrammar {

    /**
     * The singleton instance of this {@link EclipseLinkJPQLGrammar6_0}.
     */
    private static final JPQLGrammar INSTANCE = new EclipseLinkJPQLGrammar6_0();

    /**
     * The EclipseLink version, which is 6.0.
     */
    public static final EclipseLinkVersion VERSION = EclipseLinkVersion.VERSION_6_0;

    /**
     * Creates a new <code>EclipseLinkJPQLGrammar6_0</code>.
     */
    public EclipseLinkJPQLGrammar6_0() {
        super();
    }

    /**
     * Creates a new <code>EclipseLinkJPQLGrammar6_0</code>.
     *
     * @param jpqlGrammar The {@link JPQLGrammar} to extend with the content of this one without
     * instantiating the base {@link JPQLGrammar}
     */
    public EclipseLinkJPQLGrammar6_0(AbstractJPQLGrammar jpqlGrammar) {
        super(jpqlGrammar);
    }

    /**
     * Extends the given {@link JPQLGrammar} with the information of this one without instantiating
     * the base {@link JPQLGrammar}.
     *
     * @param jpqlGrammar The {@link JPQLGrammar} to extend with the content of this one without
     * instantiating the base {@link JPQLGrammar}
     */
    public static void extend(AbstractJPQLGrammar jpqlGrammar) {
        new EclipseLinkJPQLGrammar6_0(jpqlGrammar);
    }

    /**
     * Returns the singleton instance of this class.
     *
     * @return The singleton instance of {@link EclipseLinkJPQLGrammar6_0}
     */
    public static JPQLGrammar instance() {
        return INSTANCE;
    }

    @Override
    protected JPQLGrammar buildBaseGrammar() {
        // First build the JPQL 4.0 grammar
        JPQLGrammar4_0 jpqlGrammar = new JPQLGrammar4_0();
        // Extend it by adding the EclipseLink 2.0 - 5.0 additional support
        EclipseLinkJPQLGrammar2_0.extend(jpqlGrammar);
        EclipseLinkJPQLGrammar2_1.extend(jpqlGrammar);
        EclipseLinkJPQLGrammar2_4.extend(jpqlGrammar);
        EclipseLinkJPQLGrammar2_5.extend(jpqlGrammar);
        EclipseLinkJPQLGrammar4_0.extend(jpqlGrammar);
        EclipseLinkJPQLGrammar5_0.extend(jpqlGrammar);
        return jpqlGrammar;
    }

    @Override
    public JPAVersion getJPAVersion() {
        return JPAVersion.VERSION_4_0;
    }

    @Override
    public String getProvider() {
        return DefaultEclipseLinkJPQLGrammar.PROVIDER_NAME;
    }

    @Override
    public String getProviderVersion() {
        return VERSION.getVersion();
    }

    @Override
    protected void initializeBNFs() {
    }

    @Override
    protected void initializeExpressionFactories() {
    }

    @Override
    protected void initializeIdentifiers() {
    }

    @Override
    public String toString() {
        return "EclipseLink 6.0";
    }

}
