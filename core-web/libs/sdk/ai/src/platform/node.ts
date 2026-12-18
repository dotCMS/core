import { fetchRemoteFile } from '../adapter/remote-file';
import { createWorkerSandbox } from '../sandbox/factory';

import type { RuntimePlatform } from '../runtime-core';

/**
 * Node and Bun: the worker sandbox `createWorkerSandbox` picks, the guarded remote-file
 * fetcher, and the bundled spec. Every existing entry point (`runtime`, `adapter`, `tools`)
 * runs on this; only `@dotcms/ai/browser` does not.
 */
export const NODE_PLATFORM: RuntimePlatform = {
    createSandbox: createWorkerSandbox,
    fetchRemoteFile,
    // Dynamic so the generated spec is only loaded by a caller that asks for it.
    defaultSpec: async () => (await import('../spec/spec')).getSpec()
};
