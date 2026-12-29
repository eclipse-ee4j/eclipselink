/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2023 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation
package org.eclipse.persistence.classfile;


final class AttributeImpl implements org.eclipse.persistence.asm.Attribute {

    private final CFAttribute cfAttribute;

    public AttributeImpl(CFAttribute attribute) {
        this.cfAttribute = attribute;
    }

    public AttributeImpl(String type) {
        this.cfAttribute = new CFAttribute(type);
    }

    @Override
    @SuppressWarnings({"unchecked"})
    public <T> T unwrap() {
        return (T)this.cfAttribute;
    }

}
