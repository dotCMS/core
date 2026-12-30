# Contract

**Save**: `POST /api/v1/page/{pageId}/layout?variantName=`
Body as today plus optional `"scope": "PAGE" | "TEMPLATE"` and `"templateInode"`.

| Case with `scope: TEMPLATE` | Status |
|---|---|
| saved and published | 200, the rendered page as today |
| `templateInode` missing; page has its own layout; system or hand-coded template; a variant other than the default | 400 |
| user lacks edit or publish permission on the template | 403 |
| template changed since `templateInode` | 409 |

Nothing is written in any non-200 case.

Without `scope` the save does what it did before this feature: the page gets its own layout, or its own layout changes, also when it is made in a variant that shares it.

**Layout reference**: `GET /api/v1/page/{pageId}/layout/reference?variantName=` returns the layout reference of `data-model.md`: which template the page follows and what can be changed. Needs edit permission on the page.
