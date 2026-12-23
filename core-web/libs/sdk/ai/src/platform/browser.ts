import { WebWorkerSandbox } from '../sandbox/web-worker';

import type { RuntimePlatform } from '../runtime-core';

/**
 * A web page: code runs in a Web Worker inside a sandboxed, opaque-origin frame that denies all
 * network (see `sandbox/frame-channel.ts`), so it has no cookie. There is no remote-file
 * fetcher (a `url` file field is refused; send `data`) and no bundled spec (the host supplies
 * one, see `loadLiveSpec`).
 */
export const BROWSER_PLATFORM: RuntimePlatform = {
    createSandbox: (config) => new WebWorkerSandbox(config)
};
