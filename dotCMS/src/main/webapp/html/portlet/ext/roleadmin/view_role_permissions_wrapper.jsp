<%--
    Wrapper JSP that renders ONLY the Roles Admin permissions widget so it
    can be embedded inside the Angular Roles and Tools portlet
    (`dot-role-permissions-iframe`).

    Scope note (interim, tracked in the Roles migration epic #36909):
    the Angular Roles portlet embeds this page via `<iframe>` while the
    Angular re-implementation of the permissions matrix is scoped. The
    file reuses the existing Dojo JS (`view_role_permissions_js_inc.jsp`)
    and markup (`rolePermissionsWrapper` div) so the eventual swap-to-Angular
    is a drop-in — no new UI logic ships here. It loads the permissions JS
    on its own, the same way `useradmin/view_users_permissions_wrapper.jsp` does.

    Query params:
      - roleId (required in practice): the role whose permissions to render.
        Omitting it leaves the widget in its idle state; the wrapper does
        NOT redirect or error so the JSP is safe to hit standalone (useful
        when debugging JSP-level errors independent of Angular).
--%>
<%@ page import="com.dotmarketing.util.UtilMethods" %>
<%@ page import="java.util.regex.Pattern" %>
<%!
    /*
     * Strict UUID guard for the reflected `roleId` param. The JSP is
     * reachable directly (not just via the Angular wrapper) and the
     * legacy `UtilMethods.escapeSingleQuotes` misleadingly UNESCAPES
     * single quotes rather than escaping them, so reflecting the raw
     * param into an inline `<script>` string would be a real XSS
     * vector. If the value is not a well-formed UUID we skip the JS
     * emission entirely — the JSP renders its idle state (same as
     * when the param is omitted).
     */
    private static final Pattern ROLE_ID_UUID = Pattern.compile(
            "[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}");
%>
<%--
    This page is hit as a plain HTTP request from an iframe, with no portlet
    container context, so it includes `/html/common/init.jsp` directly (same
    pattern as `/html/portlet/ext/categories/permissions.jsp` and
    `/html/portlet/ext/folders/permissions.jsp`).
--%>
<%@ include file="/html/common/init.jsp" %>
<%@ include file="/html/common/top_inc.jsp" %>
<%@ include file="/html/common/messages_inc.jsp" %>

<%
    final String rawRoleId = request.getParameter("roleId");
    final String roleId = (rawRoleId != null && ROLE_ID_UUID.matcher(rawRoleId).matches())
            ? rawRoleId
            : null;
%>

<%-- RoleAjax is loaded by top_inc.jsp. --%>
<%@ include file="/html/portlet/ext/roleadmin/view_role_permissions_js_inc.jsp" %>

<script type="text/javascript">
    // The permissions include does not declare its own dojo.require calls,
    // so declare them here or the page loads blank.
    dojo.require("dijit.Dialog");
    dojo.require("dijit.ProgressBar");
    dojo.require("dijit.Tooltip");
    dojo.require("dijit.form.Button");
    dojo.require("dijit.form.CheckBox");
    dojo.require("dijit.layout.AccordionContainer");
    dojo.require("dijit.layout.ContentPane");
    dojo.require("dotcms.dijit.form.HostFolderFilteringSelect");

    // view_role_permissions_js_inc.jsp expects a `norm()` helper in scope.
    function norm(value) {
        return dojo.isArray(value) ? value[0] : value;
    }
</script>

<%--
    `view_roles.css` styles the permissions heading and host selector. The
    accordion title height comes from the
    `.permission__list .dijitAccordionTitle{height:auto}` rule in `dotcms.css`
    (pulled in by `top_inc.jsp`).
--%>
<style type="text/css">
    <%@ include file="/html/portlet/ext/roleadmin/view_roles.css" %>

    /* Iframe presentation tweaks.
       Goal: the accordion fills the full iframe viewport instead of the
       hard-coded 400px that `view_role_permissions_js_inc.jsp` sets
       inline on `#permissionsAccordionContainer`. Chain height:100%
       from html → body → wrapper → accordion, and beat the inline
       height:400px with `!important`. */
    html, body { height: 100%; margin: 0; padding: 0; background: #fff; }
    body { padding: 8px; box-sizing: border-box; }
    #rolePermissionsWrapper {
        padding: 0;
        height: 100%;
        display: flex;
        flex-direction: column;
    }
    #permissionsAccordionContainer {
        flex: 1 1 auto;
        height: auto !important;
        min-height: 0;
    }
</style>

<%-- Renders the `rolePermissionsWrapper` div + `permissionsAccordionContainer`
     placeholder that the permissions JS binds to. --%>
<%@ include file="/html/portlet/ext/roleadmin/view_role_permissions_inc.jsp" %>

<script type="text/javascript">
    // Kick off the permissions load once Dojo + DWR are ready. When the
    // parent Angular tab swaps the selected role, it changes the iframe
    // `src` (roleId query param) which reloads the whole page — that is
    // fine at this level; no incremental state is preserved intentionally
    // so the JSP stays a thin, replaceable wrapper.
    dojo.addOnLoad(function () {
        // Show DWR failures on the page instead of only in the console, as the Roles screen did
        // before this page stopped loading its script. This runs after top_inc.jsp's handler, so
        // it replaces it.
        dwr.engine.setErrorHandler(function (message, error) {
            console.log('Error ', message, error);
            showDotCMSErrorMessage("A system error has occurred: " + message);
        });
        <% if (roleId != null) { %>
        // `roleId` is validated against a UUID pattern above, so it's safe
        // to interpolate directly into this inline script.
        loadPermissionsForRole('<%= roleId %>');
        <% } %>
    });
</script>

<%--
    `bottom_inc.jsp` registers `dotMakeBodVisible` on `dojo.addOnLoad` —
    without it the `<body style="visibility:hidden">` set by `top_inc.jsp`
    is never toggled and nothing renders. It also anti-frame-busts
    correctly (only redirects to `/dotAdmin/` when the page is NOT inside
    an iframe, which is exactly our embed scenario).
--%>
<%@ include file="/html/common/bottom_inc.jsp" %>
