# Browser storage (`dot-storage`)

Every value core-web keeps in `localStorage` or `sessionStorage` is declared once, in `DOT_STORAGE` (`@dotcms/data-access`), and read and written only through dot-storage. Each value gets:

- a type;
- a check that rejects bad stored data;
- a default;
- a per-user key;
- a defined fate when storage fills up.

Nothing in dot-storage throws because of what is stored or because storage is blocked. A read returns a value that passed its check, or the default.

This guide uses the UVE palette as the example. It keeps the view, sort and favorites per user.

## 1. Declare the entry in `DOT_STORAGE`

Add the entry to the tree in `core-web/libs/data-access/src/lib/dot-storage/dot-storage.registry.ts`. Its place in the tree is its path, and the path is part of the stored key.

```ts
export const DOT_STORAGE = defineDotStorage({
    uve: {
        palette: {
            layout: preference<DotPaletteViewMode>('grid', oneOf('grid', 'list')),
            sort: preference<DotPaletteSortOption>(DEFAULT_PALETTE_SORT, asPaletteSort),
            favorites: preference<DotCMSContentType[]>([], asArrayOf(asFavoriteContentType))
        }
    }
});
```

`DOT_STORAGE.uve.palette.layout` is stored as `dotcms:u=<userId>:uve.palette.layout`, with the value wrapped as `{"v":1,"at":<time>,"d":"list"}`.

**Every entry must be declared in `DOT_STORAGE`**, which loads at app startup. Don't call `defineDotStorage` from a feature library or a lazily loaded chunk. The startup sweep (section 5) only knows the entries declared before it runs, so it would delete that entry's stored values on every load. In development, `dotStorage` reports with `console.error` (once per path) an entry that no `defineDotStorage` call declared.

A true/false, number or text default needs no check (`preference(false)`). Any other default must come with one, or it doesn't compile. Build checks from `asBoolean`, `asNumber`, `asString`, `oneOf(...)`, `asArrayOf(check)` and `asRecordOf(check)`, or write one: `(raw: unknown) => T | undefined`, where `undefined` means invalid. The checks and the `Check<T>` type are defined in `@dotcms/utils` (`libs/utils/src/lib/value-checks/value-checks.ts`) and re-exported from `@dotcms/data-access`, so import them from either.

When the stored shape changes, raise the entry's `version` (`preference(..., { version: 2 })`). Values saved under the old version then read as the default and are deleted.

## 2. Choose a kind

The kind decides where the value lives, whether it is per user, and what happens when storage is full. Any entry can override `area` and `scope` when it is declared.

| Kind | For | Lives in | Per user or shared | When storage is full |
|---|---|---|---|---|
| `preference(default, check?)` | Choices the user expects to stay: layout, view modes, collapsed panels, dismissed banners | `localStorage` | Per user | Never removed |
| `history(default, check, { max })` | Recent items: recent queries, last folder. Append new items at the end; `max` keeps the newest | `localStorage` | Per user | Removed oldest first, after every cache entry |
| `cache(default, check?)` | Data the app can fetch again | `localStorage` | Shared | Removed first, oldest first |
| `handoff(check)` | A one-time value one screen passes to the next. Read it with `dotStorage.take`, which deletes it | `sessionStorage` | Shared | Removed oldest first, after every cache and history entry |
| `contract(rawKey, check?, { area })` | A value older code (JSPs, dotcms-js) reads under a fixed name. Stored raw: text as is, anything else as JSON | As declared | Shared | Never removed |

A contract's `rawKey` must not start with `dotcms:`, and two contracts must not share one. Both mistakes are reported with `console.error` in development.

## 3. Read and write it

All three ways read and write the same stored value, and all of them follow changes made elsewhere: another tab, another part of the app, or a change of user.

**In a SignalStore: `withStoredState`.** Map top-level state fields to entries. The palette store does this:

```ts
export const DotPaletteListStore = signalStore(
    withState<DotPaletteListState>(DEFAULT_STATE),
    withStoredState({
        layoutMode: DOT_STORAGE.uve.palette.layout,
        sort: DOT_STORAGE.uve.palette.sort,
        favorites: DOT_STORAGE.uve.palette.favorites
    }),
    // ...
);
```

On init each field takes the stored value. After that, `patchState` saves the change, and a change made elsewhere patches the field. The state type must declare each field with the entry's type, or it doesn't compile.

**In a component or service: `injectStored`.** It returns a writable signal, and needs an injection context.

```ts
readonly view = injectStored(DOT_STORAGE.uve.palette.layout);
// this.view.set('list') saves it; the template reads view().
```

**Outside Angular, or in a plain service: `dotStorage`.** `DotFavoriteContentTypeService` keeps favorites this way:

```ts
const FAVORITES = DOT_STORAGE.uve.palette.favorites;

dotStorage.get(FAVORITES);
dotStorage.set(FAVORITES, favorites);
dotStorage.remove(FAVORITES);
```

`dotStorage.take(entry)` reads a handoff once and deletes it.

## 4. Per-user values and Login As

Per-user entries are keyed by the person actually signed in (`LoginService.auth.user`). The impersonated user is never used. `provideDotStorage()`, registered once in `apps/dotcms-ui`, keeps this up to date as people sign in and out.

- **Before the user is known**, per-user entries read their default. A `set` changes the value on screen but isn't saved.
- **During Login As**, per-user entries read the admin's own saved values. A `set` or `remove` changes the value on screen only. Nothing is saved or deleted, so the admin's choices are exactly as they were when Login As ends. Shared entries are saved as usual.
- **When the user or the Login As state changes**, values kept only in memory are dropped, and every reader re-reads.
- **After that change, until the page reloads**, per-user `set` and `remove` change the value on screen only, as during Login As. Sign In As and Sign Out As change the context before they reload the page, and a screen still open from before would otherwise save what it shows as the new person's: Sign Out As from inside a portlet would save the impersonated session's choices as the admin's. A page load starts from no user, so a real Log In saves as usual. `provideDotStorage()` also hands the address the page showed at the switch to the next page load (`DOT_STORAGE.auth.switchAddress`), so a screen that saves what it opens on can take it and skip saving the address that belongs to the session that ended (Content Drive does).

**Web components embedded in JSP pages** (the block editor, the binary field) don't run `provideDotStorage()`. Their per-user entries read defaults until their bootstrap calls `setDotStorageContext({ userId, loginAs })` itself.

## 5. The startup sweep

When the app starts, `provideDotStorage()` runs `sweepDotStorage()` once. In both storages, it deletes every `dotcms:` key the registry doesn't declare:

- a removed or renamed entry;
- a key under the wrong scope;
- a key in the wrong storage.

Other users' values stay, because their entries are still declared. Keys without the `dotcms:` prefix are never touched. That includes contract keys and the names used before dot-storage, such as `dot-uve-palette-layout-mode`.

So removing or renaming an entry needs no clean-up code. It also means an entry declared outside `DOT_STORAGE` loses its values on every load (section 1).

## 6. The lint rule

`core-web/eslint.config.mjs` warns on direct `localStorage` and `sessionStorage` access in TypeScript (`no-restricted-globals`, and `no-restricted-properties` for `window.*` and `globalThis.*`). It ignores:

- dot-storage itself;
- `libs/dotcms-js`;
- `libs/sdk`;
- spec files;
- `test-setup.ts`;
- the e2e apps.

It is a warning, not an error, so existing code keeps building while it moves over. A warning in your change means: declare the value in `DOT_STORAGE` and use one of the three ways above.

## Moving a feature over: checklist

1. Add the entry to `DOT_STORAGE`, with the right kind and a check.
2. Replace the direct storage calls with `withStoredState`, `injectStored` or `dotStorage`.
3. Delete the old key constants. Values under the old names are left alone: users start from the default (they are not read, migrated or deleted).
4. Test with jsdom's real storage. Seed `dotcms:u=<id>:<path>` directly to test reads; read it back to test writes.
