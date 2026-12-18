# UI contract

The surfaces and test ids the implementation and its tests agree on. Visuals follow the Publishing
Queue v2 design (`EnvPortlet.jsx`, `DirectionV2.jsx`); text keys go in `Language.properties`.

## Publishing Queue

| Surface | Test id | Requirement |
|---|---|---|
| Environments button | `pq-publishing-environments-btn` | shown only with `hasAccessToPortlet('configuration')` (FR-011); opens the dialog |
| "Pushed by" column header / cell | `pq-bundles-col-pushed-by` / `pq-bundles-pushed-by` | name + Sent tag, Received + "from {host}", uploader, creator for New rows, no tag when unknown (FR-045) |
| Bulk Retry | `pq-bulk-retry` | sends only non-New ids (FR-009) |
| Date cells | `pq-bundles-created`, `pq-bundles-modified` | never clipped at ≥ 1280 px (FR-010) |
| Bundle details "Pushed by" | `pq-detail-pushed-by` | same information as the column (FR-045) |

## Publishing Environments dialog

| Surface | Test id | Notes |
|---|---|---|
| Dialog root | `pe-dialog` | header "Publishing Environments"; footer Cancel / Save |
| Environment list item | `pe-env-item` | name, endpoint count, push mode; right-click selects it and opens `pe-env-context-menu` (`pe-env-context-edit`, `pe-env-context-delete-history` where allowed, `pe-env-context-delete`) |
| New environment | `pe-env-new-btn` | also `pe-env-empty-add-btn` in the empty state |
| Environment actions menu | `pe-env-menu-btn` | Edit, Delete Push History, Delete |
| Who can send | `pe-env-who` | |
| Add Endpoint | `pe-endpoint-add-btn` | |
| Endpoint row | `pe-endpoint-row` | name + address, type, status, Enabled |
| Endpoint status | `pe-endpoint-status` | Checking… / Success / Failed (`pe-endpoint-status-failed`, reason in tooltip) / — (static) / — with "Status not available for this receiver" (`pe-endpoint-status-not-available`) / — Unsaved |
| Enabled switch | `pe-endpoint-enabled` | pending change |
| Endpoint row menu | `pe-endpoint-menu-btn` | Check Integrity (rules FR-032), Edit, Delete |
| Pending marker | `pe-pending-marker` | on every item with a pending change, `error` or `waitingOn` message |
| Save | `pe-save-btn` | disabled with no pending changes |
| Cancel | `pe-cancel-btn` | discard prompt when pending |
| Save result banner | `pe-save-banner` | "N saved, M failed" |
| Integrity banner | `pe-integrity-banner` | checking / could not start / in sync / failed / push history deleted or not; dismiss `pe-integrity-banner-dismiss` |
| Layers backdrop | `pe-layers-backdrop` | a click on it (not inside a layer) closes the topmost layer |
| Environment form | `pe-env-form` | name, push mode cards, who-can-send autocomplete |
| Endpoint form | `pe-endpoint-form` | name, type, Enabled, Dynamic fields or properties |
| Get Token | `pe-get-token-btn`, `pe-get-token-form` | hidden unless `canRequestToken`; password cleared after the request |
| Integrity results | `pe-integrity-results` | one section per type with conflicts; Fix (local / remote), Discard |
| Discard prompt | `pe-discard-confirm` | "Discard unsaved changes?" |
| Unlicensed state | `pe-unlicensed` | below Professional |
| Error state | `pe-load-error` | server message |

## Keyboard and layers (FR-026)

- The dialog opens with `closeOnEscape: false` and handles Escape and the mask click itself: when it is the topmost layer it closes at once (no pending changes) or opens the discard prompt.
- Every nested layer (forms, Get Token inside the endpoint form, confirmations, Integrity results, discard prompt, menus) is drawn inside the dialog, over `pe-layers-backdrop`. Escape, a click on the backdrop, or a click on the mask closes only the topmost one, and focus returns to the element that opened it; with none open, they act like Cancel.
- A fully successful Save closes the dialog with `{ saved: n }`, and the queue confirms it with a success toast.
