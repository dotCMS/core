import vm from 'node:vm';

import { BUN_WORKER_CODE, NODE_WORKER_CODE, WEB_WORKER_CODE } from './worker-harness';

/** Every global the browser harness takes away from the code, and the navigator members. */
const GLOBALS = [
    'Worker',
    'SharedWorker',
    'caches',
    'indexedDB',
    'BroadcastChannel',
    'WebSocket',
    'WebTransport',
    'EventSource',
    'XMLHttpRequest',
    'fetch',
    'importScripts'
];

/**
 * Runs the browser harness in a context shaped like a worker's global scope, with a working
 * stand-in for each API it must take away, and returns that context.
 */
function bootBrowserHarness(): vm.Context {
    const navigatorPrototype = {
        get serviceWorker() {
            return { register: () => 'registered' };
        },
        sendBeacon: () => true
    };
    const scope: Record<string, unknown> = {
        navigator: Object.create(navigatorPrototype),
        postMessage: () => undefined,
        setTimeout: () => 1,
        setInterval: () => 2
    };
    for (const name of GLOBALS) {
        scope[name] = function stillHere() {
            return 'reachable';
        };
    }
    const context = vm.createContext(scope);
    vm.runInContext(`globalThis.self = globalThis;\n${WEB_WORKER_CODE}`, context);

    return context;
}

describe('the browser worker harness', () => {
    it.each(GLOBALS)('takes %s away from the code', (name) => {
        const context = bootBrowserHarness();

        expect(() => vm.runInContext(`${name}('x')`, context)).toThrow(/disabled in the sandbox/);
        expect(() => vm.runInContext(`new ${name}('x')`, context)).toThrow(
            /disabled in the sandbox/
        );
        expect(() => vm.runInContext(`globalThis.${name} = () => 1; ${name}()`, context)).toThrow(
            /disabled in the sandbox/
        );
    });

    it('takes navigator.sendBeacon and navigator.serviceWorker away, prototype included', () => {
        const context = bootBrowserHarness();

        expect(() => vm.runInContext("navigator.sendBeacon('/x')", context)).toThrow(
            /disabled in the sandbox/
        );
        expect(() => vm.runInContext('navigator.serviceWorker.register', context)).toThrow(
            /disabled in the sandbox/
        );
        expect(() =>
            vm.runInContext(
                "Object.getOwnPropertyDescriptor(Object.getPrototypeOf(navigator), 'serviceWorker').get.call(navigator)",
                context
            )
        ).toThrow(/disabled in the sandbox/);
    });

    it.each([
        ['indirect eval', "(0, eval)('1 + 1')"],
        ['the Function global', "Function('return 1')"],
        ['a function constructor', "(function () {}).constructor('return 1')"],
        ['an async function constructor', "(async function () {}).constructor('return 1')"],
        ['a generator constructor', "(function* () {}).constructor('yield 1')"],
        ['an async generator constructor', "(async function* () {}).constructor('yield 1')"]
    ])('turns no string into code: %s', (_label, source) => {
        const context = bootBrowserHarness();

        expect(() => vm.runInContext(source, context)).toThrow(/disabled in the sandbox/);
    });

    it('runs a timer callback but refuses a timer string', () => {
        const context = bootBrowserHarness();

        expect(() => vm.runInContext("setTimeout('1 + 1', 0)", context)).toThrow(
            /disabled in the sandbox/
        );
        expect(() => vm.runInContext("setInterval('1 + 1', 0)", context)).toThrow(
            /disabled in the sandbox/
        );
        expect(vm.runInContext('typeof setTimeout(() => 1, 0)', context)).not.toBe('undefined');
    });

    it('runs model code compiled into the worker script, not through eval', async () => {
        const posted: Array<{ type: string; success?: boolean; value?: unknown }> = [];
        const context = bootBrowserHarness();
        context['postMessage'] = (message: { type: string }) => posted.push(message);
        vm.runInContext(
            'globalThis.__dotcmsCompiled = async function () { return 6 * 7; };',
            context
        );

        const onmessage = context['onmessage'] as (event: { data: unknown }) => Promise<void>;
        // The code is still sent, for the import() check; what runs is the compiled function.
        await onmessage({ data: { type: 'execute', data: { code: 'return 0;' } } });

        expect(posted).toContainEqual(
            expect.objectContaining({ type: 'result', success: true, value: 42 })
        );
    });

    it('says in the source that the frame, not this list, is the boundary', () => {
        expect(WEB_WORKER_CODE).toMatch(/second layer/i);
    });

    it('leaves the Node and Bun harnesses as they were', () => {
        for (const code of [NODE_WORKER_CODE, BUN_WORKER_CODE]) {
            expect(code).not.toContain('SharedWorker');
            expect(code).not.toContain('indexedDB');
        }
    });
});
