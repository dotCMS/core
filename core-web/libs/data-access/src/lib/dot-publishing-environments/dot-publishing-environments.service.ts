import { Observable } from 'rxjs';

import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

import { map } from 'rxjs/operators';

import {
    DotCMSResponse,
    DotEndpointStatus,
    DotEndpointValues,
    DotEnvironmentValues,
    DotIntegrityActionResult,
    DotIntegrityConflicts,
    DotIntegrityFixSide,
    DotIntegrityProcessStatus,
    DotIntegrityType,
    DotPublishingEnvironmentsListing,
    DotRemoteTokenRequest,
    DotRole,
    DotSavedEndpoint,
    DotSavedEntityId,
    DotWhoCanSend,
    DotWhoCanSendType
} from '@dotcms/dotcms-models';

/**
 * The suffix `GET /api/v1/roles/_search` adds to a user's name, such as " (User)", in the
 * server's language. Only the last parenthesised part, so a name with parentheses of its own keeps them.
 */
const SEARCHED_USER_SUFFIX = /\s\([^()]*\)$/;

import { DOT_KEEP_SESSION_ON_UNAUTHORIZED } from '../dot-http-context/dot-http-context.tokens';

const ENVIRONMENTS_URL = '/api/environment';
const ENDPOINTS_URL = '/api/v1/environments/endpoints';

/**
 * The warnings an endpoint was saved with: the text of each entry in the response's `messages`.
 * The server sends each one as `{ message }`.
 */
function warningsOf(response: DotCMSResponse<unknown>): string[] {
    const messages = (response.messages ?? []) as unknown[];

    return messages
        .map((entry) =>
            typeof entry === 'string' ? entry : (entry as { message?: string })?.message
        )
        .filter((message): message is string => !!message);
}
const SECONDS_PER_DAY = 24 * 60 * 60;
const INTEGRITY_URL = '/api/integrity';

/**
 * For a request that reaches the receiving server: a 401 there means a wrong password or a token
 * the receiver refuses, not that this session ended, so it must not sign the user out.
 */
const RECEIVER_REQUEST = { context: new HttpContext().set(DOT_KEEP_SESSION_ON_UNAUTHORIZED, true) };

/** The kinds of conflict an integrity check reports, as the results name them. */
const INTEGRITY_TYPES: DotIntegrityType[] = Object.values(DotIntegrityType);

/**
 * Server calls for the Publishing Environments dialog of the Publishing Queue: the management
 * listing, environment and endpoint writes, endpoint status, Get Token, integrity checks and push
 * history.
 */
@Injectable({ providedIn: 'root' })
export class DotPublishingEnvironmentsService {
    readonly #http = inject(HttpClient);

    /**
     * Every environment, for the people who manage them, with who can send to each and its
     * endpoints (without keys), and whether the user may use Get Token.
     *
     * @returns the listing
     */
    getEnvironments(): Observable<DotPublishingEnvironmentsListing> {
        return this.#http
            .get<DotCMSResponse<DotPublishingEnvironmentsListing>>('/api/v1/environments')
            .pipe(map((response) => response.entity));
    }

    /**
     * Whether this server can push to one endpoint of a saved environment. Asked once per endpoint,
     * so a slow receiver delays only its own answer. The server reuses a result for a short while,
     * so asking again soon is cheap.
     *
     * @param environmentId the environment id
     * @param endpointId    the endpoint id
     * @returns the endpoint's status
     */
    getEndpointStatus(environmentId: string, endpointId: string): Observable<DotEndpointStatus> {
        return this.#http
            .get<
                DotCMSResponse<DotEndpointStatus>
            >(`/api/v1/environments/${environmentId}/endpoints/${endpointId}/_status`)
            .pipe(map((response) => response.entity));
    }

    /**
     * Creates an environment.
     *
     * @param values name, push mode and who can send
     * @returns the new environment's id
     */
    createEnvironment(values: DotEnvironmentValues): Observable<DotSavedEntityId> {
        return this.#http
            .post<DotCMSResponse<DotSavedEntityId>>(ENVIRONMENTS_URL, toEnvironmentBody(values))
            .pipe(map((response) => ({ id: response.entity.id })));
    }

    /**
     * Updates an environment; who can send is replaced with the given list.
     *
     * @param id     the environment id
     * @param values name, push mode and who can send
     * @returns the environment's id
     */
    updateEnvironment(id: string, values: DotEnvironmentValues): Observable<DotSavedEntityId> {
        return this.#http
            .put<
                DotCMSResponse<DotSavedEntityId>
            >(`${ENVIRONMENTS_URL}/${encodeURIComponent(id)}`, toEnvironmentBody(values))
            .pipe(map(() => ({ id })));
    }

    /**
     * Deletes an environment and its endpoints.
     *
     * @param id the environment id
     * @returns `true` when deleted
     */
    deleteEnvironment(id: string): Observable<boolean> {
        return this.#http
            .delete<DotCMSResponse<boolean>>(`${ENVIRONMENTS_URL}/${encodeURIComponent(id)}`)
            .pipe(map(() => true));
    }

    /**
     * Creates an endpoint this server sends to.
     *
     * @param environmentId the environment it belongs to
     * @param values        the endpoint's values
     * @returns the new endpoint's id and the warnings it was saved with
     */
    createEndpoint(environmentId: string, values: DotEndpointValues): Observable<DotSavedEndpoint> {
        return this.#http
            .post<
                DotCMSResponse<DotSavedEntityId>
            >(ENDPOINTS_URL, toEndpointBody(environmentId, values))
            .pipe(map((response) => ({ id: response.entity.id, warnings: warningsOf(response) })));
    }

    /**
     * Updates an endpoint. A `null` token keeps the stored key (FR-022).
     *
     * @param id            the endpoint id
     * @param environmentId the environment it belongs to
     * @param values        the endpoint's values
     * @returns the endpoint's id and the warnings it was saved with
     */
    updateEndpoint(
        id: string,
        environmentId: string,
        values: DotEndpointValues
    ): Observable<DotSavedEndpoint> {
        return this.#http
            .put<
                DotCMSResponse<DotSavedEntityId>
            >(`${ENDPOINTS_URL}/${encodeURIComponent(id)}`, toEndpointBody(environmentId, values))
            .pipe(map((response) => ({ id, warnings: warningsOf(response) })));
    }

    /**
     * Deletes an endpoint.
     *
     * @param id the endpoint id
     * @returns `true` when deleted
     */
    deleteEndpoint(id: string): Observable<boolean> {
        return this.#http
            .delete<DotCMSResponse<boolean>>(`${ENDPOINTS_URL}/${encodeURIComponent(id)}`)
            .pipe(map(() => true));
    }

    /**
     * Searches the users and roles that can be allowed to send to an environment, the same set the
     * legacy picker offers.
     *
     * @param term text the name must contain
     * @returns matching users and roles
     */
    searchWhoCanSend(term: string): Observable<DotWhoCanSend[]> {
        const params = new HttpParams()
            .set('searchName', term)
            .set('start', 0)
            .set('count', 20)
            .set('includeUserRoles', true);

        return this.#http.get<DotCMSResponse<DotRole[]>>('/api/v1/roles/_search', { params }).pipe(
            map((response) =>
                (response.entity ?? []).map((role) => ({
                    id: role.id,
                    // A user is named as GET /api/v1/environments names it, so the form and the
                    // environment's summary agree.
                    name: role.user ? role.name.replace(SEARCHED_USER_SUFFIX, '') : role.name,
                    type: role.user ? DotWhoCanSendType.USER : DotWhoCanSendType.ROLE
                }))
            )
        );
    }

    /**
     * Asks a receiving server for an authorization token, through this server (Get Token). Only a
     * CMS Admin may, on a server where requesting tokens from receivers is turned on. The password
     * is sent as UTF-8 in Base64, as the server decodes it, and is neither stored nor logged by it.
     *
     * @param request the receiving server, the login on it and how long the token lasts
     * @returns the issued token
     */
    requestRemoteToken(request: DotRemoteTokenRequest): Observable<string> {
        return this.#http
            .put<DotCMSResponse<{ jwt: string }>>(
                '/api/v1/apitoken/remote',
                {
                    token: {
                        expirationSeconds: request.expirationDays * SECONDS_PER_DAY,
                        network: '0.0.0.0/0',
                        claims: { label: 'Push Publishing' }
                    },
                    remote: {
                        host: request.host,
                        port: Number(request.port),
                        protocol: request.protocol
                    },
                    auth: { login: request.login, password: toUtf8Base64(request.password) }
                },
                RECEIVER_REQUEST
            )
            .pipe(map((response) => response.entity.jwt));
    }

    /**
     * Deletes an environment's push history, so the next push resends everything (FR-031).
     *
     * @param environmentId the environment
     * @returns whether the server deleted it
     */
    deletePushHistory(environmentId: string): Observable<boolean> {
        return this.#http
            .get(
                `/api/bundle/deleteenvironmentpushhistory/environmentid/${encodeURIComponent(environmentId)}`,
                { responseType: 'text' }
            )
            .pipe(map((answer) => answer.trim() === 'true'));
    }

    /**
     * Starts an integrity check against an endpoint (FR-033).
     *
     * @param endpointId the endpoint
     * @returns whether it started, and the server's message
     */
    checkIntegrity(endpointId: string): Observable<DotIntegrityActionResult> {
        return this.#http.get<DotIntegrityActionResult>(
            `${INTEGRITY_URL}/checkintegrity/endpoint/${encodeURIComponent(endpointId)}`,
            RECEIVER_REQUEST
        );
    }

    /**
     * Where an integrity check against an endpoint stands. The server keeps it in the session, so
     * only checks started in the same login are found.
     *
     * @param endpointId the endpoint
     * @returns its status and the server's message
     */
    integrityStatus(
        endpointId: string
    ): Observable<{ status: DotIntegrityProcessStatus; message: string }> {
        return this.#http
            .get<{
                status: DotIntegrityProcessStatus;
                message: string;
            }>(
                `${INTEGRITY_URL}/checkIntegrityProcessStatus/endPoint/${encodeURIComponent(endpointId)}`
            )
            .pipe(map(({ status, message }) => ({ status, message })));
    }

    /**
     * The conflicts a finished integrity check found, by kind; kinds without conflicts are left out.
     *
     * @param endpointId the endpoint
     * @returns the conflicts
     */
    integrityResult(
        endpointId: string
    ): Observable<Partial<Record<DotIntegrityType, DotIntegrityConflicts>>> {
        return this.#http
            .get<
                Record<string, unknown>
            >(`${INTEGRITY_URL}/getIntegrityResult/endPoint/${encodeURIComponent(endpointId)}`)
            .pipe(
                map((body) => {
                    const results: Partial<Record<DotIntegrityType, DotIntegrityConflicts>> = {};
                    for (const type of INTEGRITY_TYPES) {
                        const table = (body[type] as DotIntegrityConflicts[] | undefined)?.[0];
                        if (table && table.values.length > 0) {
                            results[type] = table;
                        }
                    }

                    return results;
                })
            );
    }

    /**
     * Fixes one kind of conflict on this server or on the receiving one (FR-034).
     *
     * @param endpointId the endpoint
     * @param type       the kind of conflict
     * @param side       where to fix it
     * @returns whether it worked, and the server's message
     */
    fixConflicts(
        endpointId: string,
        type: DotIntegrityType,
        side: DotIntegrityFixSide
    ): Observable<DotIntegrityActionResult> {
        return this.#http.get<DotIntegrityActionResult>(
            `${INTEGRITY_URL}/fixconflicts/endPoint/${encodeURIComponent(endpointId)}/type/${type}/whereToFix/${side}`,
            RECEIVER_REQUEST
        );
    }

    /**
     * Discards one kind of conflict (FR-034). Unlike a fix, the server answers with an empty body:
     * a success carries no result, and a failure comes back as an HTTP error.
     *
     * @param endpointId the endpoint
     * @param type       the kind of conflict
     * @returns completes once the conflicts are discarded
     */
    discardConflicts(endpointId: string, type: DotIntegrityType): Observable<void> {
        return this.#http
            .get<unknown>(
                `${INTEGRITY_URL}/discardconflicts/endPoint/${encodeURIComponent(endpointId)}/type/${type}`
            )
            .pipe(map(() => undefined));
    }
}

/**
 * The body of an environment create or update; who can send goes by role id.
 *
 * @param values the form values
 * @returns the request body
 */
function toEnvironmentBody(values: DotEnvironmentValues) {
    return {
        name: values.name,
        pushMode: values.pushMode,
        whoCanSend: values.whoCanSend.map((who) => who.id)
    };
}

/**
 * The body of an endpoint create or update. Static types keep their properties in the same field
 * as the token, as the legacy form does.
 *
 * @param environmentId the environment it belongs to
 * @param values        the form values
 * @returns the request body
 */
function toEndpointBody(environmentId: string, values: DotEndpointValues) {
    return {
        name: values.name,
        protocol: values.protocol,
        address: values.address,
        port: values.port,
        authorizationToken: values.properties ?? values.token,
        enabled: values.enabled,
        sending: false,
        environmentId
    };
}

/**
 * Base64 of a string's UTF-8 bytes, which is how the server decodes the password. `btoa` alone
 * reads the string as Latin-1: it sends another password for ñ or á and throws past U+00FF.
 *
 * @param value the text to encode
 * @returns its UTF-8 bytes in Base64
 */
function toUtf8Base64(value: string): string {
    const bytes = new TextEncoder().encode(value);
    let binary = '';
    bytes.forEach((byte) => (binary += String.fromCharCode(byte)));

    return btoa(binary);
}
