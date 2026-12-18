package com.dotmarketing.util;

/**
 * The product's portlet id registry: every portlet id the product declares as its own. A tool
 * declared here is a product tool even when it is stored in the database the way an admin-made
 * custom content tool is (see {@link #LANGUAGE_VARIABLES}). The id is derived from the constant
 * name in lower case with underscores turned into dashes, unless given explicitly.
 */
public enum PortletID {

    CALENDAR,
    CATEGORIES,
    CONFIGURATION, 
    CONFIGURATION_BETA("configuration-beta"),
    CONTAINERS,
    CONTENT,
    CONTENT_TYPES,
    DASHBOARD,
    DIRECTOR,
    DYNAMIC_PLUGINS,
    PLUGINS,
    ES_SEARCH,
    EVENTS,
    EVENTS_APPROVAL,
    /** The Experiments tool; also gates the Variants REST resource that serves it. */
    EXPERIMENTS,
    FOLDERS,
    FORMS, 
    JOBS,
    LEGACY_PAGE_VIEWS,
    LINKS,
    LINK_CHECKER,
    MAINTENANCE,
    MY_ACCOUNT,
    PERSONAS,
    PUBLISHING_QUEUE,
    /**
     * The Angular Publishing Queue portlet while it ships as a beta. When it is promoted, update the
     * portlets accepted by {@code PublishingResource}.
     */
    PUBLISHING_QUEUE_BETA("publishing-queue-beta"),
    PUBLISHING_QUEUE_LEGACY("publishing-queue-legacy"),
    QUERY_TOOL,
    TAGS,
    TEMPLATES,
    TIME_MACHINE,
    REPORTS,
    RULES,
    /** The Angular Roles portlet. */
    ROLES,
    SITES,
    SITE_BROWSER,
    SITE_SEARCH,
    /** The Angular Users portlet. */
    USERS,
    VANITY_URLS,
    WEB_EVENT_REGISTRATIONS,
    WEB_FORMS,
    WORKFLOW,
    WORKFLOW_SCHEMES,
    LOCALES,
    ANALYTICS_DASHBOARD,
    USAGE,
    VELOCITY_PLAYGROUND("velocity_playground"),
    DOT_AUTH("dotAuth"),
    DOT_CDN("dotCDN"),
    /** The Tools portlet, which owns the navigation sections and the tools inside them. */
    TOOLS,
    /**
     * Beta-period alias for the Network portlet. The cluster nodes endpoint accepts it alongside
     * {@link #CONFIGURATION} while the Angular Network portlet ships opt-in as {@code network-beta}.
     * Remove when the Network portlet is promoted (#37875).
     */
    NETWORK_BETA("network-beta"),
    /**
     * The Observability portlet, shipped as an opt-in Beta under {@code observability-beta}: it is declared in
     * {@code portlet.xml} but added to no default layout, so an administrator places it in a layout to use it.
     */
    OBSERVABILITY_BETA("observability-beta"),
    /**
     * Language Variables ships with the product but is created as a database row by
     * {@code Task241016AddCustomLanguageVariablesPortletToLayout}, in the same shape as an
     * admin-made custom content tool. Declaring it here keeps it a product tool: it is never
     * flagged custom and cannot be removed through the custom-tool delete.
     */
    LANGUAGE_VARIABLES("c_Language-Variables");

    private final String url;

    private PortletID(){
        url = this.name().toLowerCase().replace("_", "-");
    }

    private PortletID(String url){
        this.url = url;
    }

    @Override
    public String toString() {
        return url;
    }

}
