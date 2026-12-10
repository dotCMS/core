# Portlets — Angular vs. legacy

dotCMS is retiring its Dojo / Dijit / DWR / Struts-JSP portlets in favour of Angular ones. The plan
puts its effort where the product is going: Angular surfaces get the full coverage walk, legacy
surfaces get the fix and the happy path. SKILL.md §6, *Portlet generation*, holds the rules; this
file is the classification those rules use.

Sources: `dotCMS/src/main/webapp/WEB-INF/portlet.xml` (the portlet's class) and
`core-web/apps/dotcms-ui/src/app/app.routes.ts` (the routes the Angular shell serves natively).
A `PortletController` portlet with an Angular route is **Angular**; a `StrutsPortlet` or `JSPPortlet`
one, which the shell loads inside an iframe through `IframePortletLegacyComponent`, is **legacy**.

## Classify by path, never by portlet name

The diff decides. A portlet name is ambiguous — `content` is both — so look at what was touched:

| Path in the diff | Generation |
|---|---|
| `core-web/libs/portlets/**`, `core-web/libs/edit-content/**`, `core-web/libs/dot-rules/**`, `core-web/apps/dotcms-ui/src/app/portlets/**`, any `*.component.ts` / `*.component.html` under `core-web/` | Angular |
| `dotCMS/src/main/webapp/html/portlet/ext/**`, any `*.jsp`, `dotCMS/src/main/webapp/html/js/dotcms/dijit/**`, a `*Ajax.java` class under `com.dotmarketing.portlets.*.ajax` (DWR) | Legacy |
| Backend only (`com.dotcms.rest.*`, an API, SQL) | Neither — pick the surface a person would use to reach the change. When both an Angular portlet and its legacy counterpart reach it, the Angular one is the surface of the case; the legacy one gets a case only when the issue reproduces there or the diff touched legacy code |

**The `content` portlet is mixed.** Its listing (`html/portlet/ext/contentlet/view_contentlets`,
32 Dojo/DWR files) is legacy. Its editor (`core-web/libs/edit-content`, route `content/:id`, on
when `CONTENT_EDITOR2_ENABLED` is set) is Angular. A diff in one is not a diff in the other.

## Angular portlets — 30

| Portlet id | Name | Lib / route | Replaces | Notes |
|---|---|---|---|---|
| pages | Pages | dot-pages | html-pages | |
| edit-page | Universal Visual Editor (UVE) | `@dotcms/portlets/dot-ema` | legacy page editor | route only; no `portlet.xml` entry |
| content (`content/:id`) | Edit Content | `@dotcms/edit-content` | Dojo content editor | behind `CONTENT_EDITOR2_ENABLED`; the `content` listing stays legacy |
| content-drive | Content Drive | dot-content-drive | site-browser | |
| dot-browser | dotCMS Site Browser | — | site-browser | registered as Angular, no route in `app.routes.ts` — treat as a placeholder (unverified) |
| content-types-angular | Content Types | dot-content-types | content-types (retired 2026-11-03, commit 516498f933) | the only Content Types portlet now |
| containers | Containers | dot-containers | — | |
| templates | Templates | dot-templates | — | |
| forms | Forms | dot-form-builder | — | |
| rules | Rules | `@dotcms/dot-rules` | — | |
| apps | Apps | dot-apps | — | |
| starter | Starter | dot-starter | — | |
| locales | Locales | dot-locales | languages | |
| categories | Categories | dot-categories | categories-legacy (retired 2026-10-30, commit 6689a569c0) | the only Categories portlet now |
| tags | Tags | dot-tags | tags-legacy | |
| experiments | Experiments | dot-experiments | — | opt-in; not in the default menu |
| analytics-search / analytics-dashboard | Analytics | dot-analytics | — | redirect to `/analytics/*` |
| usage | Usage | dot-usage | — | |
| es-search | ES Search | dot-es-search | — | enterprise |
| query-tool | Query Tool | dot-query-tool | — | |
| velocity_playground | Velocity Playground | dot-velocity-playground | velocity_playground-legacy | enterprise |
| dotai | dotAI | dot-ai | dotai-legacy | |
| agents | Agents | dot-agents | — | route only; no `portlet.xml` entry (unverified where it is registered) |
| dotAuth | dotAuth | dot-auth | — | |
| plugins | Plugins | dot-plugins | plugins-legacy | |
| users | Users | dot-users | users-legacy | **GA since 2026-11-10** (#37356): owns the `users` id in every menu; the old screen is opt-in as `users-legacy` |
| roles | Roles | dot-roles | roles-legacy | **GA since 2026-11-10** (#37356): owns the `roles` id; the old screen is opt-in as `roles-legacy` |
| tools | Tools | dot-tools | the Tools tab of the legacy Roles portlet (`roles-legacy`) | **GA since 2026-11-10** (#37356): its own menu entry, inserted after Roles; not a Maintenance replacement |
| publishing-queue-beta | Publishing Queue (beta) | dot-publishing-queue | publishing-queue | **beta pair** — see below |
| configuration-beta | Configuration (beta) | dot-configuration | configuration | **beta pair** |

## Legacy portlets — 26

| Portlet id | Name | View | Angular replacement |
|---|---|---|---|
| content | Content (listing) | `ext/contentlet/view_contentlets` | listing: none; editor: `content/:id` |
| vanity-urls | Vanity URLs | `ext/contentlet/view_contentlets` | — |
| landing-pages | Landing Pages | `ext/contentlet/view_contentlets` | — |
| site-browser | Site Browser | `ext/browser/view_browser` | content-drive |
| html-pages | HTML Pages | `ext/htmlpages/view_htmlpages` | pages |
| links | Links | `ext/links/view_links` | — |
| workflow | Workflow Tasks | `ext/workflows/view_workflow_tasks` | — |
| workflow-schemes | Workflow Schemes | `ext/workflows/schemes/workflow_main.jsp` | — |
| tags-legacy | Tags | `jsp/tag_manager/tag_manager.jsp` | tags |
| languages | Languages | `ext/languages_manager/view_languages_manager` | locales |
| users-legacy | Users (Legacy) | `ext/useradmin/view_users` | users — opt-in, in no menu layout |
| roles-legacy | Roles & Tools (Legacy) | `ext/roleadmin/view_roles.jsp` | roles, and its Tools tab by tools — opt-in, in no menu layout |
| sites | Sites | `ext/hostadmin/view_hosts` | — |
| maintenance | Maintenance | `ext/cmsmaintenance/view_cms_maintenance` | — |
| configuration | Configuration | `ext/cmsconfig/main.jsp` | configuration-beta |
| publishing-queue | Publishing Queue | `ext/contentlet/publishing/view_publish_tool.jsp` | publishing-queue-beta |
| jobs | Jobs / Scheduler | `ext/scheduler/view_schedulers` | — |
| site-search | Site Search | `ext/sitesearch/site_search.jsp` | — |
| time-machine | Time Machine | `ext/timemachine/view.jsp` | — |
| link-checker | Link Checker | `ext/linkchecker/view_broken_links.jsp` | — |
| plugins-legacy | Plugins (OSGi) | `ext/osgi/main.jsp` | plugins |
| calendar | Calendar | `ext/calendar/view_calendar` | — |
| events | Events | `ext/events/view_events` | — |
| dashboard | Dashboard | `ext/dashboard/view_dashboard` | — |
| velocity_playground-legacy | Velocity Playground | `jsp/velocity_playground/render.jsp` | velocity_playground |
| dotai-legacy | dotAI | `jsp/dotai/render.jsp` | dotai |

## Thin JSP wrappers — 3

No Dojo; each only embeds another application. Treat as legacy for ordering, but there is no
Dojo screen to walk: `graphql` (GraphiQL), `api_playground` (Swagger UI), `embedded-dashboard`.

## Beta pairs need two cases

`publishing-queue-beta` and `configuration-beta` are not the default yet: the legacy portlet is
still what a user opens from the menu. A change that touches either side of a pair gets **one case
in the beta** (what the team is building) **and one no-regression case in the legacy default**
(what users see today). Covering only the beta leaves the screen people actually use unverified.
Say which is which in the Test Name — `[beta]` and `[legacy default]`.

## Promoted pairs: Users, Roles, Tools

Since 2026-11-10 (#37356) the Angular portlets own the `users` and `roles` ids in every menu and
`tools` is its own entry, so a user who opens Users or Roles sees Angular. The two-case rule above
**no longer applies** to them: a change there is planned on the Angular portlet, and `users-legacy`
or `roles-legacy` gets a case only by rule 1 — the diff touched legacy code, or the issue reproduces
there. Two things still reach both generations and deserve a glance when the diff touches them:

- The backend gates that accept both ids — `DwrUtil`'s Users and Roles checks,
  `UserAjax.assignUserAccess`, `PortletAPIImpl.hasUserAdminRights`,
  `LayoutAPI.doesUserHaveAccessToUsersPortlet`, `StrutsPathAccess` — because a permission fix in
  one of them changes who can open either screen.
- The custom-tool writes in `LayoutResource` / `PortletResource`, which the Tools tab of
  `roles-legacy` still uses alongside the Angular `tools` portlet.

`Task261110PromoteUsersRolesToolsPortlets` converts leftover `-beta` layout rows on every start, so
a case that needs the legacy screen must say that it is opt-in and name the id to add to a layout.

## A legacy fix with an Angular twin gets one parity case

When the diff is legacy and the portlet has a replacement in the tables above, and the issue
describes something a user sees, the plan adds **one** `Parity:` case per issue, `Low` risk, that
runs the issue's own reproduction steps against the Angular replacement. Not for JSP-internal fixes,
not for legacy portlets with no replacement, and never with controls the model has not seen. Its
failure is a divergence to file against the Angular portlet, not a regression of the PR. The full
rule is SKILL.md §6, rule 5.

## What this file does not decide

Which portlets appear in the menu lives in the saved layout in the database, not in code —
`experiments` and `agents` are opt-in. A case on an opt-in portlet says how to enable it.
