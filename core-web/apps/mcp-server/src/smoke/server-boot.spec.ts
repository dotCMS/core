import { vi } from 'vitest';
import { parse as parseYaml } from 'yaml';

import { execSync, spawn } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { basename, join, sep } from 'node:path';

/**
 * Boots the BUILT artifact and speaks MCP to it over stdio.
 *
 * Every other spec in this app tests source modules, which is precisely what missed
 * issue #37337: `upload_assets.spec.ts` sat inside the xmcp tools path, so the bundle
 * executed it as a tool and the server died with `ReferenceError: describe is not defined`
 * before reading any configuration — for every user, on every invocation. Unit tests all
 * passed. The only thing that catches a crash-on-boot is starting the thing that ships.
 *
 * The `test` target declares `dependsOn: ["build"]`, so the bundle under test is always the
 * one this commit produces.
 */
const DIST = join(__dirname, '..', '..', '..', '..', 'dist', 'apps', 'mcp-server');
const SERVER = join(DIST, 'stdio.js');

const STDERR_TAIL_CHARS = 1_500;

const tail = (text: string) =>
    text.length > STDERR_TAIL_CHARS ? `…${text.slice(-STDERR_TAIL_CHARS)}` : text;

interface JsonRpcResponse {
    jsonrpc: string;
    id?: number;
    result?: { tools?: { name: string }[]; [key: string]: unknown };
    error?: { code: number; message: string };
}

/**
 * Writes the given JSON-RPC messages to the server's stdin and resolves once `expected`
 * responses have come back — or when the process exits, whichever happens first, so a
 * crash-on-boot surfaces as its real stderr rather than as a timeout.
 */
const speak = (
    messages: unknown[],
    expected: number
): Promise<{ responses: JsonRpcResponse[]; stderr: string; exitCode: number | null }> =>
    new Promise((resolve, reject) => {
        const child = spawn(process.execPath, [SERVER], {
            stdio: ['pipe', 'pipe', 'pipe'],
            // A boot failure must not be masked by a configured instance, and must not reach
            // out to one either: the server reads credentials lazily, inside tool handlers.
            // DEBUG is dropped so a developer's shell can't put chatter on stderr, which the
            // assertions below require to be empty.
            env: { ...process.env, DOTCMS_URL: '', AUTH_TOKEN: '', DEBUG: '' }
        });

        const responses: JsonRpcResponse[] = [];
        let stdout = '';
        let stderr = '';
        let settled = false;

        const finish = (exitCode: number | null) => {
            if (settled) return;
            settled = true;
            child.kill('SIGKILL');
            // A crash inside the bundle makes node echo the whole minified chunk it faulted on
            // — hundreds of KB that bury the trace they precede, and the assertion diff below
            // would print all of it. The trailing stack is the part that names the culprit.
            resolve({ responses, stderr: tail(stderr), exitCode });
        };

        child.stdout.on('data', (chunk: Buffer) => {
            stdout += chunk.toString();
            const lines = stdout.split('\n');
            // The trailing element is either '' or a partial line still being written.
            stdout = lines.pop() ?? '';

            for (const line of lines) {
                if (!line.trim()) continue;
                responses.push(JSON.parse(line) as JsonRpcResponse);
            }

            if (responses.length >= expected) finish(null);
        });

        child.stderr.on('data', (chunk: Buffer) => {
            stderr += chunk.toString();
        });

        child.on('error', reject);
        child.on('exit', (code) => finish(code));

        child.stdin.write(messages.map((message) => `${JSON.stringify(message)}\n`).join(''));
    });

describe('mcp-server boot smoke test', () => {
    // Spawning node and loading the bundle is slower than the 5s jest default.
    vi.setConfig({ testTimeout: 30_000 });

    it('has a built artifact to test', () => {
        expect(existsSync(SERVER)).toBe(true);
    });

    it('answers initialize and tools/list without crashing', async () => {
        const { responses, stderr, exitCode } = await speak(
            [
                {
                    jsonrpc: '2.0',
                    id: 1,
                    method: 'initialize',
                    params: {
                        protocolVersion: '2025-06-18',
                        capabilities: {},
                        clientInfo: { name: 'boot-smoke-test', version: '0' }
                    }
                },
                { jsonrpc: '2.0', method: 'notifications/initialized' },
                { jsonrpc: '2.0', id: 2, method: 'tools/list' }
            ],
            2
        );

        // Surfaced first: when the bundle is broken this is the only useful output there is,
        // and the assertions below would otherwise just report "undefined".
        expect({ exitCode, stderr }).toEqual({ exitCode: null, stderr: '' });

        const initialize = responses.find((response) => response.id === 1);
        expect(initialize?.error).toBeUndefined();
        expect(initialize?.result?.protocolVersion).toBeDefined();

        const list = responses.find((response) => response.id === 2);
        expect(list?.error).toBeUndefined();

        // Every module under src/tools/ is loaded as a tool, so this is also what catches a
        // non-tool file being bundled in — it would show up here as an extra entry.
        const tools = (list?.result?.tools ?? []).map((tool) => tool.name).sort();
        expect(tools).toEqual([
            'download_assets',
            'execute',
            'page_create',
            'page_place_content',
            'page_verify',
            'search',
            'upload_assets'
        ]);
    });

    it('flags a failed call as an MCP error, not as an ordinary result', async () => {
        // Unconfigured, every call fails as CONFIGURATION. Sent back as plain text content,
        // a failure looked like a result to the client: nothing in the protocol said the
        // call had failed, so a client could not show it as one or stop a chain on it.
        const { responses, stderr, exitCode } = await speak(
            [
                {
                    jsonrpc: '2.0',
                    id: 1,
                    method: 'initialize',
                    params: {
                        protocolVersion: '2025-06-18',
                        capabilities: {},
                        clientInfo: { name: 'boot-smoke-test', version: '0' }
                    }
                },
                { jsonrpc: '2.0', method: 'notifications/initialized' },
                {
                    jsonrpc: '2.0',
                    id: 2,
                    method: 'tools/call',
                    params: { name: 'page_verify', arguments: { path: '/about-us' } }
                }
            ],
            2
        );

        expect({ exitCode, stderr }).toEqual({ exitCode: null, stderr: '' });
        const call = responses.find((response) => response.id === 2);
        const result = call?.result as
            | { isError?: boolean; content?: Array<{ type: string; text: string }> }
            | undefined;
        expect(result?.isError).toBe(true);
        expect(JSON.parse(result?.content?.[0]?.text ?? '{}')).toMatchObject({
            ok: false,
            code: 'CONFIGURATION'
        });
    });

    // The test above boots dist/ in place, which never consults package.json's `files`
    // allowlist — so it would happily pass while the published tarball was missing half the
    // bundle. That is #37337 one level up: build output fine, shipped artifact broken, nothing
    // notices until a user runs it. `files` is `["*.js", "README.md"]`, a non-recursive glob
    // over names the build generates (403.js, 736.js — they change build to build, so an
    // explicit list is not possible here). If xmcp ever emits a chunk into a subdirectory, that
    // glob silently drops it.
    it('packs every file the bundle needs', () => {
        // Both packers are tried because neither is present everywhere, and each failed in
        // exactly one of the two places this runs. `npm` is absent from a pnpm-managed local
        // toolchain (`pnpm env` installs node without it), so `npm pack` died with "command
        // not found" on a dev machine. `pnpm` is on PATH in CI but old enough there to reject
        // the flag outright — "Unknown option: 'dry-run'" — which is what turned this green
        // check red after the first fix. Whichever answers first decides it; if neither does,
        // both errors are reported, because a silent packer is what made this unreadable.
        //
        // --dry-run --json reports the tarball manifest without writing one, so this needs no
        // temp directory and no tar.
        const manifest = ((): { files: { path: string }[] } => {
            const failures: string[] = [];
            for (const packer of ['pnpm', 'npm']) {
                try {
                    const raw = execSync(`${packer} pack --dry-run --json`, {
                        cwd: DIST,
                        encoding: 'utf-8',
                        stdio: ['pipe', 'pipe', 'pipe']
                    });
                    const parsed = JSON.parse(raw);

                    // npm answers with an ARRAY of manifests, pnpm with a single object.
                    return Array.isArray(parsed) ? parsed[0] : parsed;
                } catch (error) {
                    failures.push(`${packer}: ${(error as Error).message.split('\n')[0]}`);
                }
            }

            throw new Error(
                `no packer could report the tarball manifest, so the \`files\` allowlist is unverified:\n${failures.join('\n')}`
            );
        })();

        const packed = new Set(manifest.files.map((file) => file.path));

        // RECURSIVE, deliberately. A non-recursive listing would share the very blind spot
        // this test exists to cover: a chunk emitted into a subdirectory is missed by the
        // `*.js` glob AND by a flat readdir, so the comparison would pass vacuously while the
        // tarball shipped without it. Walking the tree means a nested chunk shows up here as
        // built-but-not-packed, which is the failure we want.
        const built = readdirSync(DIST, { recursive: true, encoding: 'utf-8' })
            .map((file) => file.split(sep).join('/'))
            .filter((file) => file.endsWith('.js'));

        // Guards against the empty-set trap: a build that emitted nothing would otherwise
        // satisfy "every emitted chunk is packed" vacuously.
        expect(built).toContain(basename(SERVER));
        expect(built.filter((file) => !packed.has(file))).toEqual([]);

        // The entry point and the docs npm shows on the package page.
        expect(packed).toContain('package.json');
        expect(packed).toContain('README.md');
    });

    it('serves every skill under src/skills, and nothing that belongs to the core checkout', async () => {
        // What is on disk is what must be served: every folder is a skill, and every file in
        // it is part of that skill's manifest.
        const onDisk = readdirSync(SKILLS_DIR, { withFileTypes: true })
            .filter((entry) => entry.isDirectory())
            .map((entry) => entry.name)
            .sort();
        expect(onDisk).toEqual(SERVED_SKILLS);

        const listed = await speak(
            [
                {
                    jsonrpc: '2.0',
                    id: 1,
                    method: 'initialize',
                    params: {
                        protocolVersion: '2025-06-18',
                        capabilities: {
                            extensions: { 'io.modelcontextprotocol/skills': {} }
                        },
                        clientInfo: { name: 'boot-smoke-test', version: '0' }
                    }
                },
                { jsonrpc: '2.0', method: 'notifications/initialized' },
                { jsonrpc: '2.0', id: 2, method: 'skills/list' }
            ],
            2
        );
        expect({ exitCode: listed.exitCode, stderr: listed.stderr }).toEqual({
            exitCode: null,
            stderr: ''
        });

        const initialize = listed.responses.find((response) => response.id === 1);
        expect(initialize?.error).toBeUndefined();
        const capabilities = initialize?.result?.['capabilities'] as
            | {
                  resources?: unknown;
                  extensions?: Record<string, unknown>;
              }
            | undefined;
        expect(capabilities?.extensions?.['io.modelcontextprotocol/skills']).toBeDefined();
        expect(capabilities?.resources).toBeDefined();

        const skills = (
            listed.responses.find((response) => response.id === 2)?.result as
                | { skills?: SkillEntry[]; nextCursor?: string }
                | undefined
        )?.skills;
        expect(listed.responses.find((response) => response.id === 2)?.error).toBeUndefined();
        // Fewer skills than a page holds, so a cursor would mean the test did not see the
        // whole catalog.
        expect(
            (
                listed.responses.find((response) => response.id === 2)?.result as {
                    nextCursor?: string;
                }
            )?.nextCursor
        ).toBeUndefined();

        // Exactly the skills on disk: a skill that fails to register, or one served from
        // somewhere else, shows up here.
        expect((skills ?? []).map((entry) => entry.uri).sort()).toEqual(
            SERVED_SKILLS.map((name) => `skill://${name}/SKILL.md`)
        );

        const manifest: SkillEntry['resources'] = [];
        for (const name of SERVED_SKILLS) {
            const skillDir = join(SKILLS_DIR, name);
            const frontmatter = parseYaml(
                readFileSync(join(skillDir, 'SKILL.md'), 'utf8').match(
                    /^---\r?\n([\s\S]*?)\r?\n---/
                )?.[1] ?? ''
            ) as { name: string; description: string };

            const skill = skills?.find((entry) => entry.uri === `skill://${name}/SKILL.md`);
            expect(skill?.frontmatter.name).toBe(name);
            expect(skill?.frontmatter.name).toBe(frontmatter.name);
            expect(skill?.frontmatter.description).toBe(frontmatter.description);

            expect(Array.isArray(skill?.resources), name).toBe(true);
            const files = readdirSync(skillDir, { recursive: true, encoding: 'utf-8' })
                .filter((file) => statSync(join(skillDir, file)).isFile())
                .map((file) => `skill://${name}/${file.split(sep).join('/')}`)
                .sort();
            expect((skill?.resources ?? []).map((entry) => entry.uri).sort(), name).toEqual(files);
            manifest.push(...(skill?.resources ?? []));
        }

        const reads = await speak(
            [
                {
                    jsonrpc: '2.0',
                    id: 1,
                    method: 'initialize',
                    params: {
                        protocolVersion: '2025-06-18',
                        capabilities: {},
                        clientInfo: { name: 'boot-smoke-test', version: '0' }
                    }
                },
                { jsonrpc: '2.0', method: 'notifications/initialized' },
                ...(manifest ?? []).map((entry, index) => ({
                    jsonrpc: '2.0',
                    id: index + 2,
                    method: 'resources/read',
                    params: { uri: entry.uri }
                }))
            ],
            1 + (manifest ?? []).length
        );
        expect({ exitCode: reads.exitCode, stderr: reads.stderr }).toEqual({
            exitCode: null,
            stderr: ''
        });

        for (const [index, entry] of (manifest ?? []).entries()) {
            const response = reads.responses.find((item) => item.id === index + 2);
            expect(response?.error, entry.uri).toBeUndefined();
            const content = (
                response?.result as
                    | { contents?: Array<{ text?: string; blob?: string }> }
                    | undefined
            )?.contents?.[0];
            const bytes =
                typeof content?.text === 'string'
                    ? Buffer.from(content.text, 'utf8')
                    : Buffer.from(content?.blob ?? '', 'base64');
            expect(`sha256:${createHash('sha256').update(bytes).digest('hex')}`, entry.uri).toBe(
                entry.digest
            );
            expect(bytes.byteLength, entry.uri).toBe(entry.size);

            // The markers only apply to the VTL skill, which was adapted from a copy that ran
            // inside a core checkout. The other skills name the public dotCMS/core repository
            // on purpose, for its example apps.
            if (!entry.uri.startsWith('skill://dot-ui-vtl-migration/')) continue;
            const text = bytes.toString('utf8');
            for (const forbidden of FORBIDDEN_IN_SERVED_SKILL) {
                expect(text, `${entry.uri} references ${forbidden.label}`).not.toMatch(
                    forbidden.pattern
                );
            }
        }
    });

    // The skill ships from the files under src/skills/, and that is the whole story. A build
    // step that reaches another repository for it makes every build depend on that repository
    // being reachable and makes it, not this app, the authority over what the server serves.
    // This is a tripwire for that step coming back: it reads the build's command list and the
    // build scripts. It does not prove the build is offline — `sdk-ai:generate-spec` still reads
    // the dotCMS OpenAPI description, which has nothing to do with the skill.
    it('does not fetch or compare the skill against another repository', () => {
        const project = JSON.parse(readFileSync(join(APP_ROOT, 'project.json'), 'utf8')) as {
            targets: { build: { options: { commands: string[] } } };
        };
        const upstream = /agent-toolkit|raw\.githubusercontent\.com/;
        expect(
            project.targets.build.options.commands.filter((command) => upstream.test(command))
        ).toEqual([]);

        const scriptsDir = join(APP_ROOT, 'scripts');
        const reachingUpstream = readdirSync(scriptsDir, { recursive: true, encoding: 'utf-8' })
            .filter((file) => statSync(join(scriptsDir, file)).isFile())
            .filter((file) => upstream.test(readFileSync(join(scriptsDir, file), 'utf8')));
        expect(reachingUpstream).toEqual([]);
    });

    // An MCP client hands the agent `vtl_migration.py` as text, so the agent writes the file
    // itself and has nothing to compare it with. The instance-migration guide gives it the
    // SHA-256 to check against. If the script changes and the guide does not, the agent would
    // reject the real script, or accept a stale one.
    it('documents the SHA-256 of the migration script the agent has to write to disk', () => {
        const skillDir = join(SKILLS_DIR, 'dot-ui-vtl-migration');
        const sha256 = createHash('sha256')
            .update(readFileSync(join(skillDir, 'scripts', 'vtl_migration.py')))
            .digest('hex');
        const guide = readFileSync(join(skillDir, 'reference', 'instance-migration.md'), 'utf8');

        expect(guide).toContain(sha256);
    });
});

/** `core-web/apps/mcp-server`, where `project.json` and `scripts/` live. */
const APP_ROOT = join(__dirname, '..', '..');

/** Every skill the server ships. A new folder under src/skills has to be added here too. */
const SKILLS_DIR = join(__dirname, '..', 'skills');
const SERVED_SKILLS = ['dot-ui-vtl-migration', 'dotcms-best-practices', 'dotcms-create-sites'];

interface SkillEntry {
    uri: string;
    frontmatter: { name: string; description: string };
    resources: Array<{ uri: string; digest: string; size: number }>;
}

/**
 * Markers of the core-checkout skill (uv, a token, REST, a path into this repo).
 * The MCP-driven copy must not carry them. `uv` is a whole word so it does not
 * match inside an identifier.
 */
const FORBIDDEN_IN_SERVED_SKILL: Array<{ label: string; pattern: RegExp }> = [
    { label: 'uv', pattern: /(?<![A-Za-z0-9_])uv(?![A-Za-z0-9_])/ },
    { label: 'DOTCMS_TOKEN', pattern: /DOTCMS_TOKEN/ },
    { label: 'BASE_URL', pattern: /BASE_URL/ },
    { label: 'REST basic auth', pattern: /Authorization['":\s]*Basic\b|HTTPBasicAuth/i },
    {
        label: 'a core-local path',
        pattern:
            /\.claude\/skills|core-web\/|dotCMS\/src|dotCMS\/core|migrate_custom_fields|apps\/mcp-server\//
    }
];
