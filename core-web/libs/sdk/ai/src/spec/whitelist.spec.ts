import { vi } from 'vitest';

import { loadLiveSpec } from './live';
import { normalizeApiPrefix, transformSpec } from './transform';
import { whitelistPolicy } from './whitelist';

import * as script from '../../scripts/spec-transform';

/**
 * Sample request paths and whether the whitelist lets them through. An allowed entry covers
 * itself and the paths under it, by whole segment: `/api/v1/site` covers `/api/v1/site/abc`
 * but not `/api/v1/sites/…` (the rule engine), and `/api/v1/page` does not cover
 * `/api/v1/pagesomething`.
 */
const SAMPLES: Array<[string, boolean]> = [
    ['/api/v1/site', true],
    ['/api/v1/site/x', true],
    ['/api/v1/sites/x/ruleengine/rules', false],
    ['/api/v1/site/switch/x', false],
    ['/api/v1/users', true],
    ['/api/v1/user', false],
    ['/api/v1/users/loginas', false],
    ['/api/v1/users/logoutas', false],
    ['/api/v1/users/loginAsData', false],
    ['/api/v1/pagesomething', false],
    ['/api/v1/page-scanner/a11y/check', true],
    ['/api/v1/contenttype', true],
    ['/api/v1/contenttype/id/Blog', true],
    ['/api/v1/contenttype/page', false],
    ['/api/v1/contenttype/abc/fields', false],
    ['/api/v1/contenttype/abc/fields/var/title', false],
    ['/api/v1/contenttype/abc/fields/var/title/variables', true],
    ['/api/v1/workflow/actions/default/fire/PUBLISH', true],
    ['/api/v1/workflow/tasks/123', false],
    ['/api/v1/workflow/actions/separator', false],
    ['/api/v1/content/_search', true],
    ['/api/v1/content/abc', false],
    ['/api/v1/site/switch', false],
    ['/api/v1/site/abc', true],
    ['/api/v1/sites/abc/ruleengine/', false],
    ['/api/v1/users/current', true],
    ['/api/v2/tags', true],
    ['/api/v1/apps', false],
    ['/api/v1/authentication/api-token', false],
    ['/api/v1/system-table', false]
];

/** Whether the policy lets `path` through: it refuses by throwing, as the tool policies do. */
function allows(method: string, path: string): boolean {
    try {
        return whitelistPolicy({ method, path }) !== false;
    } catch {
        return false;
    }
}

describe('the spec whitelist', () => {
    it.each(SAMPLES)('decides %s → %s', (path, expected) => {
        expect(allows('GET', path)).toBe(expected);
    });

    it('agrees with transformSpec: a path is callable exactly when search can see it', () => {
        const raw = {
            openapi: '3.0.1',
            info: {},
            paths: Object.fromEntries(SAMPLES.map(([path]) => [path, { get: { summary: path } }]))
        };

        const kept = Object.keys(transformSpec(raw).spec['paths'] as object).sort();
        const callable = SAMPLES.map(([path]) => path)
            .filter((path) => allows('GET', path))
            .sort();

        expect(callable).toEqual(kept);
    });

    it('decides by path alone, as the exclusions do: the method never changes the answer', () => {
        for (const [path, expected] of SAMPLES) {
            for (const method of ['POST', 'PUT', 'DELETE']) {
                expect(allows(method, path)).toBe(expected);
            }
        }
    });

    it('says why it refused, so the model can look for an allowed endpoint', () => {
        expect(() => whitelistPolicy({ method: 'GET', path: '/api/v1/apps' })).toThrow(
            /GET \/api\/v1\/apps.*search/
        );
    });

    it('is the same transform the spec build script runs', () => {
        expect(script.transformSpec).toBe(transformSpec);
        expect(script.normalizeApiPrefix).toBe(normalizeApiPrefix);
    });
});

describe('loadLiveSpec', () => {
    const LIVE = {
        openapi: '3.0.1',
        info: { title: 'dotCMS' },
        paths: {
            '/v1/contenttype': { get: { summary: 'list' } },
            '/v1/apps': { get: { summary: 'apps' } },
            '/v1/workflow/tasks/{id}': { get: { summary: 'task' } },
            '/api/v2/tags': { get: { summary: 'tags' } }
        },
        components: { schemas: {} }
    };

    it('reads /api/openapi.json, adds the /api prefix and keeps only whitelisted paths', async () => {
        const fetchJson = vi.fn().mockResolvedValue(structuredClone(LIVE));

        const spec = await loadLiveSpec(fetchJson);

        expect(fetchJson).toHaveBeenCalledWith('/api/openapi.json');
        expect(Object.keys(spec['paths'] as object).sort()).toEqual([
            '/api/v1/contenttype',
            '/api/v2/tags'
        ]);
    });

    it('fails when the document cannot be read, rather than returning an empty spec', async () => {
        const fetchJson = vi.fn().mockRejectedValue(new Error('HTTP 500'));

        await expect(loadLiveSpec(fetchJson)).rejects.toThrow('HTTP 500');
    });
});
