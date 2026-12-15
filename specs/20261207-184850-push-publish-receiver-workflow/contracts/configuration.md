# Contract: configuration

| Property | Type | Default | Read | Effect |
|----------|------|---------|------|--------|
| `FEATURE_FLAG_PUSH_PUBLISH_USE_DEFAULT_WORKFLOW_ON_RECEIVER` | boolean | `false` | at each ingest, via `Config.getBooleanProperty` | On: the receiver fires the content type's default `PUBLISH`, `UNPUBLISH`, `ARCHIVE` and `UNARCHIVE` action (when available from the content's current step), with all its actionlets, as the system user. Off: today's behaviour. |

- No REST, GraphQL or bundle-format change; `openapi.yaml` is untouched.
- Fallback: no default action, not available from the current step, or not permitted: direct call plus a WARN.
- Not affected: destroy-removals, `checkin`, the sender, the cascade page-publish path.
