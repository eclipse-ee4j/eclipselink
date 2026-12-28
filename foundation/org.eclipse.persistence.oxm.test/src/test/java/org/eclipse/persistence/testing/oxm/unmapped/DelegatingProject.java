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

import org.eclipse.persistence.oxm.NamespaceResolver;
import org.eclipse.persistence.oxm.XMLDescriptor;
import org.eclipse.persistence.oxm.mappings.XMLDirectMapping;

/**
 * Employee (from {@link EmployeeProject}) plus an address hierarchy that the employee
 * descriptor does not map, so an address inside an employee is unmapped content.
 */
public class DelegatingProject extends EmployeeProject {
    public static final String ADDRESS_URI = "urn:address";

    public DelegatingProject() {
        addDescriptor(getAddressDescriptor());
        addDescriptor(getCanadianAddressDescriptor());
    }

    private static NamespaceResolver namespaceResolver() {
        NamespaceResolver resolver = new NamespaceResolver();
        resolver.put("a", ADDRESS_URI);
        return resolver;
    }

    private XMLDescriptor getAddressDescriptor() {
        XMLDescriptor descriptor = new XMLDescriptor();
        descriptor.setJavaClass(Address.class);
        descriptor.setNamespaceResolver(namespaceResolver());
        descriptor.setDefaultRootElement("a:address");
        descriptor.getInheritancePolicy().setClassIndicatorFieldName("@kind");
        descriptor.getInheritancePolicy().addClassIndicator(Address.class, "plain");
        descriptor.getInheritancePolicy().addClassIndicator(CanadianAddress.class, "canadian");

        XMLDirectMapping street = new XMLDirectMapping();
        street.setAttributeName("street");
        street.setXPath("a:street/text()");
        descriptor.addMapping(street);
        return descriptor;
    }

    private XMLDescriptor getCanadianAddressDescriptor() {
        XMLDescriptor descriptor = new XMLDescriptor();
        descriptor.setJavaClass(CanadianAddress.class);
        descriptor.setNamespaceResolver(namespaceResolver());
        descriptor.getInheritancePolicy().setParentClass(Address.class);

        XMLDirectMapping province = new XMLDirectMapping();
        province.setAttributeName("province");
        province.setXPath("a:province/text()");
        descriptor.addMapping(province);
        return descriptor;
    }
}
