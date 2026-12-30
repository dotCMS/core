#!/usr/bin/env bash
#
# Behaviour tests for the Clear Release Hold job in cicd_6-release.yml, which removes the
# "Hold Release" label from the PRs that a successful release shipped.
#
# The step is extracted from the workflow itself and executed with `gh` stubbed, the way the
# runner executes a `shell: bash` step (`bash --noprofile --norc -eo pipefail`), so the shell
# that ships is the shell under test.
#
# Run:  bash .github/workflows/tests/release-hold-cleanup.test.sh
# Deps: bash 4+, jq, awk.

set -uo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
WORKFLOW="${1:-$REPO_ROOT/.github/workflows/cicd_6-release.yml}"
WORKDIR="$(mktemp -d)"
trap 'rm -rf "$WORKDIR"' EXIT

if ((BASH_VERSINFO[0] < 4)); then
  echo "ERROR: bash 4+ required (found $BASH_VERSION)." >&2
  exit 2
fi

# Pull the `run: |` block belonging to a given step id out of the workflow and dedent it.
awk -v want="clear-hold" '
  $0 ~ "^[[:space:]]*id:[[:space:]]*" want "[[:space:]]*$" { found = 1; next }
  found && !collecting && /^[[:space:]]*run:[[:space:]]*\|[[:space:]]*$/ {
    match($0, /^[[:space:]]*/); run_indent = RLENGTH
    collecting = 1; next
  }
  collecting {
    if ($0 ~ /^[[:space:]]*$/) { print ""; next }
    match($0, /^[[:space:]]*/)
    if (RLENGTH <= run_indent) exit
    print substr($0, run_indent + 3)
  }
' "$WORKFLOW" > "$WORKDIR/step.sh"
if [[ ! -s "$WORKDIR/step.sh" ]]; then
  echo "ERROR: could not extract step 'clear-hold' from $WORKFLOW" >&2
  exit 2
fi

pass=0
fail=0

check() {
  local desc="$1" ok="$2" detail="${3:-}"
  if [[ "$ok" == true ]]; then
    pass=$((pass + 1)); printf '  ok   %s\n' "$desc"
  else
    fail=$((fail + 1)); printf '  FAIL %s\n        %s\n' "$desc" "$detail"
  fi
}

# Stub of `gh`. A merge commit's name says how it relates to the release commit, so
# `ahead-12` answers "ahead" (the release contains it). Removed labels are recorded.
gh() {
  case "$*" in
    'api graphql '*)
      [[ "$FAIL_ON" != list ]] || { echo 'HTTP 502' >&2; return 1; }
      printf '%s\n' "$FIXTURE_PRS" ;;
    'api repos/dotCMS/core/actions/runs/42 --jq .created_at') echo '2026-12-28T14:00:00Z' ;;
    'api repos/dotCMS/core/compare/'*'...release-commit'*)
      local sha="${2#*/compare/}"; sha="${sha%%...*}"
      [[ "$FAIL_ON" != "$sha" ]] || { echo 'HTTP 502' >&2; return 1; }
      echo "${sha%-*}" ;;
    'api -X DELETE repos/dotCMS/core/issues/'*'/labels/Hold%20Release'*)
      local n="${4#*/issues/}"; n="${n%%/*}"
      [[ "$FAIL_ON" != "delete-$n" ]] || { echo 'HTTP 404' >&2; return 1; }
      echo "$n" >> "$REMOVED" ;;
    *) echo "unexpected gh call: $*" >&2; return 1 ;;
  esac
}
export -f gh

# pr <number> <relation to the release commit> [labeled at ("" = unknown)]
pr() {
  jq -nc --argjson n "$1" --arg sha "$2-$1" --arg at "${3-2026-12-27T10:00:00Z}" \
    '{number: $n, mergeCommit: {oid: $sha}, timelineItems: {nodes: (
        [{createdAt: "2026-12-28T23:00:00Z", label: {name: "Another label"}}]
        + (if $at == "" then [] else [{createdAt: $at, label: {name: "Hold Release"}}] end))}}'
}
prs() { printf '%s\n' "$@" | jq -sc '{data: {repository: {pullRequests: {nodes: map(select(. != null))}}}}'; }

#   $1 description, $2 PRs whose label must be removed, $3 PR list, $4 call that fails, $5 want rc
clear_case() {
  local desc="$1" want="$2" log="$WORKDIR/log" removed="$WORKDIR/removed" rc got
  : > "$removed"
  REPO=dotCMS/core GH_TOKEN=stub RUN_ID=42 RELEASE_COMMIT=release-commit HOLD_LABEL='Hold Release' \
    GITHUB_STEP_SUMMARY=/dev/null FIXTURE_PRS="$3" FAIL_ON="${4:-}" REMOVED="$removed" \
    bash --noprofile --norc -eo pipefail "$WORKDIR/step.sh" > "$log" 2>&1
  rc=$?
  got="$(paste -sd' ' "$removed")"
  if [[ "$rc" == "${5:-0}" && "$got" == "$want" ]]; then
    check "$desc" true
  else
    check "$desc" false "want [$want] rc=${5:-0}, got [$got] rc=$rc: $(tail -3 "$log")"
  fi
}

echo "== Which PRs are cleared =="
clear_case "nothing on hold" '' "$(prs)"
clear_case "every PR in the release is cleared" '12 13' "$(prs "$(pr 12 ahead)" "$(pr 13 ahead)")"
clear_case "the PR the release was cut from is cleared" '12' "$(prs "$(pr 12 identical)")"
clear_case "a PR merged after the release was cut keeps its label" '12' "$(prs "$(pr 12 ahead)" "$(pr 13 behind)")"
clear_case "a PR that is not in the released line keeps its label" '' "$(prs "$(pr 12 diverged)")"
clear_case "a PR labeled while the release was running keeps its label" '13' \
  "$(prs "$(pr 12 ahead 2026-12-28T14:20:00Z)" "$(pr 13 ahead 2026-12-28T13:59:59Z)")"
clear_case "a PR labeled at an unknown time keeps its label" '' "$(prs "$(pr 12 ahead '')")"

echo "== Failures leave the hold in place =="
clear_case "the PR list cannot be read" '' '' list 1
clear_case "one PR cannot be compared" '13' "$(prs "$(pr 12 ahead)" "$(pr 13 ahead)")" ahead-12
clear_case "one label cannot be removed" '13' "$(prs "$(pr 12 ahead)" "$(pr 13 ahead)")" delete-12

echo "== Wiring =="
block="$(awk '/^  clear-hold:/ { on = 1; print; next } on && /^  [a-z#]/ { exit } on { print }' "$WORKFLOW")"
missing=''
for part in "!contains(needs.*.result, 'failure')" "needs.release.result == 'success'" \
  "needs.release-prepare.outputs.is_latest == 'true'"; do
  grep -F -- "$part" <<< "$block" > /dev/null || missing+="[$part] "
done
check "only runs after a successful, non-LTS release" "$([[ -z "$missing" ]] && echo true || echo false)" "missing: $missing"
check "a failed cleanup does not fail the release" \
  "$(grep -qx '    continue-on-error: true' <<< "$block" && echo true || echo false)"
check "uses the same label as the scheduler" \
  "$([[ "$(grep -h "HOLD_LABEL: " "$WORKFLOW" "$REPO_ROOT/.github/workflows/cicd_scheduled_release.yml" | sort -u | wc -l | tr -d ' ')" == 1 ]] && echo true || echo false)"

echo
echo "pass=$pass fail=$fail"
[[ $fail -eq 0 ]]
