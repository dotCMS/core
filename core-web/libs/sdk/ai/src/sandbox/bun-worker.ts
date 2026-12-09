import { WebWorkerSandbox } from './web-worker';
import { BUN_WORKER_CODE } from './worker-harness';

import type { SandboxConfig } from './types';

/** The sandbox on Bun: its native Web Worker, with Bun's bootstrap (`require` removed). */
export class BunWorkerSandbox extends WebWorkerSandbox {
    constructor(config?: SandboxConfig) {
        super(config, BUN_WORKER_CODE);
    }
}
