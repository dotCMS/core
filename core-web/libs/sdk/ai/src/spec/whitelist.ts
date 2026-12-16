import { isWhitelistedPath } from './transform';

import type { RequestPolicy } from '../adapter/request-engine';

/**
 * A request policy that lets through exactly the paths the filtered spec keeps: equal to or
 * under one of `ALLOWED_PREFIXES`, by whole segment, and matching none of `EXCLUDED_PATTERNS`. Give it to
 * `executeTool(connection, { allow: whitelistPolicy })` so the model's code can only reach
 * what `search` showed it.
 *
 * Path only, for every method, because the exclusions are written per path. One difference
 * from the spec remains: the spec also drops operations marked deprecated, which a path rule
 * cannot see, so a deprecated method on a whitelisted path is callable but not documented.
 *
 * It refuses by throwing, so the model reads why (the request core turns the message into a
 * `PolicyError`) instead of a bare "rejected by policy".
 */
export const whitelistPolicy: RequestPolicy = ({ method, path }) => {
    if (isWhitelistedPath(path)) {
        return true;
    }

    throw new Error(
        `${method} ${path} is outside the endpoints this agent may call: only the endpoints ` +
            `the search tool's spec lists are allowed. Use search to find one that does the job.`
    );
};
