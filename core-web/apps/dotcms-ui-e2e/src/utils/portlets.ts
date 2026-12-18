/**
 * Centralized portlet URL constants.
 * Usage: Portlet.Content, Portlet.ContentTypes, etc.
 */
export const Portlet = {
    Content: '/dotAdmin/#/c/content',
    ContentTypes: '/dotAdmin/#/content-types-angular',
    ContentDrive: '/dotAdmin/#/content-drive',
    PublishingQueue: '/dotAdmin/#/c/publishing-queue',
    /** The Angular Publishing Queue; its bundles open their asset list in a dialog. */
    PublishingQueueBeta: '/dotAdmin/#/publishing-queue-beta',
    QueryTool: '/dotAdmin/#/query-tool',
    /** The legacy Workflow Tasks portlet; a task opens its detail at `<this>/<taskId>`. */
    WorkflowTasks: '/dotAdmin/#/c/workflow',
    /** The Angular Users list, with the Role and Status chip filters. */
    Users: '/dotAdmin/#/users',
    /** The opt-in Observability portlet; its sections are `<this>/<section>`. */
    ObservabilityBeta: '/dotAdmin/#/observability-beta',
    /** The Angular Configuration portlet: branding, outbound email, locale and security. */
    ConfigurationBeta: '/dotAdmin/#/configuration-beta'
} as const;
