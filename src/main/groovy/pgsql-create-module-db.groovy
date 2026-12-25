//
// Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License v. 2.0 which is available at
// http://www.eclipse.org/legal/epl-2.0,
// or the Eclipse Distribution License v. 1.0 which is available at
// http://www.eclipse.org/org/documents/edl-v10.php.
//
// SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
//

// pgsql profile of pom.xml, runs in every module: creates the database of the module computed by test-db-per-module.groovy.
// PostgreSQL has no CREATE DATABASE IF NOT EXISTS: an existing database (SQLState 42P04) is used,
// other errors fail the build.

def props = project.properties
if (props.getProperty('test.db.create.skip') != 'false') {
    return
}
def name = props.getProperty('test.db.module.name')
def info = new Properties()
info.setProperty('user', session.userProperties.getProperty('db.user', props.getProperty('db.user')))
info.setProperty('password', session.userProperties.getProperty('db.pwd', props.getProperty('db.pwd')))
def connection = new org.postgresql.Driver().connect(props.getProperty('test.db.admin.url'), info)
try {
    connection.createStatement().execute('CREATE DATABASE "' + name + '"')
    log.info('Created database ' + name)
} catch (java.sql.SQLException e) {
    // 42P04: the database is there from the previous build
    if (e.getSQLState() != '42P04') {
        throw e
    }
    log.info('Using existing database ' + name)
} finally {
    connection.close()
}
