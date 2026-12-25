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

// mysql and pgsql profiles of pom.xml, runs in every module: database of the module, see test.db.per-module.
// Sets test.db.name, test.db.module.name, test.db.admin.url and test.db.create.skip, and with
// test.db.per-module=true rewrites db.url and its aliases to the database of the module.

def props = project.properties
def get = { key -> session.userProperties.getProperty(key, props.getProperty(key)) }
def url = String.valueOf(get('db.url'))
def matcher = url =~ '(jdbc:(?:mysql|postgresql)://[^/?]+/)([^/?]+)(\\?.*)?'
def parsed = matcher.matches()
def perModule = get('test.db.per-module') == 'true' && get('test.db.unused') != 'true' &&
        !session.userProperties.containsKey('db.url')
def skipCreate = true
if (parsed) {
    // the database created by mysql-start and pgsql-start
    props.setProperty('test.db.name', matcher.group(2))
}
if (perModule) {
    if (!parsed) {
        throw new IllegalArgumentException('test.db.per-module=true needs db.url like' +
                ' jdbc:mysql://host[:port]/database or jdbc:postgresql://host[:port]/database, but it is ' +
                url.replaceFirst('\\?.*', ''))
    }
    def module = project.artifactId.replaceFirst('^org\\.eclipse\\.persistence\\.', '')
    def name = matcher.group(2) + '_' + module.replaceAll('[^A-Za-z0-9_]', '_')
    // MySQL allows 64 characters, PostgreSQL 63
    if (name.length() > 63) {
        throw new IllegalArgumentException('Database name ' + name +
                ' is longer than 63 characters, use a shorter one in db.url')
    }
    def hasTests = ['src/test', 'src/it'].any { new File(project.basedir, it).exists() }
    def usesDb = project.dependencies.any { it.artifactId == get('db.driver.artifactId') }
    skipCreate = !usesDb || !hasTests || project.packaging == 'pom' ||
            get('skipTests') == 'true' || get('maven.test.skip') == 'true'
    def moduleUrl = matcher.group(1) + name + (matcher.group(3) ?: '')
    // db.url and its aliases used in filtered files, like dbURL, are resolved already
    props.stringPropertyNames().findAll { props.getProperty(it) == url }.each {
        props.setProperty(it, moduleUrl)
    }
    props.setProperty('test.db.module.name', name)
}
// the module database is created over a connection to the original one
props.setProperty('test.db.admin.url', url)
props.setProperty('test.db.create.skip', String.valueOf(skipCreate))
