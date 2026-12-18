/**
 * Logging answers in the shape of `contracts/logging-api.md`, for mocking
 * `/api/v1/observability/logging/*` in the observability specs.
 */

export function signInProfile(overrides: Record<string, unknown> = {}) {
    return {
        id: 'sign-in',
        nameKey: 'observability.profile.sign-in.name',
        descriptionKey: 'observability.profile.sign-in.description',
        name: 'Sign-in and authentication',
        description: 'Signing in, single sign-on, API tokens, account lockout and WebDAV sign-in.',
        volume: 'MODERATE',
        loggerCount: 3,
        packages: ['com.dotcms.auth', 'com.dotcms.cms.login'],
        classes: ['com.dotcms.rest.WebResource'],
        activeChangeId: null,
        ...overrides
    };
}

export function indexingProfile(overrides: Record<string, unknown> = {}) {
    return signInProfile({
        id: 'indexing',
        nameKey: 'observability.profile.indexing.name',
        descriptionKey: 'observability.profile.indexing.description',
        name: 'Indexing and reindexing',
        description: 'Adding content to the search index and full reindexes.',
        volume: 'HIGH',
        loggerCount: 2,
        packages: ['com.dotcms.content.elasticsearch.business'],
        classes: ['com.dotcms.content.index.IndexAPIImpl'],
        ...overrides
    });
}

export function profiles() {
    return [signInProfile(), indexingProfile()];
}

/** An active profile change that ends `minutes` from now. */
export function activeProfileChange(
    createdBy: { userId: string; name: string },
    overrides: Record<string, unknown> = {},
    minutes = 30
) {
    const now = Date.now();

    return {
        changeId: 'c-7f3e',
        type: 'PROFILE',
        profileId: 'sign-in',
        names: ['com.dotcms.auth', 'com.dotcms.cms.login', 'com.dotcms.rest.WebResource'],
        level: 'DEBUG',
        state: 'ACTIVE',
        origin: 'PORTLET',
        createdBy,
        createdAt: new Date(now).toISOString(),
        endsAt: new Date(now + minutes * 60_000).toISOString(),
        latestAllowedEndsAt: new Date(now + 240 * 60_000).toISOString(),
        endedBy: null,
        endedAt: null,
        confirmation: null,
        ...overrides
    };
}

export function loggerState(name: string, overrides: Record<string, unknown> = {}) {
    return {
        name,
        level: 'INFO',
        ownLevel: null,
        source: 'INHERITED',
        profileId: null,
        changeId: null,
        inheritedFrom: 'ROOT',
        protected: false,
        ...overrides
    };
}

/** A package, a class below it, an unrelated logger, a protected one and the root logger. */
export function loggers() {
    return [
        loggerState('ROOT', {
            level: 'WARN',
            ownLevel: 'WARN',
            source: 'CONFIGURATION',
            inheritedFrom: null
        }),
        loggerState('com.dotcms.content', {
            ownLevel: 'INFO',
            source: 'CONFIGURATION',
            inheritedFrom: null
        }),
        loggerState('com.dotcms.content.business.ContentletJsonHelper', {
            inheritedFrom: 'com.dotcms.content'
        }),
        loggerState('com.dotcms.rendering'),
        loggerState('com.dotcms.security', { protected: true })
    ];
}

/** Entries of the record of changes, newest first, as `GET /logging/history` answers them. */
export function historyEntries() {
    return [
        {
            id: 92,
            changeId: 'c-7f3e',
            action: 'ENDED_BY_TIME',
            type: 'PROFILE',
            profileId: 'sign-in',
            names: ['com.dotcms.auth', 'com.dotcms.cms.login', 'com.dotcms.rest.WebResource'],
            level: 'DEBUG',
            origin: 'SYSTEM',
            by: null,
            at: '2026-12-09T15:30:00Z',
            endsAt: '2026-12-09T15:30:00Z',
            previousEndsAt: null
        },
        {
            id: 91,
            changeId: 'c-7f3e',
            action: 'EXTENDED',
            type: 'PROFILE',
            profileId: 'sign-in',
            names: ['com.dotcms.auth', 'com.dotcms.cms.login', 'com.dotcms.rest.WebResource'],
            level: 'DEBUG',
            origin: 'PORTLET',
            by: { userId: 'dotcms.org.2', name: 'Second Admin' },
            at: '2026-12-09T14:20:00Z',
            endsAt: '2026-12-09T15:30:00Z',
            previousEndsAt: '2026-12-09T14:30:00Z'
        },
        {
            id: 90,
            changeId: 'c-api1',
            action: 'LEVEL_SET',
            type: 'LEVEL',
            profileId: null,
            names: ['com.dotcms.rendering'],
            level: 'WARN',
            origin: 'API',
            by: { userId: 'dotcms.org.3', name: 'Third Admin' },
            at: '2026-12-09T14:10:00Z',
            endsAt: null,
            previousEndsAt: null
        }
    ];
}
