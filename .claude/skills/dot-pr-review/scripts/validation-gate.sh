#!/usr/bin/env bash
# Usage: validation-gate.sh --findings <consolidated.jsonl> --dir <validation-dir> [--out <validated.jsonl>]
#
# Proves Stage 6 validated every finding with its own validator before Stage 7 writes the report.
#   --findings <file>  the consolidated findings of Stage 5, one JSON object per line, each with an
#                      "id" (F1, F2, ...). An empty file means no findings.
#   --dir <dir>        one file per finding, <dir>/<id>.txt, holding the validator's answer:
#                        SCORE: <0-100>
#                        REASON: <one line>
#                        AGENT: <the agentId the Agent tool returned for that validator>
#                      A validator that timed out or never ran is recorded as SCORE: 50 with
#                      AGENT: none. A CI, Maven or Docs validator also answers
#                        SEVERITY: <Critical|Important|Quality>
#                      the severity of the rule row the finding matches.
#   --out <file>       write the findings back with a "validator" object {score, reason, agent, and
#                      severity when given}, for Stage 6's filter and Stage 8's cards. A validator
#                      severity above the reviewer's raises the finding's "severity" and keeps the
#                      reviewer's as "reviewer_severity"; it never lowers it.
#
# Assertions (each failure prints one line and makes the exit code 1):
#   NOID       a finding has no "id"
#   DUPID      two findings share an id
#   MISSING    a finding has no <id>.txt
#   EXTRA      a <id>.txt belongs to no finding
#   MALFORMED  a file lacks a SCORE: 0-100, REASON: or AGENT: line, says AGENT: none with a
#              score other than 50, or has a SEVERITY: line naming no severity
#   SHARED     one agent scored more than one finding (validators batched instead of one each)
#
# Prints one `VALID <id> score=<n> agent=<agent>` line per finding, then `OK <n>` or `FAILED <n>`.
# On OK it writes <dir>/validation-gate.ok (creating <dir> when there were no findings), which
# review-check.sh reads; every run deletes it first, so a failed gate leaves none.
# Exit codes: 0 every assertion holds, 1 an assertion failed or jq is missing, 2 usage error.

set -euo pipefail

usage() {
  awk 'NR > 1 && /^#/ { sub(/^# ?/, ""); print; next } NR > 1 { exit }' "$0" >&2
  exit "${1:-2}"
}

FINDINGS="" DIR="" OUT=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --findings) FINDINGS="${2:-}"; shift 2 ;;
    --dir) DIR="${2:-}"; shift 2 ;;
    --out) OUT="${2:-}"; shift 2 ;;
    -h|--help) usage 0 ;;
    *) echo "ERROR: unknown argument $1" >&2; usage ;;
  esac
done

[[ -n "$FINDINGS" && -n "$DIR" ]] || { echo "ERROR: --findings and --dir are required" >&2; usage; }
[[ -f "$FINDINGS" ]] || { echo "ERROR: $FINDINGS is not a file" >&2; exit 2; }
command -v jq > /dev/null || { echo "ERROR: jq is required" >&2; exit 1; }

rm -f "$DIR/validation-gate.ok"

failures=0
fail() { echo "$1"; failures=$((failures + 1)); }

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# Ids in file order; a row with no id is reported and skipped.
line_no=0
: > "$work/ids"
while IFS= read -r row || [[ -n "$row" ]]; do
  line_no=$((line_no + 1))
  [[ -z "${row//[[:space:]]/}" ]] && continue
  id="$(printf '%s' "$row" | jq -r '.id // empty' 2>/dev/null || true)"
  if [[ -z "$id" ]]; then
    fail "NOID line $line_no"
    continue
  fi
  echo "$id" >> "$work/ids"
done < "$FINDINGS"

while IFS= read -r id; do
  fail "DUPID $id"
done < <(sort "$work/ids" | uniq -d)

: > "$work/agents"
: > "$work/results"
while IFS= read -r id; do
  file="$DIR/$id.txt"
  if [[ ! -f "$file" ]]; then
    fail "MISSING $id"
    continue
  fi
  score="$(sed -n 's/^SCORE:[[:space:]]*\([0-9][0-9]*\)[[:space:]]*$/\1/p' "$file" | head -1)"
  reason="$(sed -n 's/^REASON:[[:space:]]*//p' "$file" | head -1)"
  agent="$(sed -n 's/^AGENT:[[:space:]]*//p' "$file" | head -1 | sed 's/[[:space:]]*$//')"
  if [[ -z "$score" || "$score" -gt 100 || -z "$reason" || -z "$agent" ]]; then
    fail "MALFORMED $id (needs SCORE: 0-100, REASON: and AGENT: lines)"
    continue
  fi
  if [[ "$agent" == "none" && "$score" != "50" ]]; then
    fail "MALFORMED $id (AGENT: none is only for an unanswered validator, recorded as SCORE: 50)"
    continue
  fi
  severity="$(sed -n 's/^SEVERITY:[[:space:]]*//p' "$file" | head -1 | sed 's/[[:space:]]*$//')"
  if grep -q '^SEVERITY:' "$file" && [[ "$severity" != "Critical" && "$severity" != "Important" && "$severity" != "Quality" ]]; then
    fail "MALFORMED $id (SEVERITY: must be Critical, Important or Quality)"
    continue
  fi
  [[ "$agent" != "none" ]] && printf '%s %s\n' "$agent" "$id" >> "$work/agents"
  jq -cn --arg id "$id" --argjson score "$score" --arg reason "$reason" --arg agent "$agent" --arg severity "$severity" \
    '{id: $id, score: $score, reason: $reason, agent: $agent} + (if $severity == "" then {} else {severity: $severity} end)' >> "$work/results"
  echo "VALID $id score=$score agent=$agent${severity:+ severity=$severity}"
done < <(awk '!seen[$0]++' "$work/ids")

if [[ -d "$DIR" ]]; then
  while IFS= read -r file; do
    id="$(basename "$file" .txt)"
    grep -qxF "$id" "$work/ids" || fail "EXTRA $id"
  done < <(find "$DIR" -maxdepth 1 -type f -name '*.txt' | sort)
fi

while IFS= read -r agent; do
  ids="$(awk -v a="$agent" '$1 == a { print $2 }' "$work/agents" | sort | paste -sd, -)"
  fail "SHARED $agent: $ids"
done < <(awk '{ print $1 }' "$work/agents" | sort | uniq -d)

if [[ -n "$OUT" ]]; then
  jq -c --slurpfile r "$work/results" '
    {"Quality": 1, "Important": 2, "Critical": 3} as $rank
    | . as $f
    | ($r | map(select(.id == $f.id)) | first) as $v
    | if $v then
        . + {validator: ({score: $v.score, reason: $v.reason, agent: $v.agent}
                         + (if $v.severity then {severity: $v.severity} else {} end))}
        | if $v.severity and (($rank[$v.severity] // 0) > ($rank[$f.severity // ""] // 0))
          then . + {severity: $v.severity, reviewer_severity: ($f.severity // null)}
          else . end
      else . end
  ' "$FINDINGS" > "$OUT"
fi

count="$(awk '!seen[$0]++' "$work/ids" | wc -l | tr -d ' ')"
if [[ "$failures" -eq 0 ]]; then
  echo "OK $count"
  mkdir -p "$DIR"
  echo "OK $count" > "$DIR/validation-gate.ok"
  exit 0
fi
echo "FAILED $failures"
exit 1
