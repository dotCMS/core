import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import {
    OBSERVABILITY_CHECK_STATUSES,
    OBSERVABILITY_SECTIONS
} from './models/observability.models';

/**
 * Every message key the portlet uses must exist, with text, in the shipped
 * Language.properties (FR-040, SC-007). Literal keys are collected from the library's
 * templates and TypeScript; keys the code builds from a value are listed by family below.
 * Literal text typed straight into a template cannot be caught here and is a review item.
 */

const LIB_DIR = fileURLToPath(new URL('.', import.meta.url));
const LANGUAGE_PROPERTIES = resolve(
    LIB_DIR,
    '../../../../../../dotCMS/src/main/webapp/WEB-INF/messages/Language.properties'
);

/** The checks registered by the health subsystem; each needs a readable name (FR-045). */
const HEALTH_CHECK_NAMES = [
    'application',
    'cache',
    'cache-transport',
    'cdi-initialization',
    'database',
    'elasticsearch',
    'gc',
    'reindex-mapping',
    'servlet-container',
    'shutdown',
    'system',
    'threads',
    'velocity'
];

const KEY_PATTERN =
    /['"`]((?:observability\.|com\.dotcms\.repackage\.javax\.portlet\.title\.observability)[A-Za-z0-9_.-]*[A-Za-z0-9_-])['"`]/g;

function sourceFiles(dir: string): string[] {
    return readdirSync(dir).flatMap((name) => {
        const path = join(dir, name);
        if (statSync(path).isDirectory()) {
            return name === 'testing' ? [] : sourceFiles(path);
        }

        const isSource = path.endsWith('.ts') || path.endsWith('.html');

        return isSource && !path.endsWith('.spec.ts') ? [path] : [];
    });
}

function literalKeys(): string[] {
    const keys = new Set<string>();
    for (const file of sourceFiles(LIB_DIR)) {
        for (const match of readFileSync(file, 'utf8').matchAll(KEY_PATTERN)) {
            keys.add(match[1]);
        }
    }

    return [...keys].sort();
}

function loadProperties(): Map<string, string> {
    const properties = new Map<string, string>();
    for (const line of readFileSync(LANGUAGE_PROPERTIES, 'utf8').split(/\r?\n/)) {
        const trimmed = line.trim();
        if (!trimmed || trimmed.startsWith('#') || trimmed.startsWith('!')) {
            continue;
        }

        const separator = trimmed.search(/[=:]/);
        if (separator > 0) {
            properties.set(trimmed.slice(0, separator).trim(), trimmed.slice(separator + 1).trim());
        }
    }

    return properties;
}

describe('observability message keys', () => {
    const properties = loadProperties();

    function missingOrEmpty(keys: string[]): string[] {
        return keys.filter((key) => !properties.get(key));
    }

    it('should find the keys the library uses', () => {
        expect(literalKeys().length).toBeGreaterThan(0);
    });

    it('should have text for every key written in the library', () => {
        expect(missingOrEmpty(literalKeys())).toEqual([]);
    });

    it('should have text for the portlet title', () => {
        expect(
            missingOrEmpty(['com.dotcms.repackage.javax.portlet.title.observability-beta'])
        ).toEqual([]);
    });

    it('should have text for every section name', () => {
        expect(
            missingOrEmpty(
                OBSERVABILITY_SECTIONS.map((section: { labelKey: string }) => section.labelKey)
            )
        ).toEqual([]);
    });

    it('should have a word for every status', () => {
        expect(
            missingOrEmpty(
                OBSERVABILITY_CHECK_STATUSES.map(
                    (status: string) => `observability.status.${status}`
                )
            )
        ).toEqual([]);
    });

    it('should have a readable name for every health check', () => {
        expect(
            missingOrEmpty(HEALTH_CHECK_NAMES.map((name) => `observability.health.check.${name}`))
        ).toEqual([]);
    });
});
