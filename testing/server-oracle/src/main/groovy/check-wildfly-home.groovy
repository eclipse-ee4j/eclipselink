//
// Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
// Copyright (c) 2019, 2025 Oracle and/or its affiliates. All rights reserved.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License v. 2.0 which is available at
// http://www.eclipse.org/legal/epl-2.0,
// or the Eclipse Distribution License v. 1.0 which is available at
// http://www.eclipse.org/org/documents/edl-v10.php.
//
// SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
//

// Child modules of testing/server-oracle: skip the WildFly configuration (skip.wildfly.configuration)
// unless cargo.container.installation.home exists and server.name is jboss.

// Like the old plugin's properties binding: placeholders of properties set during the build are
// resolved when the property is read
def prop
prop = { name ->
    def value = session.userProperties.getProperty(name, session.systemProperties.getProperty(name, project.properties.getProperty(name)))
    value?.replaceAll(/\$\{([^}]+)\}/) { all, key -> prop(key) ?: all }
}
project.properties.setProperty("skip.wildfly.configuration", "true")
if (prop("cargo.container.installation.home") == null) {
    return
}
def wildFlyHomeDir = new File(prop("cargo.container.installation.home"))
log.info "WildFlyHomeDir exists:" + wildFlyHomeDir.exists()
if (wildFlyHomeDir.exists() && prop("server.name") == "jboss") {
    project.properties.setProperty("skip.wildfly.configuration", "false")
}
log.info "Skip WildFly configuration: " + project.properties.getProperty("skip.wildfly.configuration")
