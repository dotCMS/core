import { APIRequestContext, expect } from '@playwright/test';
import { admin1 } from '@utils/credentials';
import { generateBase64Credentials } from '@utils/generateBase64Credential';

function authHeaders() {
    return {
        Authorization: generateBase64Credentials(admin1.username, admin1.password),
        'Content-Type': 'application/json'
    };
}

/**
 * Removes folders from a site, so a suite can undo what it seeded.
 *
 * Without this, every run leaves its folders behind for good. They accumulate across runs until a
 * tree level or a search result set — both paged at 40 and sorted by name — no longer contains the
 * folder the current run just created, and tests start failing while the product works fine.
 *
 * Best-effort by design: teardown must not turn an already-failing test into a confusing second
 * error, and a folder that is already gone is the outcome we wanted anyway.
 */
export async function deleteFolders(
    request: APIRequestContext,
    siteName: string,
    paths: string[]
): Promise<void> {
    await request.delete(`/api/v1/folder/${siteName}`, {
        data: paths,
        headers: authHeaders()
    });
}

/**
 * Creates folders under a given site.
 *
 * No cache flush follows, on purpose. The server already evicts what a create or a delete changes
 * (the folder cache holds single folders, and folder listings are read from the database), while a
 * flush of any cache region also wipes the whole permission reference table, which a folder delete
 * running on the other worker can deadlock against and fail.
 */
export async function createFolders(
    request: APIRequestContext,
    siteName: string,
    paths: string[]
): Promise<void> {
    const response = await request.post(
        `/api/v1/folder/createfolders/${siteName}?indexPolicy=WAIT_FOR`,
        { data: paths, headers: authHeaders() }
    );
    expect(response.status()).toBe(200);
}

/**
 * Creates one folder under a site and answers its inode, for a screen that names a folder by inode
 * (`?folder=` on a create link). No cache flush follows, as for {@link createFolders}.
 *
 * @param siteName the site the folder belongs to, e.g. `demo.dotcms.com`
 * @param path the folder path, leading slash included
 * @returns the new folder's inode
 */
export async function createFolder(
    request: APIRequestContext,
    siteName: string,
    path: string
): Promise<string> {
    const response = await request.post(
        `/api/v1/folder/createfolders/${siteName}?indexPolicy=WAIT_FOR`,
        { data: [path], headers: authHeaders() }
    );
    expect(response.status()).toBe(200);
    const { entity } = (await response.json()) as { entity: { inode: string }[] };

    return entity[0].inode;
}

/**
 * Creates one folder that only admits file names matching the given globs.
 *
 * Its own helper because the *filter* is the point: a folder's `fileMasks` is a glob on the file
 * name, checked per folder, and it is the only way to make the server refuse a file for a reason
 * that has nothing to do with its type or its size. `createFolders` cannot express it — that
 * endpoint takes paths and nothing else.
 *
 * @param siteName the site the folder belongs to, e.g. `demo.dotcms.com`
 * @param path the folder path, leading slash included
 * @param fileMasks the globs to admit, e.g. `['*.jpg']`
 */
export async function createFilteredFolder(
    request: APIRequestContext,
    siteName: string,
    path: string,
    fileMasks: string[]
): Promise<void> {
    const response = await request.post('/api/v1/assets/folders', {
        data: {
            assetPath: `//${siteName}${path}`,
            data: {
                // `title` and nothing else about naming: the endpoint rejects an unknown `name`
                // field outright, and derives the folder's name from the path anyway.
                title: path.replace(/^\//, ''),
                fileMasks
            }
        },
        headers: authHeaders()
    });
    expect(response.ok()).toBeTruthy();
}

/**
 * Submits a bulk folder delete, the same request Content Drive's Action Center sends.
 *
 * Answers once the run is queued, not once it has finished: the delete itself happens in a
 * background job.
 *
 * @param siteName the site the folders belong to, e.g. `demo.dotcms.com`
 * @param paths folder paths from the site root, leading slash included
 */
export async function submitFolderDelete(
    request: APIRequestContext,
    siteName: string,
    paths: string[]
): Promise<void> {
    const response = await request.post('/api/v1/assets/folders/_bulkdelete', {
        data: { assetPaths: paths.map((path) => `//${siteName}${path}/`) },
        headers: authHeaders()
    });
    expect(response.status(), await response.text()).toBe(202);
}

/**
 * Submits a bulk folder duplicate, the same request Content Drive sends.
 *
 * Answers once the run is queued, not once it has finished: the copy itself happens in a
 * background job.
 *
 * @param siteName the site the folders belong to, e.g. `demo.dotcms.com`
 * @param paths folder paths from the site root, leading slash included
 */
export async function submitFolderDuplicate(
    request: APIRequestContext,
    siteName: string,
    paths: string[]
): Promise<void> {
    const response = await request.post('/api/v1/assets/folders/_bulkduplicate', {
        data: { assetPaths: paths.map((path) => `//${siteName}${path}/`) },
        headers: authHeaders()
    });
    expect(response.status(), await response.text()).toBe(202);
}
