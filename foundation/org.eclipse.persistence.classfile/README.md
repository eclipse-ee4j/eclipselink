[//]: # " Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved. "
[//]: # "  "
[//]: # " This program and the accompanying materials are made available under the "
[//]: # " terms of the Eclipse Public License v. 2.0 which is available at "
[//]: # " http://www.eclipse.org/legal/epl-2.0, "
[//]: # " or the Eclipse Distribution License v. 1.0 which is available at "
[//]: # " http://www.eclipse.org/org/documents/edl-v10.php. "
[//]: # "  "
[//]: # " SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause "

# EclipseLink ClassFile API support

This library lets EclipseLink run without ASM. EclipseLink reads and generates class files, for example to weave
entities. By default it uses ASM for that. With this library it uses the
[ClassFile API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/classfile/package-summary.html)
of the JDK (`java.lang.classfile`) instead.

It needs Java SE 24 or newer and EclipseLink 6.0. It is not part of the EclipseLink distribution and has its own version.

## Use it

Add the library next to EclipseLink, and leave out ASM:

```xml
<dependency>
    <groupId>org.eclipse.persistence</groupId>
    <artifactId>eclipselink</artifactId>
    <version>${eclipselink.version}</version>
    <exclusions>
        <exclusion>
            <groupId>org.ow2.asm</groupId>
            <artifactId>*</artifactId>
        </exclusion>
    </exclusions>
</dependency>
<dependency>
    <groupId>org.eclipse.persistence</groupId>
    <artifactId>org.eclipse.persistence.classfile</artifactId>
    <version>${eclipselink.classfile.version}</version>
</dependency>
```

The same works with the single modules, such as `org.eclipse.persistence.jpa`. Without Maven, put the jar on the class
path or the module path, in the same place as EclipseLink.

## Which library is used

| Available | EclipseLink uses |
|---|---|
| only ASM | ASM |
| only this library | the ClassFile API |
| both | ASM, or the ClassFile API with `-Declipselink.asm.service=classfile` |

An ASM without `asm-commons`, or older than 9.0, only counts if the system property asks for it with `ow2` or this library
is missing. Other libraries often bring such an ASM.

The choice is made once and holds for the whole JVM. The property has no effect in `persistence.xml`.

## Good to know

- Some other libraries need ASM themselves, whatever EclipseLink uses: for example Kryo 4 and GlassFish CORBA.
- It is slower than ASM: an application with the weaving agent started about 10 % slower, and weaving a class takes about
  twice as long once the JVM is warm. [Issue 3399](https://github.com/eclipse-ee4j/eclipselink/issues/3399) has the numbers.
- If the library does not fit the version of EclipseLink, it is not used. The message says whether a newer or an older one
  is needed.

## Build it

The library is not part of the main build. It needs JDK 24 or newer, and an installed or published
`org.eclipse.persistence.core` of the version in its `pom.xml`. From the root of the repository:

```shell
mvn install -DskipTests -pl :org.eclipse.persistence.core -am
mvn install -f foundation/org.eclipse.persistence.classfile/pom.xml
```
