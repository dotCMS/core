#!/bin/sh
# Run apt-get update against the first Ubuntu mirror that works, and leave
# /etc/apt/sources.list.d/ubuntu.sources pointing at it so every later apt step
# in the image uses the same mirror. The image's original sources file is kept at
# /tmp/ubuntu.sources.original so the Dockerfile can put it back after its last apt
# step, which keeps the shipped image on Ubuntu's default sources.
#
# Usage: apt-select-mirror.sh "<mirror URL> [<mirror URL> ...]"
# The image's own sources (archive.ubuntu.com and security.ubuntu.com) are tried
# first, then each mirror in the order given. A mirror replaces both the archive
# and the security URI. Pass an empty string to try only the image's own sources.
# Release signatures are still checked against the image's Ubuntu keyring, so a
# mirror cannot alter packages.
set -eu
# The mirror list is split unquoted below; do not let a URL be expanded as a glob.
set -f

if [ $# -ne 1 ]; then
    echo "usage: apt-select-mirror.sh \"<mirror URL> [<mirror URL> ...]\"" >&2
    exit 2
fi

mirrors=$1
sources=/etc/apt/sources.list.d/ubuntu.sources
original=/tmp/ubuntu.sources.original
cp "$sources" "$original"

# Build the list of attempts: the default sources, then each mirror that applies.
# A mirror replaces the archive and security URIs, so sources that do not use them
# (ports.ubuntu.com on arm64) leave nothing to replace and retrying them is pointless.
set -- default
for mirror in $mirrors; do
    case "$mirror" in
        *[\&\\#]*)
            # These are special in the sed replacement below.
            echo "apt mirror ${mirror} contains &, # or \\, which is not supported" >&2
            exit 2
            ;;
    esac
    if grep -Eq 'http://(archive|security)\.ubuntu\.com' "$original"; then
        set -- "$@" "$mirror"
    else
        echo "apt mirror ${mirror} does not apply to these sources; skipping"
    fi
done

while [ $# -gt 0 ]; do
    mirror=$1
    shift
    if [ "$mirror" != default ]; then
        sed -E "s#http://(archive|security)\.ubuntu\.com/ubuntu/?#${mirror}#" "$original" > "$sources"
    fi
    # --error-on=any fails on any index that could not be fetched (apt-get update
    # otherwise only warns). While another mirror is left to try, a short timeout and
    # no retries keep an unreachable server to about ten seconds per address apt tries
    # (the archive names publish several). The last attempt has nothing to fall back
    # to, so it keeps apt's default timeout and retries and rides out a brief
    # network error instead of failing the build on it.
    limits=
    if [ $# -gt 0 ]; then
        limits="-o Acquire::http::Timeout=10 -o Acquire::Retries=0"
    fi
    # shellcheck disable=SC2086 # limits is a deliberate word list
    if apt-get update --error-on=any $limits; then
        echo "apt mirror: ${mirror}"
        exit 0
    fi
    if [ $# -gt 0 ]; then
        echo "apt update failed with mirror ${mirror}; trying the next one"
    fi
done

echo "apt update failed with every mirror" >&2
exit 1
