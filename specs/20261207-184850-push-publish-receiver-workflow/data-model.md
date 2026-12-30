# Data Model

No new entities, tables, columns or index fields.

- **Feature flag** `FEATURE_FLAG_PUSH_PUBLISH_USE_DEFAULT_WORKFLOW_ON_RECEIVER`: boolean, default `false`, read at ingest time. See [contracts/configuration.md](contracts/configuration.md).
- **Workflow step**: existing workflow task records, written by the workflow engine when the default action fires. The receiver does not write them directly.
- **State transitions affected** (flag on): working to live (`PUBLISH`), live to working (`UNPUBLISH`), working to archived (`ARCHIVE`), archived to working (`UNARCHIVE`). Destroy is not affected.
