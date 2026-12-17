#!/usr/bin/env bash
# review-check.test.sh — drives scripts/review-check.sh on throwaway run directories: a complete run,
# each missing piece, a skipped pipeline, and the markers diff-slices.sh and validation-gate.sh write.
# Run it from anywhere: bash scripts/tests/review-check.test.sh
set -uo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
check="$here/../review-check.sh"
slices="$here/../diff-slices.sh"
gate="$here/../validation-gate.sh"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

passed=0
failed=0
ok() { printf 'ok    %s\n' "$1"; passed=$((passed + 1)); }
nok() { printf 'FAIL  %s\n%s\n' "$1" "${2:-}" | sed 's/^/      /;1s/^      //'; failed=$((failed + 1)); }
expect() { # expect <name> <got> <want>
  if [ "$2" = "$3" ]; then ok "$1"; else nok "$1" "want [$3]
got  [$2]"; fi
}
contains() { # contains <name> <haystack> <needle>
  case "$2" in *"$3"*) ok "$1" ;; *) nok "$1" "missing [$3] in
[$2]" ;; esac
}

# A complete run: two reviewers on the roster, slices cut, three findings through the gate.
setup() { # setup <name>
  c="$work/$1"
  mkdir -p "$c/slices" "$c/validation"
  printf '%s\n' 'java-code-reviewer-1.jsonl' '' 'historical-reviewer.jsonl' > "$c/roster.txt"
  echo "OK slices=2" > "$c/slices/diff-slices.ok"
  echo "OK 3" > "$c/validation/validation-gate.ok"
}
run() { # run <run dir>
  out="$(bash "$check" --run-dir "$1" 2>"$work/err")"
  code=$?
  last="$(printf '%s\n' "$out" | tail -1)"
}

setup good
run "$c"
expect "a complete run prints OK with the reviewer and validated counts" "$code $last" "0 OK reviewers=2 validated=3"

setup noroster
rm "$c/roster.txt"
run "$c"
contains "no roster is ROSTER" "$out" "ROSTER"
expect "no roster is not a review" "$code $last" "1 NOT A REVIEW 1"

setup emptyroster
printf '\n# none launched\n' > "$c/roster.txt"
run "$c"
contains "a roster with no instance is ROSTER" "$out" "ROSTER"

setup noslices
rm "$c/slices/diff-slices.ok"
run "$c"
contains "no diff-slices marker is SLICES" "$out" "SLICES"
expect "no diff-slices marker is not a review" "$code" "1"

setup nogate
rm "$c/validation/validation-gate.ok"
run "$c"
contains "no gate marker is GATE" "$out" "GATE"

setup zerofindings
echo "OK 0" > "$c/validation/validation-gate.ok"
run "$c"
expect "a review with no findings that went through the gate is OK" "$code $last" "0 OK reviewers=2 validated=0"

c="$work/skipped"
mkdir -p "$c"
run "$c"
expect "a skipped pipeline fails all three" "$code $last" "1 NOT A REVIEW 3"

bash "$check" > /dev/null 2>&1
expect "a missing --run-dir is a usage error" "$?" "2"

# The markers come from the scripts themselves.
c="$work/markers"
mkdir -p "$c/slices"
printf '%s\n' 'diff --git a/a.txt b/a.txt' '--- a/a.txt' '+++ b/a.txt' '@@ -1 +1 @@' '-x' '+y' > "$c/pr.diff"
echo "a.txt" > "$c/changed-files.txt"
echo "a.txt" > "$c/slices/historical-reviewer.txt"
bash "$slices" --out "$c/slices" --expect "$c/changed-files.txt" --diff "$c/pr.diff" "$c/slices/historical-reviewer.txt" > /dev/null 2>&1
expect "diff-slices.sh writes its marker on OK" "$(cat "$c/slices/diff-slices.ok" 2>/dev/null)" "OK slices=1"
printf '%s\n' 'a.txt' 'b.txt' > "$c/changed-files.txt"
bash "$slices" --out "$c/slices" --expect "$c/changed-files.txt" --diff "$c/pr.diff" "$c/slices/historical-reviewer.txt" > /dev/null 2>&1
expect "a failed re-slice removes the marker" "$([ -e "$c/slices/diff-slices.ok" ] && echo present || echo absent)" "absent"

: > "$c/findings.jsonl"
bash "$gate" --findings "$c/findings.jsonl" --dir "$c/validation" > /dev/null 2>&1
expect "validation-gate.sh writes its marker on OK, empty list included" "$(cat "$c/validation/validation-gate.ok" 2>/dev/null)" "OK 0"
echo '{"id":"F1","file":"a.txt","line":1}' > "$c/findings.jsonl"
bash "$gate" --findings "$c/findings.jsonl" --dir "$c/validation" > /dev/null 2>&1
expect "a failed gate removes the marker" "$([ -e "$c/validation/validation-gate.ok" ] && echo present || echo absent)" "absent"

printf '\n%s passed, %s failed\n' "$passed" "$failed"
[ "$failed" -eq 0 ]
