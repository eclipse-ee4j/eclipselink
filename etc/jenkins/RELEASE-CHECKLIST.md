<!-- Generated with the assistance of Claude Code (Anthropic) -->
# EclipseLink release checklist

These are the steps a committer takes to publish a release from this branch. Some are done by
`etc/jenkins/release.sh` (the Jenkins release job). The rest are manual. When a manual step is
scripted, update this file in the same pull request.

## 1. Before the release

- [ ] Check licences: run the Eclipse Dash license tool on the components of the SBOMs that are
      distributed (see section 4), and resolve anything it reports as restricted.
      The `license-check` profile in `boms/dependencies/pom.xml` runs the tool, but CI does not run it.
- [ ] Review the changes to `bundles/src/main/sbom/third-party-packages.yaml` since the last release
      (`git log -p <last-release-tag>.. -- bundles/src/main/sbom/third-party-packages.yaml`). Each new
      package root in a third-party jar should be that jar's own code; code from another component needs
      Maven metadata or a `--claim` so the SBOMs list it.

## 2. Maven Central (`release.sh`)

`release.sh` builds with `-Poss-release,staging,central-release` and deploys every module that sets
the `deploy` property. Each module's SBOM is attached and deployed with it, so there is no manual step,
only checks:

- [ ] Every deployed module in the staging repository has `<artifactId>-<version>-cyclonedx.json`, with
      `specVersion` 1.6. There must be no `-cyclonedx.xml` files. If there are, the EE4J parent's
      `makeAggregateBom` has run again.
- [ ] `org.eclipse.persistence:eclipselink` also has `eclipselink-<version>-zip-cyclonedx.json`, the
      SBOM of `eclipselink-<version>.zip`.
- [ ] `org.eclipse.persistence:moxy-standalone` has `moxy-standalone-<version>-cyclonedx.json`, the
      SBOM of its zip.
- [ ] Both zips contain `jlib/classfile/org.eclipse.persistence.classfile.jar`. It is missing without an error
      if they are built on a JDK older than 24.
- [ ] `eclipselink-<version>-monitoring-cyclonedx.json` is **not** in the staging repository. It is
      only for section 4.

## 3. download.eclipse.org (manual)

`release.sh` does not copy the installer zip to the download site. The committer who does it copies the
zip to `rt/eclipselink/releases/<version>/` as `eclipselink-<version>.v<date>-<sha>.zip`, and must also:

- [ ] Copy `bundles/eclipselink/target/eclipselink-<version>-zip-cyclonedx.json` next to the zip, renamed to
      the zip's base name: `eclipselink-<version>.v<date>-<sha>-cyclonedx.json`.
- [ ] Write checksum files for both the zip and its SBOM:
      `sha256sum <file> > <file>.sha256` and `sha512sum <file> > <file>.sha512`.
- [ ] Do the same for `moxy-standalone` if its zip is published there.
- [ ] Update the downloads page (eclipse-ee4j/eclipselink-website) to link the SBOM and the checksum files.

Nightly and milestone zips (`etc/jenkins/prepare_nightly.sh`, `publish_nightly.sh`) should get the same
SBOM and checksum files.

## 4. sbom.eclipse.org (Eclipse Foundation SBOM registry)

The registry is a Dependency-Track instance. Upload the **monitoring** SBOMs to it, not the distributed
ones. A monitoring SBOM is the distributed SBOM plus the dependencies that users supply themselves
(`provided` scope, such as JDBC drivers), listed with scope `optional`. That way a vulnerability in one of
those still shows up for EclipseLink. Monitoring SBOMs are built but not deployed:

| Product | SBOM to upload |
|---|---|
| `eclipselink` | `bundles/eclipselink/target/eclipselink-<version>-monitoring-cyclonedx.json` |
| `eclipselink-dist` | `bundles/eclipselink/target/eclipselink-<version>-zip-cyclonedx.json` |
| `moxy-standalone` | `bundles/moxy-standalone/target/bom.json` (also deployed as `moxy-standalone-<version>-cyclonedx.json`) |

- [ ] One-time setup: ask the Eclipse Foundation (HelpDesk) for upload permission, naming the three products.
- [ ] One-time setup: add a GitHub workflow that uses the `upload-sbom` action from `eclipse-csi/workflows`.
- [ ] For each release: upload the three SBOMs, with the release version.

References: <https://csi.eclipse.dev/security-handbook/sbom/>
