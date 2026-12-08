# Contract: `@dotcms/data-access` dot-storage public API

This is the TypeScript surface other developers code against. Signatures are normative. Bodies are not part of the contract.

## Declaring entries

```ts
type StorageArea = 'local' | 'session';
type StorageScope = 'user' | 'app';
type Check<T> = (raw: unknown) => T | undefined;

interface EntryOptions { area?: StorageArea; scope?: StorageScope; version?: number }

// Plain defaults may omit the check; anything else must pass one (compile error otherwise).
// A handoff has no default to infer a check from, so every handoff takes one.
function preference<T extends boolean | number | string>(defaultValue: T, options?: EntryOptions): DotStorageEntry<Widen<T>>;
function preference<T>(defaultValue: T, check: Check<T>, options?: EntryOptions): DotStorageEntry<T>;

function history<T extends unknown[]>(defaultValue: T, check: Check<T>, options?: EntryOptions & { max?: number }): DotStorageEntry<T>;

function cache<T extends boolean | number | string>(defaultValue: T, options?: EntryOptions): DotStorageEntry<Widen<T>>;
function cache<T>(defaultValue: T, check: Check<T>, options?: EntryOptions): DotStorageEntry<T>;

function handoff<T>(check: Check<T>, options?: EntryOptions): DotStorageEntry<T | null>;

// A rawKey starting with `dotcms:` is reported once with console.error, in development, by contract() itself.
function contract(rawKey: string, options: { area: StorageArea }): DotStorageEntry<string | null>;
function contract<T>(rawKey: string, check: Check<T>, options: { area: StorageArea }): DotStorageEntry<T | null>;

// Reports a contract rawKey that is already declared, in this call or an earlier one, once with console.error, in development.
function defineDotStorage<Tree extends DotStorageTree>(tree: Tree): Readonly<Tree>;
```

`Widen<T>` turns a literal default (`false`, `'grid'`) into its base type unless an explicit type argument is given: `preference<DotPaletteViewMode>('grid', oneOf('grid', 'list'))`.

## Checks

The checks and the `Check<T>` type are defined in `@dotcms/utils` (`core-web/libs/utils/src/lib/value-checks/value-checks.ts`), because nothing in them is specific to storage. The dot-storage barrel in `@dotcms/data-access` re-exports them, so either import works. Their tests stay in `libs/data-access` (`dot-storage.entries.spec.ts`), because `libs/utils` is tagged `skip:test` and specs there don't run in CI.

```ts
function isPlainObject(raw: unknown): raw is Record<string, unknown>; // not re-exported by dot-storage
const asBoolean: Check<boolean>;
const asNumber: Check<number>;           // finite numbers only
const asString: Check<string>;
function oneOf<const V extends readonly (string | number | boolean)[]>(...values: V): Check<V[number]>;
function asArrayOf<T>(item: Check<T>): Check<T[]>;            // one bad item rejects the array
function asRecordOf<T>(value: Check<T>): Check<Record<string, T>>;
```

## Reading and writing outside Angular

```ts
const dotStorage: {
    get<T>(entry: DotStorageEntry<T>): T;               // never throws; default on any problem
    set<T>(entry: DotStorageEntry<T>, value: T): void;  // never throws; overlay when it can't be saved
    remove(entry: DotStorageEntry<unknown>): void;      // never throws
    take<T>(entry: DotStorageEntry<T | null>): T | null; // handoff only: read once, then delete
};

function setDotStorageContext(context: { userId: string | null; loginAs: boolean }): void;
function sweepDotStorage(): void;  // deletes undeclared `dotcms:` keys in both areas
```

`setDotStorageContext` and `sweepDotStorage` are for app bootstraps. In `dotcms-ui`, `provideDotStorage()` calls them. Embedded web components that host a moved feature must call `setDotStorageContext` themselves (research R13).

## Angular

```ts
function injectStored<T>(entry: DotStorageEntry<T>): WritableSignal<T>;
// Needs an injection context. Recomputes on: own writes, writes in other tabs, user or Login As changes.
// set/update write through dotStorage.set.

function withStoredState<M extends Record<string, DotStorageEntry<unknown>>>(entries: M): SignalStoreFeature;
// Requires the store state to have each key of M with the entry's value type (compile-time).
// On init: state ← storage. After that, two-way sync, compared by value. Top-level fields only.

function provideDotStorage(): EnvironmentProviders;
// App initializer: context from LoginService.auth (now) + LoginService.auth$ (later), then sweepDotStorage().
```

## Guarantees (behavioral contract)

1. No exported function throws because of storage contents or storage availability.
2. `get` returns a value that passed the entry's check, or the entry's default.
3. Per-user entries never use the impersonated user's ID, and they never write while Login As is active.
4. Preference and contract keys are never removed to make room.
5. Keys that don't start with `dotcms:` are touched only by contract entries that declare them, and never by the sweep.
