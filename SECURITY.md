[//]: # " Copyright (c) 2021 Oracle and/or its affiliates. All rights reserved. "
[//]: # " Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved. "
[//]: # "  "
[//]: # " This program and the accompanying materials are made available under the "
[//]: # " terms of the Eclipse Public License v. 2.0 which is available at "
[//]: # " http://www.eclipse.org/legal/epl-2.0, "
[//]: # " or the Eclipse Distribution License v. 1.0 which is available at "
[//]: # " http://www.eclipse.org/org/documents/edl-v10.php. "
[//]: # "  "
[//]: # " SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause "

# Security Policy

This Eclipse Foundation project follows the
[Eclipse Foundation Security Policy](https://www.eclipse.org/security/policy/)
and the [Eclipse Foundation Baseline Security Policy](https://www.eclipse.org/security/baseline/).

## How To Report a Vulnerability

If you think you have found a vulnerability in EclipseLink, please report it
to us through coordinated disclosure.

**Please do not report security vulnerabilities through public GitHub issues,
pull requests, discussions or mailing lists.**

Instead, submit a confidential report through the
[Eclipse Foundation Vulnerability Reporting Tracker](https://gitlab.eclipse.org/security/vulnerability-reports/-/work_items/new?issue%5Bconfidential%5D=true).

You can find more information about reporting and disclosure on the
[Eclipse Foundation Security page](https://www.eclipse.org/security/).

Please send your report as plain text without attachments, and include as
much of the following information as you can, so that we can triage it
quickly:

* The type of issue (for example SQL injection, XML external entity
  processing or unsafe deserialization)
* The affected EclipseLink version(s) and module(s), such as JPA, MOXy or DBWS
* The impact of the issue, including how an attacker might exploit it
* Step-by-step instructions to reproduce the issue
* The location of the affected source code (tag, branch, commit or URL)
* The configuration required to reproduce the issue, including the JDK,
  database and application server where relevant
* Proof-of-concept or exploit code, if possible

## Supported Versions

Security fixes are applied to affected branches according to the support
levels listed below. Please stay on the latest release of your line.
Releases are listed on [GitHub Releases](https://github.com/eclipse-ee4j/eclipselink/releases) and
[Maven Central](https://central.sonatype.com/artifact/org.eclipse.persistence/eclipselink/versions).

| Version         | Branch   | Specification            | Minimum Java | Security fixes |
|-----------------|----------|--------------------------|--------------|----------------|
| 6.0.x (next)    | `master` | Jakarta Persistence 4.0  | 21           | :white_check_mark: In development |
| 5.0.x           | `5.0`    | Jakarta Persistence 3.2  | 17           | :white_check_mark: Yes |
| 4.0.x           | `4.0`    | Jakarta Persistence 3.1  | 11           | :white_check_mark: Yes |
| 3.0.x           | `3.0`    | Jakarta Persistence 3.0  | 8            | :warning: Critical fixes only |
| 2.7.x           | `2.7`    | Java Persistence API 2.2 | 8            | :warning: Critical fixes only |
| 2.6.x and older |          |                          |              | :x: No |

Milestone and release candidate builds are for testing only and are not
supported in production. Versions and branches not listed above, including
the 3.1 milestone, do not receive security fixes.

If you are not sure whether a version is affected or supported, ask through
the confidential reporting channel above rather than in a public forum.
