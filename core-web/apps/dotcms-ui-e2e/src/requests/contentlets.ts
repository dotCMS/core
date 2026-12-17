import { APIRequestContext, expect } from '@playwright/test';
import { admin1 } from '@utils/credentials';
import { generateBase64Credentials } from '@utils/generateBase64Credential';

/**
 * Represents a dotCMS contentlet returned from the API.
 */
export interface Contentlet {
    identifier: string;
    inode: string;
    title: string;
    contentType: string;
    languageId: number;
    [key: string]: unknown;
}

/**
 * Creates a contentlet via the workflow fire/publish API.
 *
 * @param request - Playwright APIRequestContext
 * @param data - Contentlet fields including contentType
 * @returns The created contentlet
 */
export async function createContentlet(
    request: APIRequestContext,
    data: Record<string, unknown>
): Promise<Contentlet> {
    const endpoint = `/api/v1/workflow/actions/default/fire/PUBLISH?indexPolicy=WAIT_FOR`;
    const response = await request.post(endpoint, {
        data: {
            contentlet: data
        },
        headers: {
            Authorization: generateBase64Credentials(admin1.username, admin1.password)
        }
    });

    expect(response.status()).toBe(200);

    const responseData = await response.json();

    return extractFiredContentlet(responseData.entity);
}

/**
 * Unwraps a contentlet from a workflow `fire` response.
 *
 * The endpoint does not return the contentlet directly — it returns
 * `{ results: [ { "<identifier>": { ...contentlet } } ], summary: {...} }`. Returning `entity`
 * as-is yields an object whose `identifier` is `undefined`, which fails silently at every call
 * site (a cleanup `deleteContentlets([undefined])` simply deletes nothing).
 *
 * Mirrors the unwrapping already done in `fixtures/relationship.fixture.ts`. Falls back to the
 * raw entity so an endpoint that does return a bare contentlet keeps working.
 */
function extractFiredContentlet(entity: unknown): Contentlet {
    const results = (entity as { results?: Record<string, unknown>[] })?.results;

    if (Array.isArray(results) && results.length > 0) {
        const payload = Object.values(results[0])[0];

        expect(
            payload != null && typeof payload === 'object',
            `fire response result entry missing contentlet: ${JSON.stringify(results[0])}`
        ).toBe(true);

        return payload as Contentlet;
    }

    return entity as Contentlet;
}

/**
 * Creates a dotAsset contentlet from an in-memory file, in one multipart call.
 *
 * Mirrors what the product itself does (`DotUploadFileService.uploadDotAsset` →
 * `DotWorkflowActionsFireService.newContentlet`): a `PUT .../fire/NEW` whose body carries the binary
 * as the `file` part and the contentlet as a `json` part. Going through `/api/v1/temp` first would
 * work too, but that endpoint fingerprints the caller (session + origin), so a single call is one
 * less thing to get wrong from a test runner.
 *
 * `indexPolicy=WAIT_FOR` is what makes this usable for seeding — the asset is searchable by the time
 * the request returns, so a test can open a picker and expect to find it.
 *
 * @param request - Playwright APIRequestContext
 * @param file - The file to store, as `{ name, mimeType, buffer }`
 * @param hostFolder - Site identifier or folder id the asset is created under
 * @returns The created contentlet
 */
export async function createDotAsset(
    request: APIRequestContext,
    file: { name: string; mimeType: string; buffer: Buffer },
    hostFolder: string
): Promise<Contentlet> {
    const endpoint = `/api/v1/workflow/actions/default/fire/NEW?indexPolicy=WAIT_FOR`;
    const response = await request.put(endpoint, {
        multipart: {
            file: { name: file.name, mimeType: file.mimeType, buffer: file.buffer },
            json: JSON.stringify({
                contentlet: { contentType: 'dotAsset', file: file.name, hostFolder }
            })
        },
        headers: {
            Authorization: generateBase64Credentials(admin1.username, admin1.password)
        }
    });

    expect(response.status()).toBe(200);

    const responseData = await response.json();

    return responseData.entity as Contentlet;
}

/**
 * Saves and publishes a new version of an existing dotAsset with a replacement file.
 *
 * Same multipart shape as {@link createDotAsset}, fired as `PUBLISH` and addressed by `identifier`.
 * The content type is repeated on purpose: the resource maps the `file` part onto the type's binary
 * field only when it can resolve the type from the JSON part.
 *
 * @param request - Playwright APIRequestContext
 * @param identifier - Identifier of the dotAsset to version
 * @param file - The replacement file, as `{ name, mimeType, buffer }`
 * @returns The new version of the contentlet (new `inode`, same `identifier`)
 */
export async function publishDotAssetVersion(
    request: APIRequestContext,
    identifier: string,
    file: { name: string; mimeType: string; buffer: Buffer }
): Promise<Contentlet> {
    const endpoint = `/api/v1/workflow/actions/default/fire/PUBLISH?indexPolicy=WAIT_FOR`;
    const response = await request.put(endpoint, {
        multipart: {
            file: { name: file.name, mimeType: file.mimeType, buffer: file.buffer },
            json: JSON.stringify({
                contentlet: { identifier, contentType: 'dotAsset', file: file.name }
            })
        },
        headers: {
            Authorization: generateBase64Credentials(admin1.username, admin1.password)
        }
    });

    expect(response.status()).toBe(200);

    const responseData = await response.json();

    return responseData.entity as Contentlet;
}

/**
 * Relates content via the relationship API.
 * Uses the PUBLISH workflow action to save content with relationship data.
 *
 * @param request - Playwright APIRequestContext
 * @param contentletIdentifier - The identifier of the parent contentlet
 * @param relationshipVariable - The variable name of the relationship field
 * @param relatedIdentifiers - Array of identifiers to relate
 */
export async function relateContent(
    request: APIRequestContext,
    contentletIdentifier: string,
    relationshipVariable: string,
    relatedIdentifiers: string[]
): Promise<Contentlet> {
    const endpoint = `/api/v1/workflow/actions/default/fire/PUBLISH?indexPolicy=WAIT_FOR`;
    const response = await request.put(endpoint, {
        data: {
            contentlet: {
                identifier: contentletIdentifier,
                [relationshipVariable]: relatedIdentifiers.join(',')
            }
        },
        headers: {
            Authorization: generateBase64Credentials(admin1.username, admin1.password)
        }
    });

    expect(response.status()).toBe(200);
    const responseData = await response.json();
    return responseData.entity as Contentlet;
}

/**
 * Locks a contentlet for the admin user, through `PUT /api/v1/content/_lock/{inodeOrIdentifier}`.
 *
 * The legacy editor opens content read-only unless the user holds its lock
 * (`EditContentletAction` sets `CONTENT_EDITABLE` only for the lock owner), so a test that edits
 * in it locks the content first rather than clicking "Make Editable".
 *
 * The endpoint looks the contentlet up in one language, read from the database and cache. With
 * no `language` it takes the request's language (a `language_id` parameter, the session's
 * language, else the instance default), and a contentlet with no version in that language answers
 * 404 "The contentlet ... and language ... does not exist". That language can change between
 * seeding and locking: the Playwright `request` fixture shares one admin server session across
 * workers through `storageState` (`playwright.config.ts:107`), specs such as
 * `uve-translate-new-editor.spec.ts` and `deep-link-missing-language.spec.ts` set `language_id`
 * on that session, and `LanguageWebAPIImpl.getLanguage` stores it there. So the language is
 * required: pass the contentlet's own.
 *
 * @param request - Playwright APIRequestContext
 * @param inodeOrIdentifier - The contentlet to lock
 * @param languageId - The language of the contentlet to lock
 */
export async function lockContentlet(
    request: APIRequestContext,
    inodeOrIdentifier: string,
    languageId: number
): Promise<void> {
    const response = await request.put(
        `/api/v1/content/_lock/${inodeOrIdentifier}?language=${languageId}`,
        {
            headers: {
                Authorization: generateBase64Credentials(admin1.username, admin1.password)
            }
        }
    );

    expect(
        response.status(),
        `failed to lock ${inodeOrIdentifier} (language ${languageId}): ${await response.text()}`
    ).toBe(200);
}

/**
 * A contentlet by inode, read from the database through `GET /api/v1/content/{inode}`: any
 * version, including one a later save has superseded.
 *
 * @param request - Playwright APIRequestContext
 * @param inode - The version's inode
 * @returns The contentlet
 */
export async function getContentlet(
    request: APIRequestContext,
    inode: string
): Promise<Contentlet> {
    const response = await request.get(`/api/v1/content/${inode}`, {
        headers: {
            Authorization: generateBase64Credentials(admin1.username, admin1.password)
        }
    });

    expect(response.status(), `failed to read contentlet ${inode}: ${await response.text()}`).toBe(
        200
    );

    return (await response.json()).entity as Contentlet;
}

/** What {@link findWorkingContentlet} looks for. */
export interface WorkingContentletQuery {
    /** The content's identifier. */
    identifier?: string;
    /** A content type variable: the newest content of that type, or the one with `title`. */
    contentType?: string;
    /** The contentlet's title, matched exactly. */
    title?: string;
    languageId?: number;
}

/**
 * The working version of a contentlet, from the content index (`POST /api/content/_search`), or
 * `null` while the index has none. Content of a type is looked for among its 20 newest.
 *
 * @param request - Playwright APIRequestContext
 * @param query - The identifier, or the content type and title, and the language
 * @returns The working contentlet, or `null`
 */
export async function findWorkingContentlet(
    request: APIRequestContext,
    { identifier, contentType, title, languageId }: WorkingContentletQuery
): Promise<Contentlet | null> {
    const terms = ['+working:true', '+deleted:false'];

    if (identifier) {
        terms.push(`+identifier:${identifier}`);
    }

    if (contentType) {
        terms.push(`+contentType:${contentType}`);
    }

    if (languageId) {
        terms.push(`+languageId:${languageId}`);
    }

    const response = await request.post('/api/content/_search', {
        data: { query: terms.join(' '), sort: 'modDate desc', limit: 20, offset: 0 },
        headers: {
            Authorization: generateBase64Credentials(admin1.username, admin1.password)
        }
    });

    expect(response.status(), `content search failed: ${await response.text()}`).toBe(200);

    const contentlets: Contentlet[] =
        (await response.json()).entity?.jsonObjectView?.contentlets ?? [];

    return contentlets.find((contentlet) => !title || contentlet.title === title) ?? null;
}

/**
 * Deletes contentlets by their identifiers.
 *
 * Fires DESTROY through the WORKFLOW resource. `/api/v1/content/actions/...` — which this used to
 * call — does not exist and answered 404 for every contentlet, so nothing was ever deleted and the
 * 404 was swallowed as "already gone". Every suite using this leaked its seeded content into the
 * environment on each run.
 *
 * @param request - Playwright APIRequestContext
 * @param identifiers - Array of contentlet identifiers to delete
 */
export async function deleteContentlets(
    request: APIRequestContext,
    identifiers: string[]
): Promise<void> {
    for (const identifier of identifiers) {
        const endpoint = `/api/v1/workflow/actions/default/fire/DESTROY?identifier=${identifier}`;
        const response = await request.put(endpoint, {
            headers: {
                Authorization: generateBase64Credentials(admin1.username, admin1.password)
            },
            data: {}
        });
        // Accept 200 or 404 (already deleted)
        expect([200, 404]).toContain(response.status());
    }
}

/**
 * The contentlets of one content type, as the content search API answers them.
 *
 * For checks that need what was written rather than what a listing shows: an import places rows by
 * its own rules, often outside the folder on screen, so the listing is no evidence either way.
 *
 * @param request - Playwright APIRequestContext
 * @param contentTypeVariable - the content type's variable
 * @returns The contentlets found, possibly none
 */
export async function findContentletsOfType(
    request: APIRequestContext,
    contentTypeVariable: string
): Promise<Contentlet[]> {
    const response = await request.post('/api/content/_search', {
        headers: {
            Authorization: generateBase64Credentials(admin1.username, admin1.password)
        },
        data: {
            query: `+contentType:${contentTypeVariable} +deleted:false`,
            limit: 100,
            offset: 0
        }
    });
    expect(response.status()).toBe(200);

    const body = await response.json();

    return (body.entity?.jsonObjectView?.contentlets ?? []) as Contentlet[];
}

/**
 * How many versions of a contentlet the content index holds, archived ones included, so a test
 * can tell content that was archived (still there) from content that was deleted (gone).
 * `findWorkingContentlet` cannot: it leaves archived content out.
 *
 * @param request - Playwright APIRequestContext
 * @param identifier - The contentlet's identifier
 * @returns The number of indexed versions; `0` once the content is deleted
 */
export async function countIndexedVersions(
    request: APIRequestContext,
    identifier: string
): Promise<number> {
    const response = await request.post('/api/content/_search', {
        data: { query: `+identifier:${identifier}`, limit: 20, offset: 0 },
        headers: {
            Authorization: generateBase64Credentials(admin1.username, admin1.password)
        }
    });

    expect(response.status(), `content search failed: ${await response.text()}`).toBe(200);

    return ((await response.json()).entity?.jsonObjectView?.contentlets ?? []).length;
}
