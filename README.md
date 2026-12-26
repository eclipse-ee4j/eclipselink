[//]: # " Copyright (c) 2020, 2025 Oracle and/or its affiliates. All rights reserved. "
[//]: # " Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved. "
[//]: # "  "
[//]: # " This program and the accompanying materials are made available under the "
[//]: # " terms of the Eclipse Public License v. 2.0 which is available at "
[//]: # " http://www.eclipse.org/legal/epl-2.0, "
[//]: # " or the Eclipse Distribution License v. 1.0 which is available at "
[//]: # " http://www.eclipse.org/org/documents/edl-v10.php. "
[//]: # "  "
[//]: # " SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause "

| Version | Branch | Java | Latest on Maven Central |
|---------|--------|------|-------------------------|
| 6.0.x (in development) | `master` | 21+ (tested on 21; JDK 25 jobs not yet required) | [![Maven Central](https://img.shields.io/maven-central/v/org.eclipse.persistence/eclipselink.svg?versionPrefix=6.0&label=Maven%20Central)](https://central.sonatype.com/artifact/org.eclipse.persistence/eclipselink/versions) |
| 5.0.x | `5.0` | 17+ (tested on 17, 21 and 25) | [![Maven Central](https://img.shields.io/maven-central/v/org.eclipse.persistence/eclipselink.svg?versionPrefix=5.0&label=Maven%20Central)](https://central.sonatype.com/artifact/org.eclipse.persistence/eclipselink/versions) |
| 4.0.x | `4.0` | 11+ (tested on 17) | [![Maven Central](https://img.shields.io/maven-central/v/org.eclipse.persistence/eclipselink.svg?versionPrefix=4.0&label=Maven%20Central)](https://central.sonatype.com/artifact/org.eclipse.persistence/eclipselink/versions) |
| 3.0.x | `3.0` | 8+ (tested on 11) | [![Maven Central](https://img.shields.io/maven-central/v/org.eclipse.persistence/eclipselink.svg?versionPrefix=3.0&label=Maven%20Central)](https://central.sonatype.com/artifact/org.eclipse.persistence/eclipselink/versions) |
| 2.7.x | `2.7` | 8+ (tested on 11, 17 and 21) | [![Maven Central](https://img.shields.io/maven-central/v/org.eclipse.persistence/eclipselink.svg?versionPrefix=2.7&label=Maven%20Central)](https://central.sonatype.com/artifact/org.eclipse.persistence/eclipselink/versions) |

Java is the minimum Java version each line is compiled for, followed by the JDKs that its CI builds and
tests run on. See [SECURITY.md](SECURITY.md) for which versions receive security fixes.


# EclipseLink

The EclipseLink project's goal is to provide a complete persistence framework that is both
comprehensive and universal. It will run in any Java environment and read and write objects
to virtually any type of data source, including relational databases, XML, JSON, or EIS systems.
EclipseLink will focus on providing leading edge support, including advanced feature extensions,
for the dominant persistence standards for each target data source;
Jakarta Persistence for relational databases, Jakarta XML Binding for XML,
Jakarta Connectors for EIS and other types of legacy systems, and Service Data Objects (SDO).


This project is part of [the EclipseLink project](https://projects.eclipse.org/projects/ee4j.eclipselink).


## License

EclipseLink is dual licensed under an [EPL 2.0](LICENSE.md) and [EDL 1.0](LICENSE.md) license.


## Contributing

We use [contribution policy](CONTRIBUTING.md), which means we can only accept contributions under
the terms of [Eclipse Contributor Agreement](https://www.eclipse.org/legal/ECA.php).


## Links

* [Home page](https://eclipse.dev/eclipselink/)
* [Documentation](https://eclipse.dev/eclipselink/documentation/)
* [Javadoc](https://javadoc.io/doc/org.eclipse.persistence/eclipselink/latest/index.html)
* [Mailing list](https://accounts.eclipse.org/mailing-list/eclipselink-users)
* [Wiki](https://wiki.eclipse.org/EclipseLink) and [Examples](https://wiki.eclipse.org/EclipseLink/Examples) (read-only archive, mostly describing older releases)
* [Releases](https://github.com/eclipse-ee4j/eclipselink/releases)
* [Nightly builds](https://download.eclipse.org/rt/eclipselink/nightly/)
* [Maven snapshots repository](https://central.sonatype.com/repository/maven-snapshots/) (group `org.eclipse.persistence`), another output from the nightly builds
* [EclipseLink Persistence Test Applications](jpa/eclipselink.jpa.testapps/README.md)

## Reporting issues

Please report bugs and enhancement requests in [GitHub Issues](https://github.com/eclipse-ee4j/eclipselink/issues).

Hint: If it's possible, it helps if some test reproducer is attached to the new bug.
If it's not possible, attached entities and persistence.xml file should help too for JPA related bugs.
For MOXy, entities and XML or JSON resources/files are welcome.

Please do not report security vulnerabilities in GitHub Issues. Follow [SECURITY.md](SECURITY.md) instead.
