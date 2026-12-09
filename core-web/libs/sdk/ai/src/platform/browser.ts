import { WebWorkerSandbox } from '../sandbox/web-worker';

import type { RuntimePlatform } from '../runtime-core';

/**
 * A web page: code runs in a Web Worker started from a blob URL. There is no remote-file
 * fetcher (a `url` file field is refused; send `data`) and no bundled spec (the host supplies
 * one, see `loadLiveSpec`).
 */
export const BROWSER_PLATFORM: RuntimePlatform = {
    createSandbox: (config) => new WebWorkerSandbox(config)
};
