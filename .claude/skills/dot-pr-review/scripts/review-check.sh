#!/usr/bin/env bash
# Usage: review-check.sh --run-dir <RUN_DIR>
#
# Proves the review ran before Stage 7 writes a report or Stage 8 posts anything. A run that skipped
# the reviewer agents or the validators produces no review, only a report that reads like one, so
# this check stands between the pipeline and every report.
#   --run-dir <dir>  the run directory of this review (RUN_DIR in SKILL.md)
#
# Assertions (each failure prints one line and makes the exit code 1):
#   ROSTER  <dir>/roster.txt is missing or names no launched reviewer instance (Stage 4)
#   SLICES  <dir>/slices/diff-slices.ok is missing: diff-slices.sh never printed OK (Stage 4)
#   GATE    <dir>/validation/validation-gate.ok is missing: validation-gate.sh never printed OK,
#           even on an empty finding list (Stage 6)
#
# Prints `OK reviewers=<n> validated=<n>`, or one line per failed assertion and then
# `NOT A REVIEW <failures>`.
# Exit codes: 0 every assertion holds, 1 an assertion failed, 2 usage error.

set -euo pipefail

usage() {
  awk 'NR > 1 && /^#/ { sub(/^# ?/, ""); print; next } NR > 1 { exit }' "$0" >&2
  exit "${1:-2}"
}

RUN_DIR=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --run-dir) RUN_DIR="${2:-}"; shift 2 ;;
    -h|--help) usage 0 ;;
    *) echo "ERROR: unknown argument $1" >&2; usage ;;
  esac
done

[[ -n "$RUN_DIR" ]] || { echo "ERROR: --run-dir is required" >&2; usage; }
[[ -d "$RUN_DIR" ]] || { echo "ERROR: $RUN_DIR is not a directory" >&2; exit 2; }

failures=0
fail() { echo "$1"; failures=$((failures + 1)); }

reviewers=0
if [[ -f "$RUN_DIR/roster.txt" ]]; then
  reviewers="$(awk 'NF && $1 !~ /^#/ { n++ } END { print n + 0 }' "$RUN_DIR/roster.txt")"
fi
[[ "$reviewers" -gt 0 ]] || fail "ROSTER no reviewer instance was launched ($RUN_DIR/roster.txt is missing or empty)"

[[ -f "$RUN_DIR/slices/diff-slices.ok" ]] || fail "SLICES diff-slices.sh never printed OK for this run"

validated=""
if [[ -f "$RUN_DIR/validation/validation-gate.ok" ]]; then
  validated="$(sed -n 's/^OK \([0-9][0-9]*\)$/\1/p' "$RUN_DIR/validation/validation-gate.ok" | head -1)"
fi
[[ -n "$validated" ]] || fail "GATE validation-gate.sh never printed OK for this run"

if [[ "$failures" -eq 0 ]]; then
  echo "OK reviewers=$reviewers validated=$validated"
  exit 0
fi
echo "NOT A REVIEW $failures"
exit 1
