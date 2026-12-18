# dotCDN invalidation

Content invalidation adds Bunny cache-tag purges for full content identifiers to
existing URL purges. Related pages/content keep their existing purge scope;
with **Purge Contentlet** disabled, only related pages are purged by tag.
Tag or URL failures make the invalidation result unsuccessful.

Tag purging requires origin responses with `cdn-tag: <identifier>`, introduced
in [core PR #38637](https://github.com/dotCMS/core/pull/38637). Keep
`DOT_CDN_TAG_HEADER` enabled. Existing URL purges cover older, untagged entries.
Site App secrets fall back to System Host when no site configuration exists.

The **dotCDN Purge** workflow actionlet adds **Block on Failure**:

- `false` (default, including missing, null, or blank values): asynchronous and sent
  only after the workflow's transaction commits (never after a rollback), so the CDN
  cannot refetch the old content before the commit; configuration, scheduling, and
  purge failures are logged without failing the workflow.
  Unconfigured hosts retain the existing debug-level skip.
- `true`: synchronous; configuration errors, exceptions, and unsuccessful purge
  results fail the workflow. This waits for the API result, not global edge eviction.
  The purge runs inside the transaction, before the commit, so the CDN can still
  refetch the old content in the moment before the commit lands.

Push-publish receiver invalidations also send identifier-tag purges. Configuring
App secrets alone does not attach invalidation to every local publish; local
publishing must execute the workflow actionlet.

## Upgrading from the OSGi plugin

Back up the database and stop all nodes. **Do not uninstall the plugin first.**
Manual removal can delete workflow steps, menu assignments, and preferences.

Startup task `261215` switches saved purge steps to core and removes only the
old JSP registration. Core reuses the portlet ID and App key, so menu order,
role access, preferences, credentials, and workflow parameters stay in place.

Before Felix starts, dotCMS moves bundles named `com.dotcms.dotCDN` from
the load, upload, or auto-deploy directory to `undeployed` with a `.disabled`
suffix. Remove the plugin from deployment scripts so they do not reinstall it.
Verify the Tools entry and purge steps before resuming publishing.

To roll back, restore the previous dotCMS version, pre-upgrade database,
and original plugin JAR without the `.disabled` suffix.

## Push-unpublish limitation

The receiver's end event runs after explicit push-unpublish has destroyed content.
Its queue elements carry no site or saved URL metadata, so deleted assets cannot
be resolved for invalidation. This behavior predates the core migration. A follow-up
must capture receiver-resolved identifiers, sites, and purge URLs before deletion,
then invalidate after commit. Tag support alone does not fix this event-contract gap.

Receiver-side identity remapping has the same event-contract limitation: unique-field
matching can save incoming content under a different identifier and a new inode,
while the end event retains sender metadata. The follow-up must carry authoritative
receiver purge targets for remapped content as well as deleted content.

## URL-mapped detail pages

A mapped response carries the content item's tag, not the rendering page's tag.
Publishing the item purges its mapped response. Changing only the detail page
does not enumerate every item that uses it. For a template-wide change, include
the affected URL prefix (for example, `/products/*`) in **Additional Url(s) to Purge**.

## Cross-site related content

Invalidation retains the legacy plugin's configured-site scope: related content
and pages are purged using the originating site's CDN configuration. A related page
on another site's independent pull zone is not purged in that zone. Cross-site
routing needs a separate change that groups targets by site and defines how shared
pull zones and additional URLs are handled; tag support does not add that routing.
