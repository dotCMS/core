#!/usr/bin/env bash
# validation-gate.test.sh — drives scripts/validation-gate.sh on throwaway findings and validator
# files: the OK path, each assertion, the timed-out validator, an empty review, --out, and a
# validator severity that raises a finding but never lowers it.
# Run it from anywhere: bash scripts/tests/validation-gate.test.sh
set -uo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
script="$here/../validation-gate.sh"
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

# A fresh case: two findings, each with its own validator.
setup() { # setup <name>
  c="$work/$1"
  mkdir -p "$c/validation"
  printf '%s\n' '{"id":"F1","file":"a.ts","line":3,"claim":"x"}' '{"id":"F2","file":"b.java","line":9,"claim":"y"}' > "$c/findings.jsonl"
  printf 'SCORE: 90\nREASON: real\nAGENT: a111\n' > "$c/validation/F1.txt"
  printf 'SCORE: 40\nREASON: unsure\nAGENT: a222\n' > "$c/validation/F2.txt"
}
run() { # run <case dir> [extra args...]
  local cd="$1"; shift
  out="$(bash "$script" --findings "$cd/findings.jsonl" --dir "$cd/validation" "$@" 2>"$work/err")"
  code=$?
  last="$(printf '%s\n' "$out" | tail -1)"
}

setup good
run "$c"
expect "one validator per finding prints OK with the count" "$code $last" "0 OK 2"
contains "each finding gets a VALID line with its score and agent" "$out" "VALID F2 score=40 agent=a222"

setup missing
rm "$c/validation/F2.txt"
run "$c"
expect "a finding with no validator file fails" "$code $last" "1 FAILED 1"
contains "the missing finding is named" "$out" "MISSING F2"

setup extra
printf 'SCORE: 80\nREASON: r\nAGENT: a333\n' > "$c/validation/F9.txt"
run "$c"
contains "a validator file for no finding is EXTRA" "$out" "EXTRA F9"
expect "an extra file fails the gate" "$code" "1"

setup shared
printf 'SCORE: 85\nREASON: batched\nAGENT: a111\n' > "$c/validation/F2.txt"
run "$c"
contains "one agent scoring two findings is SHARED" "$out" "SHARED a111: F1,F2"
expect "batched validation fails the gate" "$code" "1"

setup noscore
printf 'REASON: no score\nAGENT: a222\n' > "$c/validation/F2.txt"
run "$c"
contains "a file without SCORE is MALFORMED" "$out" "MALFORMED F2"

setup noagent
printf 'SCORE: 70\nREASON: r\n' > "$c/validation/F2.txt"
run "$c"
contains "a file without AGENT is MALFORMED" "$out" "MALFORMED F2"

setup timeout
printf 'SCORE: 50\nREASON: no answer (timed out)\nAGENT: none\n' > "$c/validation/F2.txt"
run "$c"
expect "a timed-out validator recorded as 50 and none passes" "$code $last" "0 OK 2"

setup nonehigh
printf 'SCORE: 90\nREASON: guessed\nAGENT: none\n' > "$c/validation/F2.txt"
run "$c"
contains "AGENT: none with a score other than 50 is MALFORMED" "$out" "MALFORMED F2"

setup noid
printf '%s\n' '{"id":"F1","file":"a.ts"}' '{"file":"b.java"}' > "$c/findings.jsonl"
rm "$c/validation/F2.txt"
run "$c"
contains "a finding without an id is NOID" "$out" "NOID line 2"

setup dupid
printf '%s\n' '{"id":"F1","file":"a.ts"}' '{"id":"F1","file":"b.java"}' > "$c/findings.jsonl"
rm "$c/validation/F2.txt"
run "$c"
contains "two findings sharing an id is DUPID" "$out" "DUPID F1"

c="$work/empty"
mkdir -p "$c"
: > "$c/findings.jsonl"
run "$c"
expect "no findings and no validation dir is OK 0" "$code $last" "0 OK 0"

setup out
run "$c" --out "$c/validated.jsonl"
expect "--out carries each validator's score into its finding" \
  "$(jq -r 'select(.id=="F2") | "\(.validator.score) \(.validator.reason) \(.validator.agent)"' "$c/validated.jsonl")" "40 unsure a222"

setup raise
printf '%s\n' '{"id":"F1","file":"pom.xml","line":4,"severity":"Important","claim":"x"}' '{"id":"F2","file":"b.java","line":9,"severity":"Critical","claim":"y"}' > "$c/findings.jsonl"
printf 'SCORE: 90\nREASON: real\nSEVERITY: Critical\nAGENT: a111\n' > "$c/validation/F1.txt"
printf 'SCORE: 85\nREASON: real\nSEVERITY: Important\nAGENT: a222\n' > "$c/validation/F2.txt"
run "$c" --out "$c/validated.jsonl"
contains "a validator severity shows on the VALID line" "$out" "VALID F1 score=90 agent=a111 severity=Critical"
expect "a higher validator severity raises the finding and keeps the reviewer's" \
  "$(jq -r 'select(.id=="F1") | "\(.severity) \(.reviewer_severity) \(.validator.severity)"' "$c/validated.jsonl")" "Critical Important Critical"
expect "a lower validator severity never lowers the finding" \
  "$(jq -r 'select(.id=="F2") | "\(.severity) \(.reviewer_severity)"' "$c/validated.jsonl")" "Critical null"

setup badseverity
printf 'SCORE: 90\nREASON: real\nSEVERITY: Blocker\nAGENT: a222\n' > "$c/validation/F2.txt"
run "$c"
contains "a SEVERITY naming no severity is MALFORMED" "$out" "MALFORMED F2"

bash "$script" --findings "$work/good/findings.jsonl" > /dev/null 2>&1
expect "a missing --dir is a usage error" "$?" "2"

printf '\n%s passed, %s failed\n' "$passed" "$failed"
[ "$failed" -eq 0 ]
