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

**Scope information**: `GET /api/v1/page/{pageId}/layout/scope?variantName=` returns the scope information of `data-model.md`. Needs edit permission on the page.

**Removal impact**: `POST /api/v1/page/{pageId}/layout/impact` with `{"scope": "...", "containers": [{"identifier": "...", "uuid": "..."}]}` returns `{"pages": n, "contents": n}`. Counts include pages the user cannot see; it never lists them.
