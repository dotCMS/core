import { vi } from 'vitest';

import { existsSync, readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';

import { executeRequest } from './adapter/request-engine';
import { createRuntimeCore } from './runtime-core';
import { ValidationError } from './sandbox/errors';
import { createWorkerSandbox } from './sandbox/factory';

/** Build a minimal JSON Response stub. */
function jsonResponse(body: unknown): Response {
    return {
        ok: true,
        status: 200,
        statusText: 'OK',
        headers: {
            get: (n: string) => (n.toLowerCase() === 'content-type' ? 'application/json' : null)
        },
        json: async () => body,
        text: async () => JSON.stringify(body)
    } as unknown as Response;
}

const NODE_BUILTINS = new Set([
    'fs',
    'fs/promises',
    'path',
    'os',
    'url',
    'http',
    'https',
    'net',
    'dns',
    'dns/promises',
    'zlib',
    'stream',
    'crypto',
    'worker_threads',
    'child_process'
]);

/** Resolve a relative specifier the way the bundler would: `.ts`, `/index.ts`, or as-is. */
function resolveModule(from: string, specifier: string): string {
    const base = resolve(dirname(from), specifier);
    const candidates = [base, `${base}.ts`, `${base}/index.ts`];
    const found = candidates.find(
        (candidate) => existsSync(candidate) && candidate !== dirname(base)
    );

    if (!found || (!found.endsWith('.ts') && !found.endsWith('.json'))) {
        throw new Error(`Cannot resolve ${specifier} from ${from}`);
    }

    return found;
}

/**
 * Every file `entry` reaches through value imports (static, re-exports and dynamic `import()`),
 * and every bare specifier along the way. Type-only imports are skipped: TypeScript erases
 * them, so they never reach a bundle. Comment lines are skipped too, so prose about
 * `import('node:fs')` (the worker harness has some) is not mistaken for an import.
 */
function importGraph(entry: string): { files: Set<string>; bare: Set<string> } {
    const files = new Set<string>();
    const bare = new Set<string>();
    const queue = [entry];

    while (queue.length) {
        const file = queue.pop() as string;
        if (files.has(file)) {
            continue;
        }
        files.add(file);
        if (file.endsWith('.json')) {
            continue;
        }

        const code = readFileSync(file, 'utf-8')
            .split('\n')
            .filter((line) => !/^\s*(\/\/|\*|\/\*)/.test(line))
            .join('\n');
        const statics = code.matchAll(
            /^(import|export)\s+(?!type\b)[^;]*?from\s+'([^']+)'|^import\s+'([^']+)'/gm
        );
        const dynamics = code.matchAll(/\bimport\(\s*'([^']+)'\s*\)/g);
        const specifiers = [
            ...[...statics].map((m) => m[2] ?? m[3]),
            ...[...dynamics].map((m) => m[1])
        ];

        for (const specifier of specifiers) {
            if (specifier.startsWith('.')) {
                queue.push(resolveModule(file, specifier));
            } else {
                bare.add(specifier);
            }
        }
    }

    return { files, bare };
}

describe('the browser entry point', () => {
    const entry = resolve(__dirname, 'browser.ts');

    it('reaches no Node built-in, through any static or dynamic import', () => {
        const { bare } = importGraph(entry);
        const node = [...bare].filter(
            (specifier) => specifier.startsWith('node:') || NODE_BUILTINS.has(specifier)
        );

        expect(node).toEqual([]);
    });

    it('never pulls in the bundled spec, the Node sandbox or the asset tools', () => {
        const { files } = importGraph(entry);
        const relative = [...files].map((file) => file.slice(__dirname.length + 1));

        expect(relative).not.toContain('generated/spec.json');
        expect(relative).not.toContain('spec/spec.ts');
        expect(relative).not.toContain('sandbox/node-worker.ts');
        expect(relative).not.toContain('sandbox/factory.ts');
        expect(relative).not.toContain('adapter/remote-file.ts');
        expect(relative).not.toContain('tools/index.ts');
    });
});

describe('executeRequest (the environment-neutral request core)', () => {
    const fetchMock = vi.fn();

    beforeEach(() => {
        fetchMock.mockReset();
        fetchMock.mockResolvedValue(jsonResponse({ entity: 'ok' }));
        global.fetch = fetchMock as unknown as typeof fetch;
    });

    afterEach(() => {
        vi.unstubAllGlobals();
    });

    const ctx = { baseUrl: 'https://demo.dotcms.com', authToken: 'tok' };

    it('refuses a `url` file field when the host supplied no remote-file fetcher', async () => {
        const error = await executeRequest(
            {
                method: 'POST',
                path: '/api/v1/workflow/actions/default/fire/NEW',
                formData: {
                    file: { name: 'a.png', type: 'image/png', url: 'https://x.test/a.png' }
                }
            },
            ctx
        ).catch((e: unknown) => e);

        expect(error).toBeInstanceOf(ValidationError);
        expect((error as Error).message).toMatch(/url/);
        expect(fetchMock).not.toHaveBeenCalled();
    });

    it('downloads a `url` file field through the fetcher the host supplied', async () => {
        const fetchRemoteFile = vi.fn().mockResolvedValue(new Blob(['png'], { type: 'image/png' }));

        await executeRequest(
            {
                method: 'POST',
                path: '/api/v1/workflow/actions/default/fire/NEW',
                formData: {
                    file: { name: 'a.png', type: 'image/png', url: 'https://x.test/a.png' }
                }
            },
            { ...ctx, fetchRemoteFile }
        );

        expect(fetchRemoteFile).toHaveBeenCalledWith(
            'https://x.test/a.png',
            expect.objectContaining({ type: 'image/png' })
        );
        const form = (fetchMock.mock.calls[0][1] as RequestInit).body as FormData;
        expect(await (form.get('file') as Blob).text()).toBe('png');
    });

    it('decodes and encodes base64 without Node’s Buffer', async () => {
        vi.stubGlobal('Buffer', undefined);
        const bytes = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0xff]);
        fetchMock.mockResolvedValueOnce(jsonResponse({}));
        fetchMock.mockResolvedValueOnce({
            ok: true,
            status: 200,
            statusText: 'OK',
            headers: {
                get: (n: string) => (n.toLowerCase() === 'content-type' ? 'image/png' : null)
            },
            arrayBuffer: async () => bytes.buffer
        } as unknown as Response);

        await executeRequest(
            {
                method: 'POST',
                path: '/api/v1/x',
                formData: { file: { name: 'a.txt', type: 'text/plain', data: 'aGVsbG8=' } }
            },
            ctx
        );
        const binary = await executeRequest({ path: '/api/v2/assets/x' }, ctx);

        const form = (fetchMock.mock.calls[0][1] as RequestInit).body as FormData;
        expect(await (form.get('file') as Blob).text()).toBe('hello');
        expect(binary).toEqual({
            __dotcmsBinary: true,
            contentType: 'image/png',
            base64: 'iVBOR/8=',
            byteLength: 5
        });
    });
});

describe('createRuntimeCore', () => {
    const fetchMock = vi.fn();

    beforeEach(() => {
        fetchMock.mockReset();
        fetchMock.mockResolvedValue(jsonResponse({ entity: [] }));
        global.fetch = fetchMock as unknown as typeof fetch;
    });

    it('runs code in the sandbox its platform supplies', async () => {
        const createSandbox = vi.fn(createWorkerSandbox);
        const dotcms = createRuntimeCore(
            { url: 'https://demo.dotcms.com', token: 'tok' },
            { createSandbox }
        );

        const result = await dotcms.run('return 1 + 1');

        expect(result).toMatchObject({ success: true, value: 2 });
        expect(createSandbox).toHaveBeenCalledTimes(1);
    });

    it('injects the platform’s default spec when asked to include one', async () => {
        const defaultSpec = vi.fn().mockResolvedValue({ paths: { '/api/v1/x': {} } });
        const dotcms = createRuntimeCore(
            { url: 'https://demo.dotcms.com', token: 'tok', includeSpec: true },
            { createSandbox: createWorkerSandbox, defaultSpec }
        );

        const result = await dotcms.run('return Object.keys(spec.paths)');

        expect(result).toMatchObject({ success: true, value: ['/api/v1/x'] });
    });
});
