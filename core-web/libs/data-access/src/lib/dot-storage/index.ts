// Public API of dot-storage, the typed browser storage for core-web. Internal helpers (the
// registry index, key building) are deliberately not exported.
export type { DotStorageContext } from './dot-storage.core';
export { dotStorage, isDotStorageLoginAs, setDotStorageContext } from './dot-storage.core';
// The generic value checks live in @dotcms/utils; they are re-exported so callers can declare
// entries from this one import.
export type { Check } from '@dotcms/utils';
export { asArrayOf, asBoolean, asNumber, asRecordOf, asString, oneOf } from '@dotcms/utils';
export type {
    DotStorageEntry,
    DotStorageKind,
    DotStorageTree,
    EntryOptions,
    StorageArea,
    StorageScope,
    StoredValue,
    Widen
} from './dot-storage.entries';
export { cache, contract, handoff, history, preference } from './dot-storage.entries';
export {
    DOT_DRIVE_UNREADABLE_SAVED_STATES,
    DOT_STORAGE,
    defineDotStorage
} from './dot-storage.registry';
export { sweepDotStorage } from './dot-storage.sweep';
export { injectStored } from './inject-stored';
export { provideDotStorage } from './provide-dot-storage';
export { withStoredState } from './with-stored-state.feature';
