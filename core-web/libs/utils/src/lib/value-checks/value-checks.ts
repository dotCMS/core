/**
 * Validates an unknown value, such as one read from storage or parsed from JSON. Returns the
 * value, typed, when it is acceptable, and `undefined` when it is not.
 */
export type Check<T> = (raw: unknown) => T | undefined;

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
