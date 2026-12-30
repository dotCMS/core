import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, resolve } from 'node:path';

import {
    OBSERVABILITY_CHANGE_RECORD_ACTIONS,
    OBSERVABILITY_CHECK_STATUSES,
    OBSERVABILITY_LOG_PROFILE_VOLUMES,
    OBSERVABILITY_LOGGER_SOURCES,
    OBSERVABILITY_LOGGING_ERROR_CODES,
    OBSERVABILITY_SECTIONS
} from './models/observability.models';

/**
 * Every message key the portlet uses must exist, with text, in the shipped
 * Language.properties (FR-040, SC-007). Literal keys are collected from the library's
 * templates and TypeScript; keys the code builds from a value are listed by family below.
 * Literal text typed straight into a template cannot be caught here and is a review item.
 */

const LIB_DIR = __dirname;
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

/** The metric keys of `data-model.md` section 2.6; each needs a readable name (FR-011, FR-040). */
const METRIC_KEYS = [
    'db.connections.active',
    'db.connections.max',
    'db.connections.waiting',
    'http.requests.perMinute',
    'http.errors.serverShare',
    'http.errors.clientShare',
    'http.requests.inProgress',
    'http.responseTime.averageMs',
    'sessions.active',
    'memory.heap.usedBytes',
    'memory.heap.availableBytes',
    'gc.timePercent',
    'search.reachable',
    'search.clusterState',
    'cache.hitRatePercent',
    'cache.invalidations.dropped',
    'cache.invalidations.failed'
];

/** Every reason a figure has no value (FR-013). */
const METRIC_MISSING_STATES = ['NOT_REPORTED', 'NOT_ENOUGH_DATA', 'NO_TRAFFIC', 'NOT_APPLICABLE'];

const METRIC_UNITS = ['COUNT', 'PER_MINUTE', 'PERCENT', 'MILLISECONDS', 'BYTES', 'STATE'];

const METRIC_PERIODS = ['CURRENT', 'LAST_INTERVAL', 'SINCE_START', 'AS_OF_CHECK'];

/** The named states the server sends for unit STATE: search reachability and cluster state. */
const METRIC_TEXTS = ['REACHABLE', 'UNREACHABLE', 'GREEN', 'YELLOW', 'RED'];

/** The shipped log profiles; the notice names an active profile by its key (FR-017, FR-033). */
const LOG_PROFILE_IDS = [
    'sign-in',
    'saving-content',
    'workflow',
    'push-publishing',
    'indexing',
    'search-queries',
    'cache-invalidation',
    'scheduled-jobs'
];

/** Every error code the logging endpoints answer with (`contracts/logging-api.md`). */
const CONTRACT_ERROR_CODES = [
    'DURATION_OUT_OF_RANGE',
    'DURATION_NOT_ALLOWED',
    'INVALID_LEVEL',
    'INVALID_LOGGER_NAME',
    'PROTECTED_LOGGER',
    'INVALID_CHANGE_TYPE',
    'UNKNOWN_PROFILE',
    'PROFILE_ALREADY_ACTIVE',
    'CHANGE_NOT_FOUND',
    'END_TIME_BEYOND_MAXIMUM',
    'NOT_EXTENDABLE',
    'CHANGE_NOT_ACTIVE',
    'INVALID_PAGING',
    'INVALID_RANGE'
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

    it('should know every error code of the logging contract', () => {
        expect([...OBSERVABILITY_LOGGING_ERROR_CODES].sort()).toEqual(
            [...CONTRACT_ERROR_CODES].sort()
        );
    });

    it('should have text for every logging error code', () => {
        expect(
            missingOrEmpty(
                OBSERVABILITY_LOGGING_ERROR_CODES.map(
                    (code: string) => `observability.error.${code}`
                )
            )
        ).toEqual([]);
    });

    it('should have a name and description for every log profile', () => {
        expect(
            missingOrEmpty(
                LOG_PROFILE_IDS.flatMap((id) => [
                    `observability.profile.${id}.name`,
                    `observability.profile.${id}.description`
                ])
            )
        ).toEqual([]);
    });

    it('should have a word for every profile volume', () => {
        expect(
            missingOrEmpty(
                OBSERVABILITY_LOG_PROFILE_VOLUMES.map(
                    (volume: string) => `observability.logging.volume.${volume}`
                )
            )
        ).toEqual([]);
    });

    it('should have a readable name for every metric', () => {
        expect(missingOrEmpty(METRIC_KEYS.map((key) => `observability.metric.${key}`))).toEqual([]);
    });

    it('should have words for every reason a metric has no value', () => {
        expect(
            missingOrEmpty(
                METRIC_MISSING_STATES.map((state) => `observability.metric.state.${state}`)
            )
        ).toEqual([]);
    });

    it('should have text for every metric unit', () => {
        expect(
            missingOrEmpty(METRIC_UNITS.map((unit) => `observability.metric.unit.${unit}`))
        ).toEqual([]);
    });

    it('should have text for every metric period', () => {
        expect(
            missingOrEmpty(METRIC_PERIODS.map((period) => `observability.metric.period.${period}`))
        ).toEqual([]);
    });

    it('should have words for every named state a metric can have', () => {
        expect(
            missingOrEmpty(METRIC_TEXTS.map((text) => `observability.metric.text.${text}`))
        ).toEqual([]);
    });

    it('should have a word for every logger level source', () => {
        expect([...OBSERVABILITY_LOGGER_SOURCES].sort()).toEqual(
            ['CONFIGURATION', 'INHERITED', 'PERSON', 'PROFILE'].sort()
        );
        expect(
            missingOrEmpty(
                OBSERVABILITY_LOGGER_SOURCES.map(
                    (source: string) => `observability.logging.source.${source}`
                )
            )
        ).toEqual([]);
    });

    it('should have a word for every action in the record of changes', () => {
        expect([...OBSERVABILITY_CHANGE_RECORD_ACTIONS].sort()).toEqual(
            [
                'TURNED_ON',
                'EXTENDED',
                'TURNED_OFF',
                'ENDED_BY_TIME',
                'LEVEL_SET',
                'LEVEL_REVERTED'
            ].sort()
        );
        expect(
            missingOrEmpty(
                OBSERVABILITY_CHANGE_RECORD_ACTIONS.map(
                    (action: string) => `observability.logging.history.action.${action}`
                )
            )
        ).toEqual([]);
    });
});
