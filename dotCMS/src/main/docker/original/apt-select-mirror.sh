#!/bin/sh
# Run apt-get update against the first Ubuntu mirror that works, and leave
# /etc/apt/sources.list.d/ubuntu.sources pointing at it so every later apt step
# in the image uses the same mirror.
#
# Usage: apt-select-mirror.sh "<mirror URL> [<mirror URL> ...]"
# The image's own sources (archive.ubuntu.com and security.ubuntu.com) are tried
# first, then each mirror in the order given. A mirror replaces both the archive
# and the security URI. Release signatures are still checked against the image's
# Ubuntu keyring, so a mirror cannot alter packages.
set -eu

sources=/etc/apt/sources.list.d/ubuntu.sources
original=/tmp/ubuntu.sources.original
cp "$sources" "$original"

for mirror in default $1; do
    if [ "$mirror" != default ]; then
        # Point the archive and security URIs at this mirror. Sources that do not use
        # them (ports.ubuntu.com on arm64) are left alone, and retrying them is pointless.
        sed -E "s#http://(archive|security)\.ubuntu\.com/ubuntu/?#${mirror}#" "$original" > "$sources"
        if cmp -s "$sources" "$original"; then
            echo "apt mirror ${mirror} does not apply to these sources; skipping"
            continue
        fi
    fi
    # --error-on=any fails on any index that could not be fetched (apt-get update
    # otherwise only warns). The timeout and zero retries make an unreachable server
    # cost seconds instead of minutes.
    if apt-get update --error-on=any \
        -o Acquire::http::Timeout=10 -o Acquire::Retries=0; then
        echo "apt mirror: ${mirror}"
        rm -f /tmp/ubuntu.sources.original
        exit 0
    fi
    echo "apt update failed with mirror ${mirror}; trying the next one"
done

echo "apt update failed with every mirror" >&2
exit 1
