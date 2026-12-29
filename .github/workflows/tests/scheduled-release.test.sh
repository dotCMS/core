#!/usr/bin/env bash
#
# Behaviour tests for cicd_scheduled_release.yml, which picks the next free release
# version for today and dispatches the '-6 Release Process' workflow with it.
#
# The steps are extracted from the workflow itself and executed with `gh` and `date`
# stubbed, the way the runner executes a `shell: bash` step
# (`bash --noprofile --norc -eo pipefail`), so the shell that ships is the shell under test.
#
# Run:  bash .github/workflows/tests/scheduled-release.test.sh
# Deps: bash 4+, jq, awk.

set -uo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
WORKFLOW="${1:-$REPO_ROOT/.github/workflows/cicd_scheduled_release.yml}"
WORKDIR="$(mktemp -d)"
trap 'rm -rf "$WORKDIR"' EXIT

if ((BASH_VERSINFO[0] < 4)); then
  echo "ERROR: bash 4+ required (found $BASH_VERSION)." >&2
  exit 2
fi

# Pull the `run: |` block belonging to a given step id out of the workflow and dedent it.
extract_step() {
  local step_id="$1" dest="$2"
  awk -v want="$step_id" '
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
  ' "$WORKFLOW" > "$dest"

  if [[ ! -s "$dest" ]]; then
    echo "ERROR: could not extract step '$step_id' from $WORKFLOW" >&2
    exit 2
  fi
}

extract_step next-version "$WORKDIR/next-version.sh"
extract_step dispatch "$WORKDIR/dispatch.sh"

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

# Stub of `gh`. Refs are filtered by prefix like the real matching-refs endpoint, and the
# step's own --jq filter runs against the fixture, so the filters are under test too.
gh() {
  local filter='' path='' args=("$@") i
  for ((i = 0; i < ${#args[@]}; i++)); do
    case "${args[i]}" in
      --jq) filter="${args[i+1]}" ;;
      repos/*) path="${args[i]}" ;;
    esac
  done
  case "$1 $2" in
    'workflow run') printf '%s\n' "$*" > "$DISPATCH_FILE" ;;
    'run list')
      [[ "$FAIL_ON" != runs ]] || { echo 'HTTP 502' >&2; return 1; }
      jq -r "$filter" <<< "$FIXTURE_RUNS" ;;
    api*)
      local prefix="refs/${path#*/git/matching-refs/}"
      if [[ -n "$FAIL_ON" && "$prefix" == "refs/$FAIL_ON"* ]]; then echo 'HTTP 502' >&2; return 1; fi
      printf '%s' "$FIXTURE_REFS" \
        | jq -Rn --arg p "$prefix" '[inputs | select(startswith($p)) | {ref: .}]' \
        | jq -r "$filter" ;;
    *) echo "unexpected gh call: $*" >&2; return 1 ;;
  esac
}
# 2026-12-28 is a Monday. Honours the format the step asks for.
date() {
  local fmt="${*: -1}"
  fmt="${fmt//%y/26}"; fmt="${fmt//%m/12}"; fmt="${fmt//%d/28}"
  printf '%s\n' "${fmt#+}"
}
export -f gh date

#   $1 description, $2 expected version ("" = the step must fail and output nothing),
#   $3 existing refs (newline separated), $4 release runs JSON, $5 lookup that fails
version_case() {
  local desc="$1" want="$2" refs="${3:-}" runs="${4:-[]}" fail_on="${5:-}"
  local out="$WORKDIR/output" log="$WORKDIR/log" rc got want_rc=0
  : > "$out"
  [[ -n "$want" ]] || want_rc=1
  REPO=dotCMS/core GH_TOKEN=stub GITHUB_OUTPUT="$out" GITHUB_STEP_SUMMARY=/dev/null \
    FIXTURE_REFS="$refs" FIXTURE_RUNS="$runs" FAIL_ON="$fail_on" DISPATCH_FILE=/dev/null \
    bash --noprofile --norc -eo pipefail "$WORKDIR/next-version.sh" > "$log" 2>&1
  rc=$?
  got="$(sed -n 's/^release_version=//p' "$out")"
  if [[ "$rc" == "$want_rc" && "$got" == "$want" ]]; then
    check "$desc" true
  else
    check "$desc" false "want [$want] rc=$want_rc, got [$got] rc=$rc: $(tail -3 "$log")"
  fi
}

echo "== Next version =="
version_case "nothing released today starts at 01" 26.12.28-01
version_case "01 taken gives 02" 26.12.28-02 $'refs/tags/v26.12.28-01\nrefs/heads/release-26.12.28-01'
version_case "01 and 02 taken gives 03" 26.12.28-03 $'refs/tags/v26.12.28-01\nrefs/tags/v26.12.28-02'
version_case "a gap is not reused, so versions never go backwards" 26.12.28-04 'refs/tags/v26.12.28-03'
version_case "08 and 09 are decimal, not octal" 26.12.28-10 $'refs/tags/v26.12.28-08\nrefs/tags/v26.12.28-09'
version_case "10 sorts above 9" 26.12.28-11 $'refs/tags/v26.12.28-10\nrefs/tags/v26.12.28-09'
version_case "an unpadded tag counts" 26.12.28-04 'refs/tags/v26.12.28-3'
version_case "a branch left by a failed release counts" 26.12.28-02 'refs/heads/release-26.12.28-01'
version_case "other dates and LTS tags do not count" 26.12.28-01 \
  $'refs/tags/v26.12.27-05\nrefs/tags/v26.12.28_lts_v07\nrefs/heads/release-26.12.27-05'
version_case "counter exhausted fails" '' 'refs/tags/v26.12.28-99'

echo "== Releases still running =="
version_case "a running release that has no tag yet counts" 26.12.28-02 '' \
  '[{"status":"in_progress","displayTitle":"Release 26.12.28-01"}]'
version_case "a queued release with a Java override counts" 26.12.28-02 '' \
  '[{"status":"queued","displayTitle":"Release 26.12.28-01 [25.0.1-open]"}]'
version_case "a finished run that never created a tag frees its number" 26.12.28-01 '' \
  '[{"status":"completed","displayTitle":"Release 26.12.28-01"}]'

echo "== A failed lookup never becomes 'nothing released yet' =="
version_case "tags lookup fails" '' '' '[]' tags
version_case "branches lookup fails" '' '' '[]' heads
version_case "runs lookup fails" '' '' '[]' runs

echo "== Dispatch =="
dispatched="$WORKDIR/dispatched"
REPO=dotCMS/core GH_TOKEN=stub RELEASE_VERSION=26.12.28-01 DISPATCH_FILE="$dispatched" \
  GITHUB_STEP_SUMMARY=/dev/null \
  bash --noprofile --norc -eo pipefail "$WORKDIR/dispatch.sh" > /dev/null 2>&1
want='workflow run cicd_6-release.yml --repo dotCMS/core --ref main -f release_version=26.12.28-01'
got="$(cat "$dispatched" 2>/dev/null)"
# Only release_version is sent, so every other input keeps the release workflow's default.
check "runs the release from main with only release_version" \
  "$([[ "$got" == "$want" ]] && echo true || echo false)" "want [$want] got [$got]"

echo "== Schedule =="
cron="$(grep -A1 -E "^[[:space:]]*- cron:" "$WORKFLOW" | sed 's/^[[:space:]]*//')"
check "Mondays and Thursdays at 9:00 US Eastern" \
  "$([[ "$cron" == "- cron: '0 9 * * 1,4'"$'\n'"timezone: 'America/New_York'" ]] && echo true || echo false)" "got [$cron]"

echo "== Bot-started release =="
# The dispatched run's actor is github-actions[bot], which claude-code-action refuses unless
# allowed_bots names it. The release then ships with an empty description.
notes="$REPO_ROOT/.github/workflows/cicd_comp_ai-release-notes-phase.yml"
claude_step="$(awk '/^      - / { on = 0; step = "" } { step = step $0 "\n" }
  /uses: anthropics\/claude-code-action@/ { on = 1 } on { out = step } END { printf "%s", out }' "$notes")"
check "release notes accept a release started by github-actions" \
  "$(grep -qE "^          allowed_bots: 'github-actions'$" <<< "$claude_step" && echo true || echo false)" \
  "no allowed_bots: 'github-actions' in the claude-code-action step of $notes"

echo
echo "pass=$pass fail=$fail"
[[ $fail -eq 0 ]]
