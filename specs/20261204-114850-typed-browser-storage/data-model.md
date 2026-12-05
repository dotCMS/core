# Data Model: Typed browser storage

Everything here lives only in the browser. There is no server-side data.

## Entry (declared in code)

| Field | Type | Notes |
|---|---|---|
| `kind` | `'preference' \| 'history' \| 'cache' \| 'handoff' \| 'contract'` | Set by the builder |
| `path` | `string` | Dotted path in the registry, e.g. `uve.palette.layout`. Assigned by `defineDotStorage`, not by the developer |
| `defaultValue` | `T` | Returned whenever no valid stored value exists. For handoff entries it is `null` |
| `check` | `(raw: unknown) => T \| undefined` | Required unless `T` is `boolean`, `number` or `string` (research R5) |
| `version` | `number` | Default `1`. Stored values with another version read as the default |
| `area` | `'local' \| 'session'` | Defaults: handoff → `session`; contract → as declared; all others → `local` |
| `scope` | `'user' \| 'app'` | Defaults: preference and history → `user`; cache, handoff and contract → `app` |
| `max` | `number?` | History only. Keeps the newest `max` items |
| `rawKey` | `string?` | Contract only. The exact stored name |

**Validation**:
- History requires an array default.
- `max` must be a positive integer.
- A contract's `rawKey` must not start with `dotcms:`.
- Two contracts must not share a `rawKey`. `defineDotStorage` logs this as an error in development, and a registry unit test asserts it.

## Registry

A frozen tree whose leaves are entries. `defineDotStorage(tree)` assigns paths, builds a `path → entry` index used by the sweep and by eviction, and returns the same tree with its types intact. There is one registry per app (`DOT_STORAGE`). It is the source of truth for the startup sweep.

Entries in this change:

| Path | Kind | Type | Default | Check |
|---|---|---|---|---|
| `uve.palette.layout` | preference | `DotPaletteViewMode` (`'grid' \| 'list'`) | `'grid'` | `oneOf('grid', 'list')` |
| `uve.palette.sort` | preference | `DotPaletteSortOption` (`{ orderby: 'name' \| 'usage', direction: 'ASC' \| 'DESC' }`) | `DEFAULT_PALETTE_SORT` (`name` / `ASC`) | `asPaletteSort` (both fields must be one of the allowed values) |
| `uve.palette.favorites` | preference | `DotCMSContentType[]` | `[]` | `asArrayOf(asFavoriteContentType)` (object with string `id`, `variable` and `name`) |

## Stored value (in Web Storage)

| Entry kind | Key | Value |
|---|---|---|
| All except contract | `dotcms:<scope>:<path>`, with `<scope>` = `app` or `u=<encodeURIComponent(userId)>` | `{"v": <version>, "at": <epoch ms>, "d": <data>}` |
| contract | `rawKey` | Raw string, or JSON for non-string data |

Example: `dotcms:u=dotcms.org.1:uve.palette.layout` → `{"v":1,"at":1796380800000,"d":"list"}`

## Storage context (in memory)

| Field | Type | Source |
|---|---|---|
| `userId` | `string \| null` | `LoginService.auth.user.userId` (the principal, never the impersonated user) |
| `loginAs` | `boolean` | `LoginService.auth.isLoginAs` |

### When values are written or kept in memory

| Context | Per-user entries | Shared entries |
|---|---|---|
| `userId === null` | Read: default. Write: overlay only | Read and write storage |
| `userId` set, `loginAs === false` | Read and write that user's keys | Read and write storage |
| `userId` set, `loginAs === true` | Read the admin's keys. Write: overlay only | Read and write storage |

Any change to the context clears the overlay and bumps `revision`.

## Overlay (in memory)

`Map<storageKey, value>` holds values that were set but not written: during Login As, before the user is known, when storage is blocked, or when storage is still full after eviction. `get` checks it before storage. It is cleared on any context change, and it disappears on reload.

## Lifecycle

- **Handoff**: `set` puts the value in session storage. The first `take` returns it and deletes it. After that, `take` returns `null`. When storage is full, handoff keys are removed oldest first, after cache and history keys.
- **History**: each `set` trims the array to the newest `max` items. When storage is full, history keys are removed oldest first, after cache keys.
- **Version bump**: an old stored value reads as the default and is deleted when read.
- **Removed or renamed entry**: the startup sweep deletes its keys.
