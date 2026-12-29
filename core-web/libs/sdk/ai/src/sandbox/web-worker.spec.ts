import { vi } from 'vitest';

import { TimeoutHold } from './deadline';
import { WebWorkerSandbox } from './web-worker';

import type { OpenWorkerChannel, WorkerChannelHandlers } from './worker-channel';

/**
 * A channel opener standing in for the frame and its worker: it answers `init` with `ready`, and
 * leaves `execute` to the test, which plays the harness through `handlers`.
 */
function fakeChannel() {
    const close = vi.fn();
    const posted: Array<{ type: string; data?: unknown }> = [];
    let handlers: WorkerChannelHandlers | undefined;
    const open: OpenWorkerChannel = (_code, on) => {
        handlers = on;
        return {
            post: (message) => {
                const msg = message as { type: string; data?: unknown };
                posted.push(msg);
                if (msg.type === 'init') {
                    queueMicrotask(() => on.onMessage({ type: 'ready' }));
                }
            },
            close
        };
    };

    return {
        open,
        close,
        posted,
        /** The harness side of the channel, once the sandbox has opened it. */
        harness: () => handlers as WorkerChannelHandlers
    };
}

/** Lets queued microtasks and the posted `execute` run. */
const settle = () => new Promise((resolve) => setTimeout(resolve, 0));

describe('WebWorkerSandbox', () => {
    afterEach(() => {
        vi.useRealTimers();
    });

    it('closes the channel (the frame) when the code finishes', async () => {
        const channel = fakeChannel();
        const sandbox = new WebWorkerSandbox({ timeout: 1000 }, '/* harness */', channel.open);

        const running = sandbox.execute('return 1', { adapters: {} });
        await settle();
        channel.harness().onMessage({ type: 'result', success: true, value: 1, logs: [] });

        await expect(running).resolves.toMatchObject({ success: true, value: 1 });
        expect(channel.close).toHaveBeenCalledTimes(1);
    });

    it('closes the channel when the code runs out of time', async () => {
        vi.useFakeTimers();
        const channel = fakeChannel();
        const sandbox = new WebWorkerSandbox({ timeout: 50 }, '/* harness */', channel.open);

        const running = sandbox.execute('while (true) {}', { adapters: {} });
        await vi.advanceTimersByTimeAsync(60);

        await expect(running).resolves.toMatchObject({ error: { code: 'TIMEOUT' } });
        expect(channel.close).toHaveBeenCalledTimes(1);
    });

    it('closes the channel when the caller aborts (Stop)', async () => {
        const channel = fakeChannel();
        const controller = new AbortController();
        const sandbox = new WebWorkerSandbox(
            { timeout: 1000, signal: controller.signal },
            '/* harness */',
            channel.open
        );

        const running = sandbox.execute('while (true) {}', { adapters: {} });
        await settle();
        controller.abort();

        await expect(running).resolves.toMatchObject({ error: { code: 'ABORT' } });
        expect(channel.close).toHaveBeenCalledTimes(1);
    });

    it('does not count time the host holds (an approval) against the timeout', async () => {
        vi.useFakeTimers();
        const channel = fakeChannel();
        const hold = new TimeoutHold();
        const sandbox = new WebWorkerSandbox(
            { timeout: 50, timeoutHold: hold },
            '/* harness */',
            channel.open
        );

        const release = hold.hold();
        const running = sandbox.execute('return 1', { adapters: {} });
        await vi.advanceTimersByTimeAsync(500);
        expect(channel.close).not.toHaveBeenCalled();

        release();
        await vi.advanceTimersByTimeAsync(60);

        await expect(running).resolves.toMatchObject({ error: { code: 'TIMEOUT' } });
    });

    it('answers an adapter call through the channel', async () => {
        const channel = fakeChannel();
        const request = vi.fn().mockResolvedValue({ entity: 'ok' });
        const sandbox = new WebWorkerSandbox({ timeout: 1000 }, '/* harness */', channel.open);

        const running = sandbox.execute('return 1', { adapters: { api: { request } } });
        await settle();
        channel.harness().onMessage({
            type: 'adapter_call',
            adapter: 'api',
            method: 'request',
            args: [{ path: '/api/v2/tags' }],
            id: 1
        });
        await settle();
        channel.harness().onMessage({ type: 'result', success: true, value: 1, logs: [] });
        await running;

        expect(request).toHaveBeenCalledWith({ path: '/api/v2/tags' });
        expect(channel.posted).toContainEqual({
            type: 'adapter_result',
            data: { id: 1, result: { entity: 'ok' } }
        });
    });

    describe('an adapter call that fails', () => {
        /** Runs one adapter call through the channel and returns what was posted back for it. */
        const callAdapter = async (
            adapters: Record<string, Record<string, (...args: unknown[]) => unknown>>,
            adapter: string,
            method: string
        ) => {
            const channel = fakeChannel();
            const sandbox = new WebWorkerSandbox({ timeout: 1000 }, '/* harness */', channel.open);

            const running = sandbox.execute('return 1', { adapters });
            await settle();
            channel.harness().onMessage({ type: 'adapter_call', adapter, method, args: [], id: 7 });
            await settle();
            channel.harness().onMessage({ type: 'result', success: true, value: 1, logs: [] });
            await running;

            return channel.posted.find((message) => message.type === 'adapter_result')?.data as {
                id: number;
                error?: Record<string, unknown>;
            };
        };

        it('posts the rejection with its message and code, and no host stack', async () => {
            const failure = Object.assign(new Error('GET /api/v2/tags was denied'), {
                code: 'POLICY'
            });
            const request = vi.fn().mockRejectedValue(failure);

            const posted = await callAdapter({ api: { request } }, 'api', 'request');

            expect(posted).toEqual({
                id: 7,
                error: { name: 'Error', code: 'POLICY', message: 'GET /api/v2/tags was denied' }
            });
            expect(failure.stack).toBeTruthy();
        });

        it('posts a RUNTIME error, with no host stack, for a rejection without a code', async () => {
            const request = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'));

            const posted = await callAdapter({ api: { request } }, 'api', 'request');

            expect(posted).toEqual({
                id: 7,
                error: { name: 'TypeError', code: 'RUNTIME', message: 'Failed to fetch' }
            });
        });

        it('posts an error for an adapter or a method the host does not have', async () => {
            const request = vi.fn();

            const unknownMethod = await callAdapter({ api: { request } }, 'api', 'delete');
            const unknownAdapter = await callAdapter({ api: { request } }, 'fs', 'read');

            expect(unknownMethod).toEqual({
                id: 7,
                error: {
                    name: 'Error',
                    code: 'RUNTIME',
                    message: 'Adapter method not found: api.delete'
                }
            });
            expect(unknownAdapter.error).toEqual(
                expect.objectContaining({ message: 'Adapter method not found: fs.read' })
            );
            expect(unknownAdapter.error).not.toHaveProperty('stack');
            expect(request).not.toHaveBeenCalled();
        });
    });

    it('compiles the code into the worker script, so the frame needs no eval', async () => {
        const opened: string[] = [];
        const channel = fakeChannel();
        const open: OpenWorkerChannel = (workerCode, on) => {
            opened.push(workerCode);
            return channel.open(workerCode, on);
        };
        const sandbox = new WebWorkerSandbox({ timeout: 1000 }, '/* harness */', open);

        const running = sandbox.execute("return 'from the model'", { adapters: {} });
        await settle();
        channel.harness().onMessage({ type: 'result', success: true, value: 1, logs: [] });
        await running;

        expect(opened).toHaveLength(1);
        expect(opened[0].startsWith('/* harness */')).toBe(true);
        expect(opened[0]).toContain(
            "globalThis.__dotcmsCompiled = async function () {\nreturn 'from the model'\n};"
        );
    });

    // Every gap a classic script accepts between `import` and `(`: whitespace, line terminators
    // (LF, CR, U+2028, U+2029), block and line comments, and Annex B's HTML-like comments.
    it.each([
        ['nothing', 'import('],
        ['a space', 'import ('],
        ['a no-break space', 'import ('],
        ['a byte order mark', 'import﻿('],
        ['a vertical tab', 'import\v('],
        ['a block comment', 'import/* x */('],
        ['a block comment over lines', 'import/* x\n y */('],
        ['a line comment ended by LF', 'import// x\n('],
        ['a line comment ended by CR', 'import// x\r('],
        ['a line comment ended by U+2028', 'import// x ('],
        ['a line comment ended by U+2029', 'import// x ('],
        ['an HTML open comment', 'import<!-- x\n('],
        ['an HTML open comment ended by CR', 'import<!-- x\r('],
        ['an HTML open comment ended by U+2028', 'import<!-- x ('],
        ['an HTML close comment at a line start', 'import\n--> x\n('],
        ['an HTML close comment after indentation', 'import\n   --> x ('],
        ['an HTML close comment after a block comment', 'import\n/* a */ --> x\r\n('],
        ['every form in a row', 'import /* a */ <!-- b\n --> c\r\n// d   ('],
        ['a second import after a harmless one', 'const important = 1;\nimport<!--\n(']
    ])('refuses import() with %s before the (, starting nothing', async (_label, call) => {
        const channel = fakeChannel();
        const open = vi.fn(channel.open);
        const sandbox = new WebWorkerSandbox({ timeout: 1000 }, '/* harness */', open);

        const result = await sandbox.execute(`return await ${call}'https://x.example/m.js')`, {
            adapters: {}
        });

        expect(result).toMatchObject({
            success: false,
            error: { name: 'Error', message: /import\(\) is disabled/ }
        });
        expect(open).not.toHaveBeenCalled();
    });

    it.each([
        ['a longer name', 'const importer = () => 1; return importer();'],
        ['a name ending in import', 'const reimport = () => 1; return reimport();'],
        ['the word in a property', 'const important = { x: 1 }; return important.x;']
    ])('runs code that only contains the letters of import: %s', async (_label, code) => {
        const channel = fakeChannel();
        const open = vi.fn(channel.open);
        const sandbox = new WebWorkerSandbox({ timeout: 1000 }, '/* harness */', open);

        const running = sandbox.execute(code, { adapters: {} });
        await settle();
        channel.harness().onMessage({ type: 'result', success: true, value: 1, logs: [] });

        await expect(running).resolves.toMatchObject({ success: true });
        expect(open).toHaveBeenCalledTimes(1);
    });

    describe('parsing the code on the host first', () => {
        const AsyncFunctionPrototype = Object.getPrototypeOf(async function () {
            /* only its prototype is used */
        });
        const realConstructor = AsyncFunctionPrototype.constructor;

        afterEach(() => {
            Object.defineProperty(AsyncFunctionPrototype, 'constructor', {
                value: realConstructor,
                writable: false,
                configurable: true
            });
        });

        it('returns the SyntaxError the harness gave, and starts nothing', async () => {
            const channel = fakeChannel();
            const open = vi.fn(channel.open);
            const sandbox = new WebWorkerSandbox({ timeout: 1000 }, '/* harness */', open);

            const result = await sandbox.execute('return (', { adapters: {} });

            expect(result).toMatchObject({
                success: false,
                error: { name: 'SyntaxError', message: expect.any(String) }
            });
            expect(result.error).not.toHaveProperty('stack');
            expect(open).not.toHaveBeenCalled();
        });

        it('refuses code that closes the wrapper to run outside it', async () => {
            const channel = fakeChannel();
            const open = vi.fn(channel.open);
            const sandbox = new WebWorkerSandbox({ timeout: 1000 }, '/* harness */', open);

            const result = await sandbox.execute(
                '};\nglobalThis.escaped = true;\n(async function () {',
                { adapters: {} }
            );

            expect(result).toMatchObject({ success: false, error: { name: 'SyntaxError' } });
            expect(open).not.toHaveBeenCalled();
        });

        it('parses the code without running it', async () => {
            const channel = fakeChannel();
            const sandbox = new WebWorkerSandbox({ timeout: 1000 }, '/* harness */', channel.open);
            const host = globalThis as { ranOnTheHost?: boolean };

            const running = sandbox.execute('globalThis.ranOnTheHost = true; return 1;', {
                adapters: {}
            });
            await settle();
            channel.harness().onMessage({ type: 'result', success: true, value: 1, logs: [] });
            await running;

            expect(host.ranOnTheHost).toBeUndefined();
        });

        it('skips the check, and carries on as before, when the page forbids eval', async () => {
            const parse = vi.fn(() => {
                throw new EvalError('Refused to evaluate a string as JavaScript (CSP)');
            });
            Object.defineProperty(AsyncFunctionPrototype, 'constructor', {
                value: parse,
                writable: false,
                configurable: true
            });
            const opened: string[] = [];
            const channel = fakeChannel();
            const open: OpenWorkerChannel = (workerCode, on) => {
                opened.push(workerCode);
                return channel.open(workerCode, on);
            };
            const sandbox = new WebWorkerSandbox({ timeout: 1000 }, '/* harness */', open);

            const running = sandbox.execute('return (', { adapters: {} });
            await settle();
            channel.harness().onError('SyntaxError: Unexpected end of input');

            await expect(running).resolves.toMatchObject({ error: { name: 'WorkerError' } });
            expect(parse).toHaveBeenCalledWith('return (');
            expect(opened).toHaveLength(1);
            expect(opened[0]).toContain('async function () {\nreturn (\n};');
        });
    });

    it('fails, rather than running anything elsewhere, when the frame cannot start a worker', async () => {
        const channel = fakeChannel();
        const sandbox = new WebWorkerSandbox({ timeout: 1000 }, '/* harness */', channel.open);

        const running = sandbox.execute('return 1', { adapters: {} });
        channel.harness().onError('The sandbox could not start a worker in its frame');

        await expect(running).resolves.toMatchObject({
            success: false,
            error: { name: 'WorkerError', message: expect.stringContaining('could not start') }
        });
        expect(channel.close).toHaveBeenCalledTimes(1);
    });
});
