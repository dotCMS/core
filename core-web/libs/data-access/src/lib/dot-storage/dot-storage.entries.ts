/**
 * Which browser storage an entry lives in: `local` survives restarts and is shared by every
 * tab; `session` lives only as long as the tab.
 */
export type StorageArea = 'local' | 'session';

/**
 * Who a stored value belongs to: `user` keeps one value per signed-in user, `app` keeps a
 * single value shared by everyone who uses the browser.
 */
export type StorageScope = 'user' | 'app';

/**
 * The five kinds of entry. The kind sets an entry's default area and scope, and decides
 * whether its value may be removed when storage is full.
 */
export type DotStorageKind = 'preference' | 'history' | 'cache' | 'handoff' | 'contract';

/**
 * Validates a value read from storage. Returns the value, typed, when it is acceptable, and
 * `undefined` when it is not; the entry's default is then used instead.
 */
export type Check<T> = (raw: unknown) => T | undefined;

/**
 * Settings an entry can override when it is declared. Anything left out comes from the
 * entry's kind, and the version starts at `1`.
 */
export interface EntryOptions {
    /** Where the value lives. */
    area?: StorageArea;
    /** Whether the value is per user or shared. */
    scope?: StorageScope;
    /** Raise it when the stored shape changes: values saved under another version read as the default. */
    version?: number;
}

/**
 * One declared stored value. Build entries with the kind builders (`preference`, `history`,
 * `cache`, `handoff`, `contract`) and place them in the registry, which fills in `path`.
 */
export interface DotStorageEntry<T> {
    /** The kind the entry was declared with. */
    readonly kind: DotStorageKind;
    /** The entry's dotted path in the registry, such as `uve.palette.layout`. */
    readonly path: string;
    /** Returned whenever no valid stored value exists. */
    readonly defaultValue: T;
    /** Validates what is read back from storage. */
    readonly check: Check<T>;
    /** Stored values saved under another version read as the default. */
    readonly version: number;
    /** Where the value lives. */
    readonly area: StorageArea;
    /** Whether the value is per user or shared. */
    readonly scope: StorageScope;
    /** History entries only: how many of the newest items to keep. */
    readonly max?: number;
    /** Contract entries only: the exact storage name older code reads. */
    readonly rawKey?: string;
}

/**
 * The shape of the registry: nested groups whose leaves are entries.
 */
export interface DotStorageTree {
    readonly [key: string]: DotStorageEntry<unknown> | DotStorageTree;
}

/**
 * The type of the value an entry holds, e.g. `StoredValue<typeof DOT_STORAGE.uve.palette.layout>`
 * is `DotPaletteViewMode`.
 */
export type StoredValue<E> = E extends DotStorageEntry<infer T> ? T : never;
