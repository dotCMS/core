#!/usr/bin/env bash
#
# Behaviour tests for the Notify Failure job in cicd_6-release.yml, which tells Slack that a
# release failed and links the jobs that broke.
#
# The step that lists the failed jobs is extracted from the workflow itself and executed with
# `gh` stubbed, the way the runner executes a `shell: bash` step
# (`bash --noprofile --norc -eo pipefail`), so the shell that ships is the shell under test.
#
# Run:  bash .github/workflows/tests/release-failure-alert.test.sh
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
awk -v want="failed-jobs" '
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
  echo "ERROR: could not extract step 'failed-jobs' from $WORKFLOW" >&2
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

# Stub of `gh api`: runs the step's own --jq filter against the fixture.
gh() {
  local filter='' args=("$@") i
  for ((i = 0; i < ${#args[@]}; i++)); do
    [[ "${args[i]}" != --jq ]] || filter="${args[i+1]}"
  done
  case "$*" in
    *'repos/dotCMS/core/actions/runs/42/attempts/2/jobs'*) ;;
    *) echo "unexpected gh call: $*" >&2; return 1 ;;
  esac
  [[ "$FIXTURE_JOBS" != error ]] || { echo 'HTTP 502' >&2; return 1; }
  jq -r "$filter" <<< "$FIXTURE_JOBS"
}
export -f gh

# job <name> <conclusion> <id> [failed step]
job() {
  jq -nc --arg n "$1" --arg c "$2" --arg u "https://example.test/job/$3" --arg s "${4:-}" \
    '{name: $n, conclusion: $c, html_url: $u,
      steps: ([{name: "Checkout", conclusion: "success"}]
              + (if $s == "" then [] else [{name: $s, conclusion: "failure"}] end))}'
}
jobs() { printf '%s\n' "$@" | jq -sc '{jobs: .}'; }

#   $1 description, $2 expected list, $3 jobs API response ("error" = the call fails)
list_case() {
  local desc="$1" want="$2" out="$WORKDIR/output" log="$WORKDIR/log" rc got
  : > "$out"
  REPO=dotCMS/core RUN_ID=42 RUN_ATTEMPT=2 GH_TOKEN=stub GITHUB_OUTPUT="$out" FIXTURE_JOBS="$3" \
    bash --noprofile --norc -eo pipefail "$WORKDIR/step.sh" > "$log" 2>&1
  rc=$?
  # Multi-line output: list<<DELIMITER ... DELIMITER
  got="$(awk '/^list<</ { end = substr($0, 7); next } $0 == end { exit } { print }' "$out")"
  if [[ "$rc" == 0 && "$got" == "$want" ]] && grep -q '^list<<' "$out"; then
    check "$desc" true
  else
    check "$desc" false "want [$want], got [$got] rc=$rc: $(tail -3 "$log")"
  fi
}

finalize="$(job 'Finalize / Final Status' failure 9 'Check Final Status')"

echo "== Failed jobs =="
list_case "links the failed job and names the step, without the Finalize echo" \
  '• <https://example.test/job/1|Release / Release SBOM> at _Download SBOM Artifacts_' \
  "$(jobs "$(job 'Build / Build' success 3)" "$(job 'Release / Release SBOM' failure 1 'Download SBOM Artifacts')" "$finalize")"
list_case "lists every failed job" \
  $'• <https://example.test/job/1|A> at _s1_\n• <https://example.test/job/2|B> at _s2_' \
  "$(jobs "$(job A failure 1 s1)" "$(job B failure 2 s2)" "$finalize")"
list_case "a timed out job has no failed step but is still linked" \
  '• <https://example.test/job/1|Build / Build>' \
  "$(jobs "$(job 'Build / Build' timed_out 1)" "$finalize")"
list_case "skipped, cancelled and running jobs are left out" \
  '• <https://example.test/job/1|A> at _s1_' \
  "$(jobs "$(job A failure 1 s1)" "$(job B skipped 2)" "$(job C cancelled 3)" '{"name":"D","conclusion":null,"html_url":"x","steps":[]}')"
list_case "if only Finalize failed, that is the failure" \
  '• <https://example.test/job/9|Finalize / Final Status> at _Check Final Status_' \
  "$(jobs "$finalize")"

echo "== The alert goes out even when the jobs cannot be listed =="
list_case "jobs lookup fails" '' error

echo "== Wiring =="
block="$(awk '/^  notify-failure:/ { on = 1; print; next } on && /^  [a-z#]/ { exit } on { print }' "$WORKFLOW")"
missing=''
for needed in verify-branch initialize release-prepare build deployment promote-latest bump-min-sdk-version release finalize report; do
  grep -E '^    needs:' <<< "$block" | grep -qE "[[ ,]${needed}[] ,]" || missing+="$needed "
done
check "waits for every stage that can fail a release" \
  "$([[ -z "$missing" ]] && echo true || echo false)" "missing from needs: $missing"
check "links the run itself" \
  "$(grep -qF 'actions/runs/${{ github.run_id }}' <<< "$block" && echo true || echo false)"

echo
echo "pass=$pass fail=$fail"
[[ $fail -eq 0 ]]
