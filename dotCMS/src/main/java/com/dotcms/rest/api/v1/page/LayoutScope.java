package com.dotcms.rest.api.v1.page;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What a layout change applies to.
 */
@Schema(description = "What a layout change applies to: PAGE for this page only, TEMPLATE for every page that uses "
        + "the page's template.")
public enum LayoutScope {

    /** The page gets a layout of its own, and stops following the shared template. */
    PAGE,

    /** The template itself changes, for every page that uses it, and goes live. */
    TEMPLATE
}
