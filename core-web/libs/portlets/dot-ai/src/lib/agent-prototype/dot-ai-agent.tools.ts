import { tool, type ToolSet } from 'ai';
import { z } from 'zod';

/**
 * The most characters of JSON one tool result may hand back to the model.
 *
 * Every tool result is sent again with each later request of the run, and the inference
 * endpoint refuses a request body over 1 MB. 20 000 characters keeps a full eight-step run of
 * the largest results well under that.
 */
export const DOT_AI_AGENT_TOOL_RESULT_MAX_CHARS = 20_000;

/** How many content types one `listContentTypes` call asks for. */
const CONTENT_TYPES_PER_PAGE = 100;

/** The most contentlets `searchContent` returns, whatever the model asks for. */
const SEARCH_MAX_LIMIT = 20;

/** The shape every dotCMS `ResponseEntityView` wraps its payload in. */
interface EntityResponse<T> {
    entity: T;
}

interface ContentTypeEntity {
    variable?: string;
    name?: string;
    baseType?: string;
    description?: string;
    nEntries?: number;
}

interface ContentletEntity {
    identifier?: string;
    inode?: string;
    title?: string;
    contentType?: string;
    languageId?: number;
    modDate?: string | number;
    url?: string;
    urlMap?: string;
}

interface SearchEntity {
    resultsSize?: number;
    jsonObjectView?: { contentlets?: ContentletEntity[] };
}

interface SiteEntity {
    identifier?: string;
    hostname?: string;
    aliases?: string;
    archived?: boolean;
    live?: boolean;
}

/**
 * Calls a dotCMS endpoint on the same origin. The browser attaches the session cookie, so no
 * credential is read or sent by this code. A non-2xx answer throws, which the agent loop turns
 * into a tool error the model can read and recover from.
 */
async function getEntity<T>(url: string, init: RequestInit = {}): Promise<T> {
    const response = await fetch(url, {
        ...init,
        credentials: 'same-origin',
        headers: { Accept: 'application/json', ...(init.headers ?? {}) }
    });

    if (!response.ok) {
        throw new Error(`${init.method ?? 'GET'} ${url} failed with HTTP ${response.status}`);
    }

    const body = (await response.json()) as EntityResponse<T>;

    return body.entity;
}

/**
 * Keeps a tool result under {@link DOT_AI_AGENT_TOOL_RESULT_MAX_CHARS} once serialized. An
 * oversized result is replaced by a truncated JSON preview and a flag, so the model knows it
 * did not see everything instead of reading a silently shortened list as complete.
 */
export function capToolResult<T>(value: T): T | { truncated: true; preview: string } {
    const json = JSON.stringify(value);

    if (json.length <= DOT_AI_AGENT_TOOL_RESULT_MAX_CHARS) {
        return value;
    }

    return { truncated: true, preview: json.slice(0, DOT_AI_AGENT_TOOL_RESULT_MAX_CHARS) };
}

/**
 * The agent prototype's tools. All three are read-only on purpose: a prototype agent must not
 * be able to write, publish or delete anything.
 *
 * - `listContentTypes` reads `GET /api/v1/contenttype`.
 * - `searchContent` reads `POST /api/content/_search` (the Lucene search the Query Tool uses).
 * - `getCurrentSite` reads `GET /api/v1/site/currentSite`.
 *
 * Each result is trimmed to the fields a model needs to answer a question, then capped by
 * {@link capToolResult}.
 */
export function createDotAiAgentTools(): ToolSet {
    return {
        listContentTypes: tool({
            description:
                'List the content types defined in dotCMS. Returns each type’s variable name ' +
                '(used in search queries as contentType), display name, base type, description ' +
                'and number of entries.',
            inputSchema: z.object({
                filter: z
                    .string()
                    .optional()
                    .describe('Optional text to match against content type names')
            }),
            // `options` is not destructured: this lib compiles without `strict`, and a
            // destructured second parameter defeats tool()'s input type inference there.
            execute: async ({ filter }, options) => {
                const params = new URLSearchParams({ per_page: String(CONTENT_TYPES_PER_PAGE) });

                if (filter) {
                    params.set('filter', filter);
                }

                const types = await getEntity<ContentTypeEntity[]>(
                    `/api/v1/contenttype?${params}`,
                    { signal: options.abortSignal }
                );

                return capToolResult(
                    (types ?? []).map(({ variable, name, baseType, description, nEntries }) => ({
                        variable,
                        name,
                        baseType,
                        description,
                        nEntries
                    }))
                );
            }
        }),
        searchContent: tool({
            description:
                'Search dotCMS content with a Lucene query, for example ' +
                '"+contentType:Blog +title:*dotcms*" or "+baseType:5". Returns the total match ' +
                'count and up to `limit` contentlets with their identifier, title, content type, ' +
                'language and modification date.',
            inputSchema: z.object({
                query: z.string().describe('Lucene query'),
                limit: z
                    .number()
                    .int()
                    .min(1)
                    .max(SEARCH_MAX_LIMIT)
                    .optional()
                    .describe(`How many results to return, 1 to ${SEARCH_MAX_LIMIT}`)
            }),
            execute: async ({ query, limit }, options) => {
                const result = await getEntity<SearchEntity>('/api/content/_search', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({
                        query,
                        limit: Math.min(limit ?? 10, SEARCH_MAX_LIMIT),
                        offset: 0,
                        sort: 'modDate desc'
                    }),
                    signal: options.abortSignal
                });

                return capToolResult({
                    total: result?.resultsSize ?? 0,
                    contentlets: (result?.jsonObjectView?.contentlets ?? []).map(
                        ({
                            identifier,
                            inode,
                            title,
                            contentType,
                            languageId,
                            modDate,
                            url,
                            urlMap
                        }) => ({
                            identifier,
                            inode,
                            title,
                            contentType,
                            languageId,
                            modDate,
                            url: urlMap ?? url
                        })
                    )
                });
            }
        }),
        getCurrentSite: tool({
            description:
                'Get the site currently selected in dotCMS: its identifier, host name and aliases.',
            inputSchema: z.object({}),
            execute: async (_input, options) => {
                const site = await getEntity<SiteEntity>('/api/v1/site/currentSite', {
                    signal: options.abortSignal
                });

                return capToolResult({
                    identifier: site?.identifier,
                    hostname: site?.hostname,
                    aliases: site?.aliases,
                    archived: site?.archived,
                    live: site?.live
                });
            }
        })
    };
}
