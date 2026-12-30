package com.dotcms.rest.api.v1.page;

import com.dotcms.annotations.Nullable;
import com.dotcms.exception.ExceptionUtil;
import com.dotcms.rest.exception.BadRequestException;
import com.dotmarketing.portlets.templates.design.bean.ContainerUUID;
import com.dotmarketing.portlets.templates.design.bean.TemplateLayout;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.google.common.collect.ImmutableMap;
import io.swagger.v3.oas.annotations.media.Schema;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Represents the layout of a Template in dotCMS.
 *
 * <p>All Containers that make up the structure of a Template -- along with its rows and columns --
 * are organized and transformed into an instance of this class.</p>
 *
 * @author Freddy Rodriguez
 * @since Nov 22nd, 2017
 */
@JsonDeserialize(builder = PageForm.Builder.class)
@Schema(description = "Layout payload used to create or update the anonymous Template backing a page. "
        + "Wrap this object under a top-level 'PageForm' property in the request body. "
        + "'layout' is required; omitting 'title' creates an anonymous (page-scoped) template.")
class PageForm {

    @Schema(description = "Theme folder identifier (not a path) supplying the template's CSS/JS and VTL fragments. "
            + "Resolve from a path via GET /api/v1/folder/sitename/{site}/uri/{uri}.")
    private final String themeId;

    @Schema(description = "Title for the resulting template. Omit to create an anonymous, page-scoped template "
            + "(a generated name is assigned automatically).")
    private final String title;

    @Schema(description = "Identifier of the site (host) the template belongs to. Sent as the JSON property "
            + "'hostId'. Defaults to the site resolved from the current HTTP request context when omitted.")
    private final String siteId;

    @Schema(description = "Required. The row/column/container structure of the layout: a 'body' of rows, each row "
            + "holding columns, each column holding containers referenced by identifier + uuid, plus optional "
            + "'header', 'footer', and 'sidebar'.", requiredMode = Schema.RequiredMode.REQUIRED)
    private final TemplateLayout layout;

    @Schema(description = "What the change applies to: PAGE for this page only, TEMPLATE for every page that uses the "
            + "page's template. TEMPLATE keeps the template's title and publishes it. Without it the change applies to "
            + "this page only, but a variant that still shares the page's own layout changes that layout too.")
    private final LayoutScope scope;

    @Schema(description = "Inode of the template version that was loaded. Required when 'scope' is TEMPLATE: the save is "
            + "refused if the template changed since.")
    private final String templateInode;


    /**
     * Creates the form.
     *
     * @param themeId       identifier of the theme
     * @param title         title of the template, or null for a layout that belongs to one page
     * @param siteId        identifier of the site
     * @param layout        the {@link TemplateLayout} to save
     * @param scope         what the change applies to, or null when the request does not say
     * @param templateInode inode of the template version that was loaded, needed to change every page
     */
    public PageForm(final String themeId, final String title, final String siteId, final TemplateLayout layout,
            final LayoutScope scope, final String templateInode) {

        this.themeId = themeId;
        this.title = title;
        this.siteId = siteId;
        this.layout = layout;
        this.scope = scope;
        this.templateInode = templateInode;
    }


    /**
     *
     * @return Layout's theme id
     */
    public String getThemeId() {
        return themeId;
    }

    /**
     *
     * @return Layout's title
     */
    public String getTitle() {
        return title != null ? title : Template.ANONYMOUS_PREFIX + System.currentTimeMillis();
    }

    /**
     *
     * @return Layout's site
     */
    public String getSiteId() {
        return siteId;
    }

    public boolean isAnonymousLayout() {
        return !UtilMethods.isSet(this.title);
    }

    /**
     *
     * @return TemplateLayout linked with the Template
     */
    public TemplateLayout getLayout() {
        return layout;
    }

    /**
     *
     * @return What the change applies to, or null when the request does not say
     */
    @Nullable
    public LayoutScope getScope() {
        return scope;
    }

    /**
     *
     * @return Inode of the template version that was loaded
     */
    public String getTemplateInode() {
        return templateInode;
    }

    public static final class Builder {

        @JsonProperty
        private String themeId;

        @JsonProperty
        private String title;

        @JsonProperty
        private String hostId;

        @JsonProperty(required = true)
        private TemplateLayout layout;

        @JsonProperty
        private LayoutScope scope;

        @JsonProperty
        private String templateInode;

        @JsonIgnore
        private Map<String, ContainerUUIDChanged> changes;

        @JsonIgnore
        private Map<String, String> newlyContainersUUID;

        public Builder() {
        }

        public Builder themeId(String themeId) {
            this.themeId = themeId;
            return this;
        }

        public Builder title(String title) {
            this.title = title;
            return this;
        }

        public Builder hostId(String hostId) {
            this.hostId = hostId;
            return this;
        }

        public Builder layout(TemplateLayout layout) {
            this.layout = layout;
            return this;
        }

        /** Sets what the change applies to. */
        public Builder scope(final LayoutScope scope) {
            this.scope = scope;
            return this;
        }

        /** Sets the inode of the template version that was loaded. */
        public Builder templateInode(final String templateInode) {
            this.templateInode = templateInode;
            return this;
        }

        /** Creates the form from what was set. */
        PageForm build(){
            return new PageForm(themeId, title, hostId, layout, scope, templateInode);
        }

    }

}
