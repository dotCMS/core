import { ExecutorCore, type ExecutorOptions } from './executor-core';
import { createWorkerSandbox } from './factory';

export type { ExecutorOptions } from './executor-core';

/**
 * Runs code in a fresh sandbox per execution, with the registered adapters as its only doors
 * out. Without a `sandboxFactory` it uses {@link createWorkerSandbox}: `worker_threads` on
 * Node, a Web Worker on Bun.
 */
export class Executor extends ExecutorCore {
    constructor(options: ExecutorOptions = {}) {
        super(options, createWorkerSandbox);
    }
}

export function createExecutor(options?: ExecutorOptions): Executor {
    return new Executor(options);
}
