/**
 * Audit stream answers in the shape of `contracts/observability-api.md`, for mocking
 * `GET /api/v1/observability/audit` in the observability specs.
 */

const NODE = { serverId: 'a1b2c3d4', name: 'dotcms-node-1' };

/** Before the audit stream is part of the release. */
export function notInThisVersionResponse() {
    return {
        node: NODE,
        generatedAt: new Date().toISOString(),
        availability: 'NOT_IN_THIS_VERSION',
        written: null,
        dropped: null,
        failed: null,
        since: null
    };
}

/** The stream is on and three events failed to be written, so the section draws attention. */
export function attentionResponse() {
    return {
        node: NODE,
        generatedAt: new Date().toISOString(),
        availability: 'AVAILABLE',
        written: 18342,
        dropped: 0,
        failed: 3,
        since: new Date(Date.now() - 6 * 60 * 60 * 1000).toISOString()
    };
}

/** The stream is switched off on the node. */
export function switchedOffResponse() {
    return { ...attentionResponse(), availability: 'SWITCHED_OFF', written: 0, failed: 0 };
}

/** The stream is on and has written nothing yet. */
export function emptyAuditResponse() {
    return { ...attentionResponse(), written: 0, failed: 0 };
}
