// Public API of dot-storage, the typed browser storage for core-web. Internal helpers (the
// registry index, key building) are deliberately not exported.
export type { DotStorageContext } from './dot-storage.core';
export { dotStorage, setDotStorageContext } from './dot-storage.core';
export type {
    Check,
    DotStorageEntry,
    DotStorageKind,
    DotStorageTree,
    EntryOptions,
    StorageArea,
    StorageScope,
    StoredValue,
    Widen
} from './dot-storage.entries';
export {
    asArrayOf,
    asBoolean,
    asNumber,
    asRecordOf,
    asString,
    cache,
    contract,
    handoff,
    history,
    oneOf,
    preference
} from './dot-storage.entries';
export { DOT_STORAGE, defineDotStorage } from './dot-storage.registry';
export { sweepDotStorage } from './dot-storage.sweep';
export { injectStored } from './inject-stored';
export { provideDotStorage } from './provide-dot-storage';
export { withStoredState } from './with-stored-state.feature';
