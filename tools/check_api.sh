#!/usr/bin/env bash
# Compare the published JVM signatures with the v2 baseline.
set -eu
cd "$(dirname "$0")/.."
jar=provider-api/build/libs/provider-api.jar
classes=$(jar tf "$jar" | grep '^app/anashot/api/.*\.class$' | sed 's/\.class$//; s,/,.,g' | LC_ALL=C sort)
javap -public -constants -classpath "$jar" $classes | sed '/^Compiled from/d' | diff -u provider-api/v2.api -
