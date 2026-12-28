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
