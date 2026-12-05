import { isDevMode } from '@angular/core';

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

/**
 * Turns a literal type into its base type: `false` → `boolean`, `'grid'` → `string`, `0` →
 * `number`. Builders use it so `preference(false)` holds any boolean, not only `false`. To
 * keep a literal union, pass the type and a check: `preference<'grid' | 'list'>('grid', oneOf('grid', 'list'))`.
 */
export type Widen<T> = T extends boolean
    ? boolean
    : T extends number
      ? number
      : T extends string
        ? string
        : T;

/**
 * Whether a value is a plain object (not `null`, not an array), as `JSON.parse` produces.
 */
export function isPlainObject(raw: unknown): raw is Record<string, unknown> {
    if (typeof raw !== 'object' || raw === null || Array.isArray(raw)) {
        return false;
    }

    const prototype = Object.getPrototypeOf(raw);

    return prototype === Object.prototype || prototype === null;
}

/** Accepts `true` and `false` only. */
export const asBoolean: Check<boolean> = (raw) => (typeof raw === 'boolean' ? raw : undefined);

/** Accepts finite numbers only: `NaN` and `Infinity` are rejected. */
export const asNumber: Check<number> = (raw) =>
    typeof raw === 'number' && Number.isFinite(raw) ? raw : undefined;

/** Accepts any text, including empty text. */
export const asString: Check<string> = (raw) => (typeof raw === 'string' ? raw : undefined);

/**
 * Accepts only the listed values. The check's type is the union of them, so
 * `oneOf('grid', 'list')` is a `Check<'grid' | 'list'>`.
 */
export function oneOf<const V extends readonly (string | number | boolean)[]>(
    ...values: V
): Check<V[number]> {
    return (raw) => (values.includes(raw as V[number]) ? (raw as V[number]) : undefined);
}

/**
 * Accepts an array whose items all pass `item`. One failing item rejects the whole array.
 */
export function asArrayOf<T>(item: Check<T>): Check<T[]> {
    return (raw) => {
        if (!Array.isArray(raw)) {
            return undefined;
        }

        const items: T[] = [];

        for (const value of raw) {
            const checked = item(value);

            if (checked === undefined) {
                return undefined;
            }

            items.push(checked);
        }

        return items;
    };
}

/**
 * Accepts a plain object whose values all pass `value`. Arrays, `null` and objects with one
 * failing value are rejected.
 */
export function asRecordOf<T>(value: Check<T>): Check<Record<string, T>> {
    return (raw) => {
        if (!isPlainObject(raw)) {
            return undefined;
        }

        const record: Record<string, T> = {};

        for (const [key, entryValue] of Object.entries(raw)) {
            const checked = value(entryValue);

            if (checked === undefined) {
                return undefined;
            }

            record[key] = checked;
        }

        return record;
    };
}

/** The area and scope each kind uses unless the entry overrides them. */
const KIND_DEFAULTS: Record<DotStorageKind, { area: StorageArea; scope: StorageScope }> = {
    preference: { area: 'local', scope: 'user' },
    history: { area: 'local', scope: 'user' },
    cache: { area: 'local', scope: 'app' },
    handoff: { area: 'session', scope: 'app' },
    contract: { area: 'local', scope: 'app' }
};

/**
 * The built-in check for a plain default: `asBoolean`, `asNumber` or `asString`, chosen by the
 * default's type.
 */
function plainCheck<T>(defaultValue: T): Check<T> {
    switch (typeof defaultValue) {
        case 'boolean':
            return asBoolean as unknown as Check<T>;
        case 'number':
            return asNumber as unknown as Check<T>;
        default:
            return asString as unknown as Check<T>;
    }
}

/**
 * Builds an entry of a kind. Its `path` stays empty until the entry is placed in the registry
 * with `defineDotStorage`.
 */
function buildEntry<T>(
    kind: DotStorageKind,
    defaultValue: T,
    checkOrOptions: Check<T> | EntryOptions | undefined,
    maybeOptions: EntryOptions | undefined
): DotStorageEntry<T> {
    const check = typeof checkOrOptions === 'function' ? checkOrOptions : plainCheck(defaultValue);
    const options = (typeof checkOrOptions === 'function' ? maybeOptions : checkOrOptions) ?? {};
    const defaults = KIND_DEFAULTS[kind];

    return {
        kind,
        path: '',
        defaultValue,
        check,
        version: options.version ?? 1,
        area: options.area ?? defaults.area,
        scope: options.scope ?? defaults.scope
    };
}

/**
 * Declares a choice the user expects to stay, such as a layout, a view mode, a collapsed panel
 * or a dismissed banner. Preferences are per user and long-lived by default, and are never
 * removed to make room when storage is full.
 *
 * A true/false, number or text default needs no check. Any other default must come with one:
 * `preference<DotPaletteViewMode>('grid', oneOf('grid', 'list'))`.
 */
export function preference<T extends boolean | number | string>(
    defaultValue: T,
    options?: EntryOptions
): DotStorageEntry<Widen<T>>;
export function preference<T>(
    defaultValue: T,
    check: Check<T>,
    options?: EntryOptions
): DotStorageEntry<T>;
export function preference<T>(
    defaultValue: T,
    checkOrOptions?: Check<T> | EntryOptions,
    options?: EntryOptions
): DotStorageEntry<T> {
    return buildEntry('preference', defaultValue, checkOrOptions, options);
}

/**
 * Reports a mistake in how an entry is declared, in development only. The entry is still
 * built, with the wrong setting ignored. Not part of the public API.
 */
export function reportDeclarationError(message: string): void {
    if (isDevMode()) {
        console.error(`dot-storage: ${message}`);
    }
}

/**
 * Declares a list of recent items, such as recent searches or the last folders opened. History
 * is per user and long-lived by default. When storage is full, history keys are removed oldest
 * first, after every cache key.
 *
 * Append new items at the end of the array. With `max`, each `set` keeps only the last `max`
 * items, so the oldest fall off the front. `max` must be a positive whole number; any other
 * value is reported in development and ignored.
 */
export function history<T extends unknown[]>(
    defaultValue: T,
    check: Check<T>,
    options?: EntryOptions & { max?: number }
): DotStorageEntry<T> {
    const entry = buildEntry('history', defaultValue, check, options);
    const max = options?.max;

    if (max === undefined) {
        return entry;
    }

    if (!Number.isInteger(max) || max <= 0) {
        reportDeclarationError(`a history max must be a positive whole number; got ${max}.`);

        return entry;
    }

    return { ...entry, max };
}

/**
 * Declares a value that can be fetched again, such as a list loaded from the server to show
 * something sooner. Caches are shared by everyone who uses the browser and long-lived by
 * default, and are the first thing removed when storage is full.
 *
 * A true/false, number or text default needs no check. Any other default must come with one.
 */
export function cache<T extends boolean | number | string>(
    defaultValue: T,
    options?: EntryOptions
): DotStorageEntry<Widen<T>>;
export function cache<T>(
    defaultValue: T,
    check: Check<T>,
    options?: EntryOptions
): DotStorageEntry<T>;
export function cache<T>(
    defaultValue: T,
    checkOrOptions?: Check<T> | EntryOptions,
    options?: EntryOptions
): DotStorageEntry<T> {
    return buildEntry('cache', defaultValue, checkOrOptions, options);
}

/**
 * Declares a value passed from one screen to the next in the same tab, such as the folder a
 * dialog should open in. A handoff lives in session storage, is shared by everyone who uses the
 * browser, and is read once: `dotStorage.take` returns it and deletes it. Its default is `null`.
 * When storage is full, handoff keys are removed oldest first, after cache and history keys.
 *
 * A handoff has no default to choose a check from, so it always takes one.
 */
export function handoff<T>(check: Check<T>, options?: EntryOptions): DotStorageEntry<T | null> {
    return buildEntry<T | null>('handoff', null, check, options);
}

/**
 * Declares a value older code (JSPs, dotcms-js) reads under a fixed name. It is stored under
 * exactly `rawKey`, with no prefix and no version wrapper: text as it is, anything else as JSON.
 * It is never removed to make room. Its default is `null`, and it must say which area it lives
 * in, because the older code decides that.
 *
 * `rawKey` must not start with `dotcms:`, which belongs to the other kinds; such a key is
 * reported in development.
 */
export function contract(
    rawKey: string,
    options: { area: StorageArea }
): DotStorageEntry<string | null>;
export function contract<T>(
    rawKey: string,
    check: Check<T>,
    options: { area: StorageArea }
): DotStorageEntry<T | null>;
export function contract<T>(
    rawKey: string,
    checkOrOptions: Check<T> | { area: StorageArea },
    maybeOptions?: { area: StorageArea }
): DotStorageEntry<T | null> {
    const check = typeof checkOrOptions === 'function' ? checkOrOptions : (asString as Check<T>);
    const options = typeof checkOrOptions === 'function' ? maybeOptions : checkOrOptions;

    if (rawKey.startsWith('dotcms:')) {
        reportDeclarationError(
            `the contract key "${rawKey}" starts with "dotcms:", which is reserved for the other kinds.`
        );
    }

    return {
        ...buildEntry<T | null>('contract', null, check, { area: options?.area }),
        scope: 'app',
        rawKey
    };
}
