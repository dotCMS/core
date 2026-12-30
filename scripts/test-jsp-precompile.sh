#!/usr/bin/env bash
# Requires installed project dependencies, including the core-web WAR.
set -euo pipefail
cd "$(dirname "$0")/.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
maven=(./mvnw -pl :dotcms-core -DskipTests -Ddocker.skip=true -Dmaven.build.cache.enabled=false)
page=html/portlet/ext/contentlet/edit_contentlet.jsp
servlet=org/apache/jsp/html/portlet/ext/contentlet/edit_005fcontentlet_jsp.class

# Check both the published WAR and the exploded app used by Docker.
"${maven[@]}" package -Dprod=true
unzip -q dotCMS/target/*-war.war WEB-INF/web.xml 'WEB-INF/classes/org/apache/jsp/*' -d "$work/war"
for app in "$work/war" dotCMS/target/dist/dotserver/tomcat-*/webapps/ROOT; do
    test -s "$app/WEB-INF/classes/$servlet"
    grep -Fq "<url-pattern>/$page</url-pattern>" "$app/WEB-INF/web.xml"
done

# A new, invalid entry point must fail the build, not silently fall back to Tomcat.
cp -R dotCMS/src/main/webapp "$work/webapp"
printf '%s\n' '<%= missingJspVariable %>' > "$work/webapp/broken.jsp"
if "${maven[@]}" prepare-package -Dprod=true -Dlegacy.webapp.dir="$work/webapp" > "$work/invalid.log" 2>&1; then
    echo 'Invalid JSP passed production compilation' >&2
    exit 1
fi
grep -F 'missingJspVariable' "$work/invalid.log" || { tail -50 "$work/invalid.log"; exit 1; }

# Switching back without a clean must restore on-demand compilation.
"${maven[@]}" package
unzip -q dotCMS/target/*-war.war WEB-INF/web.xml "$page" -d "$work/dev"
unzip -Z1 dotCMS/target/*-war.war > "$work/entries"
if grep -q '^WEB-INF/classes/org/apache/jsp/' "$work/entries"; then
    echo 'Development WAR contains stale JSP classes' >&2
    exit 1
fi
for app in "$work/dev" dotCMS/target/dist/dotserver/tomcat-*/webapps/ROOT; do
    test ! -e "$app/WEB-INF/classes/$servlet"
    test -s "$app/$page"
    cmp dotCMS/src/main/webapp/WEB-INF/web.xml "$app/WEB-INF/web.xml"
done
