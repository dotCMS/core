#!/usr/bin/env bash
# Generates Markdown and JSONL twins into the HTML Javadoc output directory.
# Usage: tools/javadoc-doclet/generate.sh <version> <base-url> [output-dir]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
VERSION="${1:?release version is required}"
BASE_URL="${2:?javadocs base URL is required}"
OUTPUT="${3:-$ROOT/dotCMS/target/site/apidocs}"

"$ROOT/mvnw" -ntp -pl :dotcms-javadoc-doclet -am package -DskipTests
DOCLET_JAR="$(ls -1 "$ROOT"/tools/javadoc-doclet/target/dotcms-javadoc-doclet-*.jar | grep -v original | head -1)"
if [[ -z "${DOCLET_JAR}" || ! -f "${DOCLET_JAR}" ]]; then
  echo "Doclet jar is missing. Build tools/javadoc-doclet first." >&2
  exit 1
fi

# Generated Immutable types must exist or javadoc cannot resolve the source tree.
"$ROOT/mvnw" -ntp -pl :dotcms-core -am compile -DskipTests

SOURCEPATH="$ROOT/dotCMS/src/main/java:$ROOT/dotCMS/src/enterprise/java"
if [[ -d "$ROOT/dotCMS/target/generated-sources/annotations" ]]; then
  SOURCEPATH="$SOURCEPATH:$ROOT/dotCMS/target/generated-sources/annotations"
fi

CLASSPATH="$ROOT/dotCMS/target/classes"
DEP_CP_FILE="$ROOT/dotCMS/target/javadoc-doclet-classpath.txt"
"$ROOT/mvnw" -ntp -pl :dotcms-core -q dependency:build-classpath \
  -DincludeScope=compile \
  -Dmdep.outputFile="$DEP_CP_FILE"
if [[ -f "$DEP_CP_FILE" ]]; then
  CLASSPATH="$CLASSPATH:$(cat "$DEP_CP_FILE")"
fi

mkdir -p "$OUTPUT"
rm -rf "$OUTPUT/markdown" "$OUTPUT/jsonl"
rm -f "$OUTPUT/types.jsonl" "$OUTPUT/members.jsonl"
java --add-modules jdk.javadoc \
  -cp "$DOCLET_JAR" \
  com.dotcms.javadoc.doclet.DocletLauncher \
  --output "$OUTPUT" \
  --version "$VERSION" \
  --base-url "$BASE_URL" \
  --sourcepath "$SOURCEPATH" \
  --classpath "$CLASSPATH"

test -s "$OUTPUT/types.jsonl"
test -s "$OUTPUT/members.jsonl"
test -s "$OUTPUT/markdown/com/dotmarketing/portlets/contentlet/business/ContentletAPI.md"
test -s "$OUTPUT/jsonl/com/dotmarketing/portlets/contentlet/business/ContentletAPI.jsonl"
