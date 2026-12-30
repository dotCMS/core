import { WebWorkerSandbox } from './web-worker';
import { openDirectWorker } from './worker-channel';
import { BUN_WORKER_CODE } from './worker-harness';

import type { SandboxConfig } from './types';

/**
 * The sandbox on Bun: its native Web Worker, with Bun's bootstrap (`require` removed). A plain
 * worker, not the browser's sandboxed frame: Bun has no DOM and no page cookie.
 */
export class BunWorkerSandbox extends WebWorkerSandbox {
    constructor(config?: SandboxConfig) {
        super(config, BUN_WORKER_CODE, openDirectWorker, false);
    }
}
