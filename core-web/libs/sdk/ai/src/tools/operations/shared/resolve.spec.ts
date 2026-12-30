import { vi } from 'vitest';

import { RESOLVE_ENDPOINTS, resolveLanguageId, resolveSite } from './resolve';

import {
    HttpError,
    NetworkError,
    ValidationError,
    type DotCMSRuntime,
    type RequestOptions
} from '../../../runtime';
import { unlistedCalls } from '../../toolkit/endpoints';

// Every request the fake below sees. After each test, all of them must be in the shared
// RESOLVE_ENDPOINTS every page tool includes — otherwise resolution works here and is refused
// in production.
const seen: RequestOptions[] = [];
afterEach(() => {
    expect(unlistedCalls(RESOLVE_ENDPOINTS, seen.splice(0))).toEqual([]);
});

const DEMO_SITE = {
    identifier: '48190c8c-42c4-46af-8d1a-0cd5db894797',
    hostname: 'demo.dotcms.com',
    isDefault: true,
    archived: false,
    live: true
};

/**
 * A runtime whose context cache can be empty — the reported failure mode. Every loader inside
 * `loadContext()` swallows its own error and returns `[]`, so one bad response during the
 * single per-session load leaves the cache empty for the whole session.
 */
function fakeRuntime(options?: {
    cachedSites?: unknown[];
    cachedLanguages?: unknown[];
    onRequest?: (options: RequestOptions) => unknown;
    contextThrows?: boolean;
}) {
    const calls: RequestOptions[] = [];
    const request = vi.fn(async (opts: RequestOptions) => {
        seen.push(opts);
        calls.push(opts);

        return options?.onRequest ? options.onRequest(opts) : {};
    });
    const loadContext = vi.fn(async () => {
        if (options?.contextThrows) {
            throw new Error('context boom');
        }

        return {
            contentTypes: [],
            sites: options?.cachedSites ?? [],
            languages: options?.cachedLanguages ?? [],
            currentUser: null
        };
    });

    return { runtime: { request, loadContext } as unknown as DotCMSRuntime, calls };
}

describe('resolveSite', () => {
    it('uses the cache when it has the site, without any extra request', async () => {
        const { runtime, calls } = fakeRuntime({ cachedSites: [DEMO_SITE] });

        const site = await resolveSite(runtime, 'demo.dotcms.com');

        expect(site).toEqual({
            identifier: DEMO_SITE.identifier,
            hostname: 'demo.dotcms.com',
            live: true
        });
        expect(calls).toHaveLength(0);
    });

    describe('the site live state', () => {
        // The page tools tell the agent when a site is unpublished, so an unpublished site is not
        // reported as reachable. Unknown stays unknown: no field, no claim.
        it('carries live=false from the session cache', async () => {
            const { runtime } = fakeRuntime({ cachedSites: [{ ...DEMO_SITE, live: false }] });

            const site = await resolveSite(runtime, 'demo.dotcms.com');

            expect(site.live).toBe(false);
        });

        it('carries live=false from the hostname lookup', async () => {
            const { runtime } = fakeRuntime({
                cachedSites: [],
                onRequest: (opts) =>
                    opts.path === '/api/v1/site' ? { entity: [{ ...DEMO_SITE, live: false }] } : {}
            });

            const site = await resolveSite(runtime, 'demo.dotcms.com');

            expect(site.live).toBe(false);
        });

        it('carries live=false from the identifier lookup', async () => {
            const { runtime } = fakeRuntime({
                cachedSites: [],
                onRequest: (opts) =>
                    opts.path === `/api/v1/site/${DEMO_SITE.identifier}`
                        ? { entity: { ...DEMO_SITE, live: false } }
                        : {}
            });

            const site = await resolveSite(runtime, DEMO_SITE.identifier);

            expect(site.live).toBe(false);
        });

        it('leaves live unknown when the payload has no live field', async () => {
            const withoutLive = { identifier: DEMO_SITE.identifier, hostname: DEMO_SITE.hostname };
            const { runtime } = fakeRuntime({
                cachedSites: [],
                onRequest: (opts) => (opts.path === '/api/v1/site' ? { entity: [withoutLive] } : {})
            });

            const site = await resolveSite(runtime, 'demo.dotcms.com');

            expect(site.live).toBeUndefined();
        });
    });

    describe('when the session cache is empty (the reported failure)', () => {
        // Reported from a real session: page_create / page_place_content / page_verify all
        // failed with "Available sites: (none found)" — for the default site, and even when
        // passed a correct site identifier. An empty cache is not evidence a site is missing.
        it('resolves an identifier directly instead of rejecting it', async () => {
            const { runtime, calls } = fakeRuntime({
                cachedSites: [],
                onRequest: (opts) =>
                    opts.path === `/api/v1/site/${DEMO_SITE.identifier}`
                        ? { entity: DEMO_SITE }
                        : {}
            });

            const site = await resolveSite(runtime, DEMO_SITE.identifier);

            expect(site.identifier).toBe(DEMO_SITE.identifier);
            expect(site.hostname).toBe('demo.dotcms.com');
            expect(calls[0].path).toBe(`/api/v1/site/${DEMO_SITE.identifier}`);
        });

        it('resolves a hostname via the filtered site list', async () => {
            const { runtime } = fakeRuntime({
                cachedSites: [],
                onRequest: (opts) => (opts.path === '/api/v1/site' ? { entity: [DEMO_SITE] } : {})
            });

            const site = await resolveSite(runtime, 'demo.dotcms.com');

            expect(site.identifier).toBe(DEMO_SITE.identifier);
        });

        it('resolves an unpublished site by hostname', async () => {
            // As the instance answers: without `archive`, the list holds only live sites;
            // `archive=false` adds the unpublished (stopped) ones.
            const unpublished = { ...DEMO_SITE, live: false };
            const { runtime, calls } = fakeRuntime({
                cachedSites: [],
                onRequest: (opts) =>
                    opts.path === '/api/v1/site' && opts.query?.['archive'] === false
                        ? { entity: [unpublished] }
                        : { entity: [] }
            });

            const site = await resolveSite(runtime, 'demo.dotcms.com');

            expect(site.identifier).toBe(DEMO_SITE.identifier);
            expect(calls[0].query).toEqual({
                filter: 'demo.dotcms.com',
                archive: false,
                per_page: 50,
                page: 1
            });
        });

        it('still resolves when loadContext itself throws', async () => {
            const { runtime } = fakeRuntime({
                contextThrows: true,
                onRequest: (opts) => (opts.path === '/api/v1/site' ? { entity: [DEMO_SITE] } : {})
            });

            await expect(resolveSite(runtime, 'demo.dotcms.com')).resolves.toEqual({
                identifier: DEMO_SITE.identifier,
                hostname: 'demo.dotcms.com',
                live: true
            });
        });

        it('explains that the context did not load rather than claiming no sites exist', async () => {
            const { runtime } = fakeRuntime({ cachedSites: [], onRequest: () => ({}) });

            await expect(resolveSite(runtime, 'ghost.example.com')).rejects.toThrow(
                /site list is empty[\s\S]*context load failed/i
            );
        });
    });

    it('does not accept a substring near-miss from the filtered list', async () => {
        // The list endpoint filters by substring, so `demo` also returns `demo-backup`.
        // Accepting a near-miss would write content to the wrong site.
        const { runtime } = fakeRuntime({
            cachedSites: [],
            onRequest: (opts) =>
                opts.path === '/api/v1/site'
                    ? { entity: [{ identifier: 'other-id', hostname: 'demo-backup.dotcms.com' }] }
                    : {}
        });

        await expect(resolveSite(runtime, 'demo.dotcms.com')).rejects.toThrow(/not found|empty/i);
    });

    it('reports a genuine miss with the sites it does know about', async () => {
        const { runtime } = fakeRuntime({ cachedSites: [DEMO_SITE], onRequest: () => ({}) });

        await expect(resolveSite(runtime, 'ghost.example.com')).rejects.toThrow(
            /Available sites: demo\.dotcms\.com/
        );
    });

    it('rethrows a non-404 lookup failure instead of reporting "not found"', async () => {
        // A 500 while looking up a site says nothing about whether that site exists.
        const { runtime } = fakeRuntime({
            cachedSites: [],
            onRequest: () => {
                throw new HttpError(500, 'Server Error', 'boom');
            }
        });

        await expect(resolveSite(runtime, DEMO_SITE.identifier)).rejects.toThrow(/500|boom/i);
    });

    describe('a hostname lookup that fails', () => {
        // Reported as "not found" — a ValidationError — these told the model its input was
        // wrong and not to retry, when the instance was only unavailable or the token rejected.
        it.each([
            ['a 503', () => new HttpError(503, 'Service Unavailable', 'restarting'), HttpError],
            ['a 401', () => new HttpError(401, 'Unauthorized', 'bad token'), HttpError],
            [
                'no response at all',
                () => new NetworkError('GET', '/api/v1/site', new Error('ECONNREFUSED')),
                NetworkError
            ]
        ])('rethrows %s as the error it is', async (_label, make, type) => {
            const { runtime } = fakeRuntime({
                cachedSites: [],
                onRequest: () => {
                    throw make();
                }
            });

            const error = await resolveSite(runtime, 'demo.dotcms.com').catch((e: unknown) => e);

            expect(error).toBeInstanceOf(type);
            expect(error).not.toBeInstanceOf(ValidationError);
        });

        it('still reports a 404 from the lookup as "not found"', async () => {
            const { runtime } = fakeRuntime({
                cachedSites: [],
                onRequest: () => {
                    throw new HttpError(404, 'Not Found', '');
                }
            });

            await expect(resolveSite(runtime, 'ghost.example.com')).rejects.toBeInstanceOf(
                ValidationError
            );
        });
    });
});

describe('resolveLanguageId', () => {
    const EN = { id: 1, isoCode: 'en-us' };
    const ES = { id: 2, isoCode: 'es-es' };

    it('accepts an id present in the cache', async () => {
        const { runtime } = fakeRuntime({ cachedLanguages: [EN, ES] });
        await expect(resolveLanguageId(runtime, 2)).resolves.toBe(2);
    });

    it('rejects an id the instance does not have', async () => {
        // dotCMS silently falls back to the default language rather than rejecting, so an
        // unknown id would write to the WRONG language while the manifest echoed the id asked for.
        const { runtime } = fakeRuntime({ cachedLanguages: [EN, ES] });
        await expect(resolveLanguageId(runtime, 12)).rejects.toThrow(/does not exist/i);
    });

    it('trusts the caller when the language list could not be loaded', async () => {
        // Same rule as sites: an empty list is a failed load, not proof of absence. Refusing
        // here would block every call for the rest of the session.
        const { runtime } = fakeRuntime({ cachedLanguages: [], onRequest: () => ({}) });
        await expect(resolveLanguageId(runtime, 12)).resolves.toBe(12);
    });

    it('falls back to a live read when the cache is empty', async () => {
        const { runtime } = fakeRuntime({
            cachedLanguages: [],
            onRequest: (opts) => (opts.path === '/api/v2/languages' ? { entity: [EN, ES] } : {})
        });

        await expect(resolveLanguageId(runtime, 12)).rejects.toThrow(/does not exist/i);
        await expect(resolveLanguageId(runtime, 2)).resolves.toBe(2);
    });

    it("defaults to the instance's first language rather than a hardcoded 1", async () => {
        const { runtime } = fakeRuntime({ cachedLanguages: [{ id: 7, isoCode: 'fr-fr' }] });
        await expect(resolveLanguageId(runtime, undefined)).resolves.toBe(7);
    });
});
