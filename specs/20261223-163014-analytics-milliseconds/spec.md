# Issue Resolution Specification: Preserve analytics event milliseconds

**Feature Branch**: `fix-analytics-milliseconds`

**Created**: 2026-12-23

**Status**: Draft

**Type**: Bug resolution

## Problem Statement

The browser SDKs report event times to the second. Two otherwise identical
pageviews within one second can look like a single retried event to a
consumer that deduplicates by payload.

## Reproduction

On Core revision `74be6de544`, use a browser clock at UTC−05:00.

1. Capture a pageview at 11:23:00.007 and another at 11:23:00.987.
2. Compare the two event `local_time` values before transmission.

**Expected:** The timestamps end in `00.007-05:00` and `00.987-05:00`.

**Actual:** Both end in `00-05:00`. This reproduces in both SDK formatters.

## Scope of Investigation

The Analytics and Events SDKs supply timestamps for pageviews and tracked
events. Traditional pages currently load the standalone Analytics bundle.
Core's ingestion validator accepts ISO 8601 timestamps with an offset.

## Root-Cause Hypothesis

Both SDKs omit fractional seconds when formatting local time.

## Fix Scope & Non-Goals

Preserve the browser's milliseconds and local offset. Do not introduce
event IDs, change retry or deduplication rules, or switch SDKs.

## Regression Risk

Consumers that require whole seconds may reject fractional timestamps.
Keep the field name, offset convention and compatibility with older clients.
Historical timestamps cannot recover discarded precision.

## Acceptance & Verification

- **AC-001:** Both SDKs distinguish the two times above and emit exactly
  three fractional digits, including `.000` on a whole second.
- **AC-002:** Pageviews and tracked events retain the original instant and
  UTC offset. Resending a captured event does not change its timestamp.
- **Verification:** Use fixed clocks in the existing formatter checks for
  both SDKs. Check the outgoing payloads and retain UTC and offset coverage.

## Assumptions

The browser clock provides milliseconds. Separate events captured in the
same millisecond can still be indistinguishable.
