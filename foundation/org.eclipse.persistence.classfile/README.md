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

With this library EclipseLink does not need ASM. EclipseLink reads and generates class files, for example to weave
entities. By default it uses ASM for that. If this library is there, it uses the
[ClassFile API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/classfile/package-summary.html)
of the JDK (`java.lang.classfile`) instead.

It needs Java SE 24 or newer. It is released together with EclipseLink and has the same version. It is not part of
`eclipselink.jar`, but an optional dependency of it. The EclipseLink and MOXy archives contain it in `jlib/classfile`.

## Use it

Add the library next to EclipseLink:

```xml
<dependency>
    <groupId>org.eclipse.persistence</groupId>
    <artifactId>eclipselink</artifactId>
    <version>${eclipselink.version}</version>
</dependency>
<dependency>
    <groupId>org.eclipse.persistence</groupId>
    <artifactId>org.eclipse.persistence.classfile</artifactId>
    <version>${eclipselink.version}</version>
</dependency>
```

The same works with the single modules, such as `org.eclipse.persistence.jpa`. Without Maven, put the jar on the class
path or the module path, in the same place as EclipseLink.

ASM is not used any more then, but it can stay. To leave it out, exclude it from EclipseLink:

```xml
<exclusions>
    <exclusion>
        <groupId>org.ow2.asm</groupId>
        <artifactId>*</artifactId>
    </exclusion>
</exclusions>
```

The command line tool `jaxb-compiler` uses ASM if it is there. To use this library instead, remove the ASM jars from
`jlib/asm` of the EclipseLink archive, or from `jlib` of the MOXy archive.

## Which library is used

| Available | EclipseLink uses |
|---|---|
| only ASM | ASM |
| only this library | the ClassFile API |
| both, on Java SE 24 or newer | the ClassFile API |
| both on the class path, on an older Java SE | ASM |

An older Java SE does not start if this library is on the module path.

To go back to ASM without removing the library, set the system property `-Declipselink.asm.service=ow2`. The choice is made
once and holds for the whole JVM. The property has no effect in `persistence.xml`.

## Good to know

- Some other libraries need ASM themselves, whatever EclipseLink uses: for example Kryo 4 and GlassFish CORBA.
- It is slower than ASM: an application with the weaving agent started about 10 % slower, and weaving a class takes about
  twice as long once the JVM is warm. [Issue 3399](https://github.com/eclipse-ee4j/eclipselink/issues/3399) has the numbers.
- Use the library and EclipseLink in the same version. A library that does not fit is not used, and a message says so.

## Build it

The main build contains the library on JDK 24 and newer, and leaves it out on an older JDK. To build only the library and
what it needs, run this in the root of the repository:

```shell
mvn install -DskipTests -pl :org.eclipse.persistence.classfile -am
```
