#!/bin/bash -e
#
# Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License v. 2.0 which is available at
# http://www.eclipse.org/legal/epl-2.0,
# or the Eclipse Distribution License v. 1.0 which is available at
# http://www.eclipse.org/org/documents/edl-v10.php.
#
# SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
#

# Checks the versions that the build derives from the last commit, in a temporary clone of HEAD:
# - they don't depend on the default locale (Arabic has other digits, Thai another calendar)
# - commits of the same second, and an RC and the final release of the same commit, get different versions
# - the bundles and the p2 features get the same qualifier
# - bundles/eclipse, which isn't part of the main build, has the version of the root pom
# Runs only the validate phase of the root pom and of all modules of bundles/eclipse.
# Uncommitted changes are not checked: commit them first.
# Usage: etc/check-versions.sh [Maven options]

ROOT=$(cd "$(dirname "$0")/.." && pwd)
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
git -c advice.detachedHead=false clone -q "file://$ROOT" "$WORK/repo"
cd "$WORK/repo"
# The first version in the root pom is the one of its parent, which is the same
VERSION=$(sed -n 's/.*<version>\(.*\)<\/version>.*/\1/p' pom.xml | head -1)
BASE=${VERSION%%-*}
export GIT_AUTHOR_NAME=check GIT_AUTHOR_EMAIL=check@localhost GIT_COMMITTER_NAME=check GIT_COMMITTER_EMAIL=check@localhost
FAILED=0

# commit <seconds>: an empty commit at 01:48:<seconds> UTC
commit() {
    GIT_COMMITTER_DATE="2026-12-21T01:48:$1Z" git -c commit.gpgSign=false commit -q --allow-empty -m "check $1"
    ID=$(git rev-parse HEAD | cut -c1-10)
}

# JAVA_TOOL_OPTIONS sets the default locale like the operating system does: .mvn/jvm.config wins over it
# validate <pom directory> <language> <country> [Maven options]: the log has the values that the build sets
validate() {
    local dir=$1 options="-Duser.language=$2 -Duser.country=$3"
    shift 3
    (cd "$dir" && JAVA_TOOL_OPTIONS="$JAVA_TOOL_OPTIONS $options" mvn -B -X validate "$@") > "$WORK/log" 2>&1 && return
    echo "FAILED  mvn validate in $dir"
    grep -m5 '^\[ERROR\]' "$WORK/log" || tail -30 "$WORK/log"
    FAILED=1
}

# check <property> <expected>: compares with the value in the log
check() {
    local actual
    actual=$(sed -n "s/.*define property $1 = \"\(.*\)\"/\1/p" "$WORK/log" | sort -u)
    if [ "$2" = "$actual" ]; then echo "OK      $1 $2"; else echo "FAILED  $1: expected $2, got $actual"; FAILED=1; fi
}

# versions <version> <expected qualifier> <language> <country> [Maven options]
versions() {
    local version=$1 qualifier=$2
    shift 2
    git grep -lF "<version>$VERSION</version>" -- '*pom.xml' | while read -r pom; do
        sed "s/<version>$VERSION</<version>$version</" "$pom" > "$WORK/pom" && cat "$WORK/pom" > "$pom"
    done
    echo "$version, $1_$2"
    validate . "$@" -N
    check bundle.version "$BASE.$qualifier"
    check project.build.outputTimestamp "$TIME"
    validate bundles/eclipse "$@"
    check buildQualifier "$qualifier"
    check project.build.outputTimestamp "$TIME"
    git checkout -q .
}

# The build itself compares these poms with the feature.xml files
for pom in bundles/eclipse/pom.xml bundles/eclipse/site/pom.xml; do
    if grep -qF "<version>$VERSION</version>" "$pom"; then echo "OK      $pom $VERSION"
    else echo "FAILED  $pom: the parent version isn't $VERSION, the version of the root pom"; FAILED=1; fi
done

commit 07
TIME=2026-12-21T01:48:07Z
versions "$BASE-SNAPSHOT" "v20261221014807-$ID" en US "$@"
commit 34
TIME=2026-12-21T01:48:34Z
versions "$BASE-SNAPSHOT" "v20261221014834-$ID" ar EG "$@"
# another commit in the same second
commit 34
versions "$BASE-RC2" "RC2v20261221014834-$ID" th TH "$@"
versions "$BASE" "v20261221014834-$ID" th TH "$@"
exit $FAILED
