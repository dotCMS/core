#!/usr/bin/env bash
# Run the deployment workflow's publisher without contacting a registry.
set -euo pipefail
cd "$(dirname "$0")/../../.."
workflow=.github/workflows/cicd_comp_deployment-phase.yml
action=.github/actions/core-cicd/deployment/deploy-docker/action.yml
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

echo '1. Each native runner builds one platform and pushes only by digest'
yq -o=json '.jobs' "$workflow" | jq -e '
  .deployment.needs == "native" and
  (.deployment.steps | any(.[]; .id == "publish-manifests" and (.if | contains("DOCKER_DEPLOY")))) and
  (.native | ."runs-on" == "${{ matrix.runner }}" and
    (.strategy.matrix.include | length == 2 and
      any(.[]; .arch == "amd64" and (.runner | startswith("ubuntu-") and (endswith("-arm") | not))) and
      any(.[]; .arch == "arm64" and .runner == "ubuntu-24.04-arm")) and
    any(.steps[]; .id == "docker_build_dev" and (.with."build-contexts" | contains("steps.docker_build.outputs.digest"))) and
    [.steps[] | select(.id == "docker_build" or .id == "docker_build_dev") |
      .with.docker_platforms] == ["linux/${{ matrix.arch }}","linux/${{ matrix.arch }}"])
' >/dev/null
yq -o=json '.runs.steps' "$action" | jq -e '
  all(.[]; (.uses // "" | contains("setup-qemu")) | not) and
  any(.[]; (.uses // "" | contains("build-push-action")) and
    (.with.outputs | contains("push-by-digest=true")) and
    (.with.outputs | contains("inputs.do_deploy")) and
    (.with.tags == null) and (.with.push == null))
' >/dev/null

# Buildx includes non-runnable attestations alongside the platform manifests.
yq -e '.jobs.deployment.steps[] | select(.id == "publish-manifests") | .run' "$workflow" > "$tmp/publish.sh"
export LOG="$tmp/pushes"
cat > "$tmp/docker" <<'STUB'
#!/usr/bin/env bash
set -eu
[[ "$1 $2" == "buildx imagetools" && "$3" == create ]] || exit 1
if [[ "$4" == --dry-run ]]; then
  printf '{"manifests":[{"platform":{"os":"linux","architecture":"amd64"}},{"annotations":{"vnd.docker.reference.type":"attestation-manifest"},"platform":{"os":"unknown","architecture":"unknown"}},{"platform":{"os":"linux","architecture":"%s"}}]}\n' "${SECOND_ARCH:-arm64}"
else
  echo "$*" >> "$LOG"
fi
STUB
chmod +x "$tmp/docker"
export PATH="$tmp:$PATH"
export MAIN_TAGS='dotcms/dotcms:nightly dotcms/dotcms:nightly_abcdef0'
export DEV_TAGS='dotcms/dotcms-dev:nightly'
export DEPLOY_DEV=true
export MAIN_AMD64 MAIN_ARM64 DEV_AMD64 DEV_ARM64
MAIN_AMD64=sha256:$(printf '%064d' 1)
MAIN_ARM64=sha256:$(printf '%064d' 2)
DEV_AMD64=sha256:$(printf '%064d' 3)
DEV_ARM64=sha256:$(printf '%064d' 4)

echo '2. Apply all aliases once to each image with its own pair of digests'
bash -eo pipefail "$tmp/publish.sh"
diff -u - "$LOG" <<EOF
buildx imagetools create --tag dotcms/dotcms:nightly --tag dotcms/dotcms:nightly_abcdef0 dotcms/dotcms@$MAIN_AMD64 dotcms/dotcms@$MAIN_ARM64
buildx imagetools create --tag dotcms/dotcms-dev:nightly dotcms/dotcms-dev@$DEV_AMD64 dotcms/dotcms-dev@$DEV_ARM64
EOF

echo '3. Missing or wrong platform must not move a tag'
: > "$LOG"
if MAIN_ARM64='' bash -eo pipefail "$tmp/publish.sh" > "$tmp/error"; then exit 1; fi
grep -q 'invalid platform digest' "$tmp/error"
if SECOND_ARCH=amd64 bash -eo pipefail "$tmp/publish.sh" > "$tmp/error"; then exit 1; fi
grep -q 'Expected linux/amd64 and linux/arm64' "$tmp/error"
[[ ! -s "$LOG" ]]
yq -e '.jobs.promote-latest.if | contains("needs.deployment.outputs.docker_published")' \
  .github/workflows/cicd_6-release.yml >/dev/null
