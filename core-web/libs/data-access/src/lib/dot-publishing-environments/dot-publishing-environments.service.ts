import { Observable } from 'rxjs';

import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

import { map } from 'rxjs/operators';

import {
    DotCMSResponse,
    DotEndpointValues,
    DotEnvironmentValues,
    DotPublishingEnvironmentsListing,
    DotRemoteTokenRequest,
    DotWhoCanSend
} from '@dotcms/dotcms-models';

/** A role as `GET /api/v1/roles/_search` returns it. */
interface DotSearchedRole {
    id: string;
    name: string;
    roleKey: string;
    user: boolean;
}

const ENVIRONMENTS_URL = '/api/environment';
const ENDPOINTS_URL = '/api/v1/environments/endpoints';
const SECONDS_PER_DAY = 24 * 60 * 60;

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
     * Creates an environment.
     *
     * @param values name, push mode and who can send
     * @returns the new environment's id
     */
    createEnvironment(values: DotEnvironmentValues): Observable<{ id: string }> {
        return this.#http
            .post<DotCMSResponse<{ id: string }>>(ENVIRONMENTS_URL, toEnvironmentBody(values))
            .pipe(map((response) => ({ id: response.entity.id })));
    }

    /**
     * Updates an environment; who can send is replaced with the given list.
     *
     * @param id     the environment id
     * @param values name, push mode and who can send
     * @returns the environment's id
     */
    updateEnvironment(id: string, values: DotEnvironmentValues): Observable<{ id: string }> {
        return this.#http
            .put<
                DotCMSResponse<{ id: string }>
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
     * @returns the new endpoint's id
     */
    createEndpoint(environmentId: string, values: DotEndpointValues): Observable<{ id: string }> {
        return this.#http
            .post<
                DotCMSResponse<{ id: string }>
            >(ENDPOINTS_URL, toEndpointBody(environmentId, values))
            .pipe(map((response) => ({ id: response.entity.id })));
    }

    /**
     * Updates an endpoint. A `null` token keeps the stored key (FR-022).
     *
     * @param id            the endpoint id
     * @param environmentId the environment it belongs to
     * @param values        the endpoint's values
     * @returns the endpoint's id
     */
    updateEndpoint(
        id: string,
        environmentId: string,
        values: DotEndpointValues
    ): Observable<{ id: string }> {
        return this.#http
            .put<
                DotCMSResponse<{ id: string }>
            >(`${ENDPOINTS_URL}/${encodeURIComponent(id)}`, toEndpointBody(environmentId, values))
            .pipe(map(() => ({ id })));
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

        return this.#http
            .get<DotCMSResponse<DotSearchedRole[]>>('/api/v1/roles/_search', { params })
            .pipe(
                map((response) =>
                    (response.entity ?? []).map((role) => ({
                        id: role.id,
                        name: role.name,
                        type: role.user ? ('USER' as const) : ('ROLE' as const)
                    }))
                )
            );
    }

    /**
     * Asks a receiving server for an authorization token, through this server (Get Token). Only a
     * CMS Admin may, on a server where requesting tokens from receivers is turned on. The password
     * is sent Base64-encoded, as the server expects, and is neither stored nor logged by it.
     *
     * @param request the receiving server, the login on it and how long the token lasts
     * @returns the issued token
     */
    requestRemoteToken(request: DotRemoteTokenRequest): Observable<string> {
        return this.#http
            .put<DotCMSResponse<{ jwt: string }>>('/api/v1/apitoken/remote', {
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
                auth: { login: request.login, password: btoa(request.password) }
            })
            .pipe(map((response) => response.entity.jwt));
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
