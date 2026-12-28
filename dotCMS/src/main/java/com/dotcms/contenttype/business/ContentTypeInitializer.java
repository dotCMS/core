package com.dotcms.contenttype.business;

import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotcms.config.DotInitializer;
import com.dotcms.contenttype.model.field.DataTypes;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.ImmutableBinaryField;
import com.dotcms.contenttype.model.field.ImmutableTextField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.ImmutableSimpleContentType;
import com.dotcms.contenttype.model.type.SimpleContentType;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.PermissionBitFactoryImpl;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.business.FactoryLocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.reindex.ReindexQueueAPI;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.structure.model.Structure;
import com.dotmarketing.portlets.workflows.business.WorkflowAPI;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.google.common.annotations.VisibleForTesting;
import io.vavr.Lazy;
import io.vavr.control.Try;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Initialiaze content types
 * @author jsanca
 */
public class ContentTypeInitializer implements DotInitializer {

    public static final String LEGACY_FAVORITE_PAGE_VAR_NAME = "favoritePage";
    public static final String FAVORITE_PAGE_VAR_NAME = "dotFavoritePage";

    /** System table key written once a repair has reset the favorites' own permission rows. */
    public static final String FAVORITE_PAGE_PERMISSIONS_RESET_KEY = "FAVORITE_PAGE_PERMISSIONS_RESET";

    /**
     * System table key written by every repair, with a value unique to that repair, and deleted
     * once the second permission cache clear and reindex after it have run, so a start that finds
     * it finishes that step.
     */
    public static final String FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY = "FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING";

    private static final String FAVORITE_PAGE_PERMISSIONS_LOCK = "favorite-page-permissions";
    private static final String REPAIR_LOCK_SQL = "SELECT pg_advisory_xact_lock(hashtext(?))";
    private static final String COUNT_SYSTEM_TABLE_KEY_SQL = "select count(*) as total from system_table where key = ?";
    private static final String SYSTEM_TABLE_VALUE_SQL = "select value from system_table where key = ?";
    private static final String DELETE_SYSTEM_TABLE_KEY_WITH_VALUE_SQL = "delete from system_table where key = ? and value = ?";
    private static final String FAVORITE_IDENTIFIERS_SQL = "select id from identifier where asset_subtype = ?";
    private static final String TYPE_ROWS_SQL = "select inode_id, roleid, permission, permission_type from permission where inode_id = ? order by roleid, permission_type";
    private static final String FAVORITE_ROWS_SQL = "select inode_id, roleid, permission, permission_type from permission where inode_id in (select identifier from contentlet where structure_inode = ?) order by inode_id, roleid, permission_type";
    private static final String FAVORITES_OFF_SYSTEM_HOST_SQL = "select i.id, min(c.inode) as inode from identifier i join contentlet c on c.identifier = i.id where c.structure_inode = ? and (i.host_inode <> ? or i.parent_path <> ?) group by i.id";
    private static final String DELETE_OTHER_ROLES_ROWS_SQL = "delete from permission where inode_id = ? and roleid <> ?";
    private static final String DELETE_ROWS_SQL = "delete from permission where inode_id = ?";
    private static final String DELETE_STALE_REFERENCES_OF_FAVORITES_SQL = "delete from permission_reference where asset_id in (select id from identifier where asset_subtype = ?) and (reference_id <> ? or exists (select 1 from permission where permission.inode_id = permission_reference.asset_id))";
    private static final String INSERT_ROW_SQL = "insert into permission (id, permission_type, inode_id, roleid, permission) values (nextval('permission_seq'), ?, ?, ?, ?)";
    /**
     * Start of every log line that records a permission row the repair deleted, and of the line
     * with their count, so an operator can find them with one search.
     */
    private static final String DELETED_ROW_LOG_PREFIX = "FAVORITE_PAGE_PERMISSION_ROW_DELETED";
    /** Seconds after the repair commits before the permission cache is cleared a second time. */
    private static final long PERMISSION_CACHE_RECLEAR_SECONDS = 30;

    private static final Lazy<Boolean> doDefaultPagePermissions = Lazy.of(()->Config.getBooleanProperty("DO_DEFAULT_PAGE_PERMISSIONS", true));

    private final ReindexQueueAPI reindexQueueAPI;

    /**
     * Creates the initializer with the default reindex queue.
     */
    public ContentTypeInitializer() {
        this(APILocator.getReindexQueueAPI());
    }

    /**
     * Creates the initializer with the given reindex queue, so a test can make queuing fail.
     *
     * @param reindexQueueAPI the queue the favorites are added to for reindex
     */
    @VisibleForTesting
    ContentTypeInitializer(final ReindexQueueAPI reindexQueueAPI) {
        this.reindexQueueAPI = reindexQueueAPI;
    }

    @Override
    public void init() {

        this.checkFavoritePage();
    }

    private void checkFavoritePage() {

        final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());

        //I'll try to remove the existing content type using the legacy var name (favoritePage), as it was renamed to dotFavoritePage
        //By the time it was created as `favoritePage`, this feature had not been released, so I don't need to worry about existing pieces of content
        ContentType contentType = Try.of(()->contentTypeAPI.find(LEGACY_FAVORITE_PAGE_VAR_NAME)).getOrNull();
        if (null != contentType){
            try {
                contentTypeAPI.delete(contentType);
            } catch (DotSecurityException | DotDataException e) {
                Logger.warnAndDebug(this.getClass(), e);
            }
        }

        contentType = Try.of(()->contentTypeAPI.find(FAVORITE_PAGE_VAR_NAME)).getOrNull();
        if (null == contentType) {
            Logger.info(this, "Creating the Favorite Page Content Type...");
            final ImmutableSimpleContentType.Builder builder = ImmutableSimpleContentType.builder();
            builder.name("Dot Favorite Page")
                    .variable(FAVORITE_PAGE_VAR_NAME)
                    .host(Host.SYSTEM_HOST)
                    .host(Folder.SYSTEM_FOLDER)
                    .system(true)
                    .fixed(true);
            final SimpleContentType simpleContentType = builder.build();

            saveFavoritePageFields(contentTypeAPI, simpleContentType);
        } else {
            // if the content type exists, we need to see if latest changes are there, otherwise we need to redefine the content type.
            if (contentType.fieldMap().get("url").unique() || !contentType.fieldMap().get("order").indexed()) {
                Logger.debug(ContentTypeInitializer.class, "dotFavoritePage CT Needs to be regenerated.");
                if (!contentType.fixed()) { // if the content type is not unchangeable
                    this.saveFavoritePageFields(contentTypeAPI, contentType);
                }
            }
        }

        contentType = null == contentType?Try.of(
                ()->contentTypeAPI.find(FAVORITE_PAGE_VAR_NAME)).getOrNull(): contentType;

        if (null != contentType) {
            checkDefaultPermissions(contentType);
            checkIfMarkedAsSystem(contentType, contentTypeAPI);
        }
    }

    private void checkIfMarkedAsSystem(final ContentType contentType, final ContentTypeAPI contentTypeAPI) {

        if (!contentType.system()) {

            try {
                final ImmutableSimpleContentType newType = ImmutableSimpleContentType.builder()
                        .from(contentType).system(true).build();

                final ContentType savedContentType = contentTypeAPI.save(newType);
                APILocator.getWorkflowAPI().saveSchemeIdsForContentType(savedContentType,
                        new HashSet<>(Arrays.asList(WorkflowAPI.SYSTEM_WORKFLOW_ID)));
            } catch (DotDataException | DotSecurityException e) {

                Logger.warnAndDebug(this.getClass(), e);
            }
        }
    }

    private void saveFavoritePageFields(final ContentTypeAPI contentTypeAPI, final ContentType simpleContentType) {
        try {

            final List<Field> newFields = new ArrayList<>();
            final ImmutableBinaryField screenshotField = ImmutableBinaryField.builder().name("Screenshot").variable("screenshot").build();
            final ImmutableTextField   titleField      = ImmutableTextField.builder().name("title").variable("title").build();
            final ImmutableTextField   urlField        = ImmutableTextField.builder().name("url").variable("url").required(true).indexed(true).unique(false).build();
            final ImmutableTextField   orderField      = ImmutableTextField.builder().name("order").dataType(DataTypes.INTEGER).variable("order").indexed(true).build();

            newFields.add(screenshotField);
            newFields.add(titleField);
            newFields.add(urlField);
            newFields.add(orderField);
            final ContentType savedContentType = contentTypeAPI.save(simpleContentType, newFields, null);

            final Set<String> workflowIds = new HashSet<>();
            workflowIds.add(WorkflowAPI.SYSTEM_WORKFLOW_ID);

            APILocator.getWorkflowAPI().saveSchemeIdsForContentType(savedContentType, workflowIds);
            Logger.debug(ContentTypeInitializer.class, "dotFavoritePage CT Saved.");
        } catch (DotDataException | DotSecurityException e) {

            Logger.warnAndDebug(this.getClass(), e);
        }
    }

    /**
     * Makes favorite pages readable and editable only by their owner. The content type gets CMS
     * Owner permissions for itself and a row its contentlets inherit, since favorites are saved on
     * the System Host and inherit from their content type. When either row is missing, or another
     * role has a row on the type, the type's permissions are replaced with those two rows. The first
     * repair on an install also resets the favorites' own rows so they inherit them, and records
     * that in the system table under {@link #FAVORITE_PAGE_PERMISSIONS_RESET_KEY}, in the same
     * transaction; favorites not on the System Host, which inherit from their site or folder rather
     * than the type, get their own CMS Owner rows in that reset. Later repairs leave rows added to
     * individual favorites alone. Every repair
     * queues the type's favorites for reindex. If any step of the repair fails, the whole repair rolls back,
     * including the type's rows, the error is logged and the next start tries again. Each repair
     * is logged. Runs on every start, so it also repairs an existing install. Turned off with
     * {@code DO_DEFAULT_PAGE_PERMISSIONS=false}. The check and the repair run in one transaction
     * that first takes a database lock, so nodes starting together take turns: a node that finds
     * another node repairing waits for it to commit or roll back, then checks the rows it left and
     * repairs them itself if they are still wrong. Once a repair commits, stale permission
     * references of favorites are deleted, the permission cache is cleared and the favorites are
     * queued for reindex again. That runs on this node's permission reference writer, after every
     * reference write this node queued before the commit, so a reference computed from the old rows
     * is applied first and then deleted. All three are done once more a short time later, again on
     * that writer, so that rows a lookup read before the commit and cached after the first clear
     * neither stay cached nor stay in the index, and a reference write queued before that later
     * step is applied first and then deleted too. The repair also writes
     * {@link #FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY} with a value of its own, which is
     * deleted once that later clear and reindex have run, and only if no later repair has written
     * its own value since; a start that still finds it, because the node stopped before they ran,
     * clears the cache and reindexes the favorites again the same way. Once a repair commits,
     * every permission row it deleted is logged at INFO, one line each starting with
     * {@code FAVORITE_PAGE_PERMISSION_ROW_DELETED}, so a grant it removed can be inserted again by
     * hand after a rollback.
     *
     * @param savedContentType the favorite page content type
     */
    private void checkDefaultPermissions(final ContentType savedContentType) {

        if (doDefaultPagePermissions.get()) {

            try {

                final Repair repair = LocalTransaction.wrapReturn(() -> this.repairDefaultPermissions(savedContentType));
                if (null != repair) {
                    this.logDeletedRows(repair.deletedRows());
                }
                // the repair writes this key in its transaction, so it is set after any repair,
                // and still set on a later start if a node stopped before the delayed step ran
                final String cleanupId = this.pendingCleanupId();
                if (null != cleanupId) {
                    Logger.info(this, null != repair ? repair.message()
                            : "Favorite pages: finishing the permission cache clear and reindex of an earlier repair");
                    // the repair evicts cached rows before it commits, so a read on this or
                    // another node can cache the old rows again until then; flush them now that
                    // the new rows are committed, and reindex from what is read after the flush.
                    // Run on the permission reference writer, so every reference write this node
                    // queued from the old rows is applied first and then deleted
                    this.runAfterQueuedReferenceWrites(() -> this.clearPermissionCacheAndReindex(savedContentType));
                    // a lookup that read the old rows before the commit caches them with a plain
                    // put on its own thread once its query returns, which the writer does not
                    // order and can land after the clear above, and a reindex in between indexes
                    // them; do both again once such lookups are done
                    // prune: time-bounded, a lookup stalled longer than the delay can still cache
                    // the old rows, and a reference written by another node's writer after it
                    // stays; fence the cache put and the reference write if that is ever seen
                    // on the writer as well, so the key is deleted only after the reference writes
                    // queued until then are applied and their references deleted
                    DotConcurrentFactory.getScheduledThreadPoolExecutor().schedule(
                            () -> this.runAfterQueuedReferenceWrites(
                                    () -> this.finishPermissionCleanup(savedContentType, cleanupId)),
                            PERMISSION_CACHE_RECLEAR_SECONDS, TimeUnit.SECONDS);
                }
            } catch (final Throwable e) {

                Logger.error(this, "Favorite pages: " + e.getMessage(), e);
            }
        }
    }

    /**
     * Runs a step of the permission cleanup on this node's permission reference writer, after
     * every reference write this node queued before the call, so a reference a lookup computed
     * from the rows the repair replaced is applied first and then deleted. Runs it here instead if
     * the task cannot be queued.
     *
     * @param cleanup the cleanup step to run
     */
    private void runAfterQueuedReferenceWrites(final Runnable cleanup) {

        try {

            PermissionBitFactoryImpl.submitAfterQueuedReferenceWrites(cleanup);
        } catch (final Throwable e) {

            Logger.warnAndDebug(this.getClass(), "Favorite pages: could not queue the permission cleanup behind the"
                    + " permission reference writes, running it now: " + e.getMessage(), e);
            cleanup.run();
        }
    }

    /**
     * Deletes the permission references of favorites that have their own permission rows, and of
     * favorites that reference anything other than the content type, clears
     * both permission cache groups, the rows and the read decisions, then queues every favorite
     * for reindex, so each index document is rebuilt from permissions read after the clear. A
     * lookup that read a favorite while it still inherited from its site, before the repair
     * committed, writes a reference to that site once it has read it, which can land after the
     * repair deleted the favorite's references; permission loading adds the referenced site's
     * rows to the favorite's own rows, so such a reference would give the favorite its site's
     * grants back. A favorite without its own rows inherits from the content type, so a reference
     * from it to anything else was computed before the repair gave the type the row its
     * contentlets inherit. The repair already queues the favorites for reindex inside its transaction, but
     * that reindex can run before the cache is cleared and index the old permissions. The
     * favorites are queued by identifier rather than with
     * {@link ReindexQueueAPI#addStructureReindexEntries}, which logs a failed insert and returns
     * normally, so a failure here is seen. Failures are logged, since this also runs on a
     * scheduler thread where they would otherwise be lost.
     *
     * @param contentType the favorite page content type
     * @return {@code true} if the references were deleted and the favorites queued for reindex
     */
    private boolean clearPermissionCacheAndReindex(final ContentType contentType) {

        boolean referencesDeleted = true;
        try {

            // committed before the cache clear, so a lookup after the clear cannot read them
            LocalTransaction.wrapReturn(() -> new DotConnect().executeUpdate(
                    DELETE_STALE_REFERENCES_OF_FAVORITES_SQL, contentType.variable(), contentType.getPermissionId()));
        } catch (final Throwable e) {

            Logger.error(this, "Favorite pages: could not delete the stale permission references of favorites: "
                    + e.getMessage(), e);
            referencesDeleted = false;
        }
        CacheLocator.getPermissionCache().clearCache();
        try {

            LocalTransaction.wrapReturn(() -> this.reindexQueueAPI.addIdentifierReindex(
                    new DotConnect().setSQL(FAVORITE_IDENTIFIERS_SQL)
                            .addParam(contentType.variable()).loadObjectResults().stream()
                            .map(row -> String.valueOf(row.get("id"))).collect(Collectors.toList())));
            return referencesDeleted;
        } catch (final Throwable e) {

            Logger.error(this, "Favorite pages: could not queue the favorites for reindex: " + e.getMessage(), e);
            return false;
        }
    }

    /**
     * Runs the delayed permission cache clear and reindex, then deletes
     * {@link #FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY} if it still holds the value this step
     * was scheduled with. A repair that committed after that value was read wrote its own, and
     * its own delayed step deletes it, so this one leaves it. The reindex queue is a database
     * table, so once the favorites are queued the step survives a restart. If their references could
     * not be deleted or they could not be queued, the key stays, and the next start runs the step again. The
     * delayed step runs this on the permission reference writer, so the key is deleted only after the
     * reference writes queued before the step. Failures are logged, since this runs on a background thread.
     *
     * @param contentType the favorite page content type
     * @param cleanupId   the key's value when this step was scheduled
     */
    @VisibleForTesting
    void finishPermissionCleanup(final ContentType contentType, final String cleanupId) {

        if (this.clearPermissionCacheAndReindex(contentType)) {
            try {

                // the system table API has no conditional delete; when a row goes, drop the
                // system table cache as the API's own delete does
                final int deleted = LocalTransaction.wrapReturn(() -> new DotConnect().executeUpdate(
                        DELETE_SYSTEM_TABLE_KEY_WITH_VALUE_SQL, FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY, cleanupId));
                if (deleted > 0) {
                    FactoryLocator.getSystemTableFactory().clearCache();
                }
            } catch (final Throwable e) {

                Logger.error(this, "Favorite pages: could not record the finished permission cleanup: " + e.getMessage(), e);
            }
        }
    }

    /**
     * Checks the favorite page content type permissions and repairs them when needed, as described
     * on {@link #checkDefaultPermissions(ContentType)}. Must run inside a transaction: it takes a
     * database lock held until that transaction ends, and reads the type's rows from the database
     * rather than from the cache, so it sees what another node's repair committed.
     *
     * @param savedContentType the favorite page content type
     * @return what to log once the repair commits, or {@code null} if nothing was repaired
     * @throws DotDataException     if the permissions cannot be read or saved
     * @throws DotSecurityException if the permissions cannot be saved
     */
    @VisibleForTesting
    Repair repairDefaultPermissions(final ContentType savedContentType)
            throws DotDataException, DotSecurityException {

        this.acquireRepairLock();
        APILocator.getPermissionAPI().removePermissionableFromCache(savedContentType.getPermissionId());

        // Add CMS Owner Permissions
        final int permissionType = PermissionAPI.PERMISSION_USE | PermissionAPI.PERMISSION_EDIT |
                PermissionAPI.PERMISSION_PUBLISH | PermissionAPI.PERMISSION_EDIT_PERMISSIONS;
        final Role backendRole = APILocator.getRoleAPI().loadCMSOwnerRole();
        // Until the favorites have been reset once they may carry the old grants. After that a
        // favorite's own rows were added on purpose, so later repairs fix the type only. The type
        // rows cannot tell the two apart: the previous initializer also wrote both owner rows.
        final boolean resetFavorites = !this.favoritesWereReset();
        if (!resetFavorites
                && APILocator.getPermissionAPI().doesRoleHavePermission(savedContentType, permissionType, backendRole)
                && this.contentletsInheritPermission(savedContentType, permissionType, backendRole)
                && this.onlyRoleHasRows(savedContentType, backendRole)) {

            return null;
        }

        // read in this transaction, after the lock and before any delete, so it is what is removed
        final List<Map<String, Object>> deletedRows = this.rowsTheRepairDeletes(savedContentType, resetFavorites);
        final long favoritesWithOwnRows = deletedRows.stream()
                .filter(row -> !savedContentType.getPermissionId().equals(row.get("inode_id")))
                .map(row -> row.get("inode_id")).distinct().count();
        final List<Permission> newSetOfPermissions = new ArrayList<>();
        // this is the individual permission
        newSetOfPermissions.add(new Permission(savedContentType.getPermissionId(), backendRole.getId(), permissionType, true));
        // this is the inheritance permission
        newSetOfPermissions.add(new Permission(Contentlet.class.getCanonicalName(), savedContentType.getPermissionId(),  backendRole.getId(), permissionType, true));
        // same transaction as the check: if anything below fails, the type rows and the marker
        // roll back too and the next start repairs it again, favorites included.
        // removePermissions also queues every favorite of the type for reindex, so the index
        // picks up the new rows whether or not resetFavorites is set; the caller queues them
        // again after it clears the permission cache, in case this reindex reads cached old rows.
        APILocator.getPermissionAPI().removePermissions(savedContentType);
        this.assignRoleOnlyPermissions(newSetOfPermissions, savedContentType, backendRole);
        // reset here rather than through ResetPermissionsJob, which needs a logged-in
        // request user and has none at startup
        int favoritesOffSystemHost = 0;
        if (resetFavorites) {
            APILocator.getPermissionAPI().resetPermissionsUnder(savedContentType);
            favoritesOffSystemHost = this.giveOwnerRowsToFavoritesOffSystemHost(savedContentType, permissionType, backendRole);
            APILocator.getSystemAPI().getSystemTable().set(FAVORITE_PAGE_PERMISSIONS_RESET_KEY, "true");
        }
        APILocator.getSystemAPI().getSystemTable().set(FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY, UUID.randomUUID().toString());
        return new Repair(resetFavorites
                ? "Favorite pages: reset the content type permissions to CMS Owner only, removed the own permissions of "
                        + favoritesWithOwnRows + " favorite(s) and gave " + favoritesOffSystemHost
                        + " favorite(s) outside the System Host their own CMS Owner permissions"
                : "Favorite pages: reset the content type permissions to CMS Owner only; favorites kept their own permissions",
                deletedRows);
    }

    /**
     * What a repair did, to log once it commits.
     *
     * @param message     the summary of the repair
     * @param deletedRows the permission rows the repair deleted, as they were just before
     */
    record Repair(String message, List<Map<String, Object>> deletedRows) { }

    /**
     * Gives every favorite that is not on the System Host its own CMS Owner rows. The dialog saves
     * favorites on the System Host, where they inherit from the content type. The contentlet API
     * now keeps every favorite there, but before it did, an API call could save one on a site or
     * in a folder, and then it inherits from that site or folder instead.
     * Once the reset has removed its own rows, such a favorite would take the site's permissions,
     * which can let anyone read it; its own rows keep it readable only by its owner.
     *
     * @param contentType    the favorite page content type
     * @param permissionType the permission bits to give CMS Owner
     * @param role           the CMS Owner role
     * @return how many favorites were given their own rows
     * @throws DotDataException     if the favorites cannot be read or their permissions saved
     * @throws DotSecurityException if a favorite cannot be loaded
     */
    private int giveOwnerRowsToFavoritesOffSystemHost(final ContentType contentType, final int permissionType,
                                                      final Role role) throws DotDataException, DotSecurityException {

        final List<Map<String, Object>> rows = new DotConnect().setSQL(FAVORITES_OFF_SYSTEM_HOST_SQL)
                .addParam(contentType.inode()).addParam(Host.SYSTEM_HOST).addParam("/")
                .loadObjectResults();
        for (final Map<String, Object> row : rows) {

            // by inode, so a favorite whose only versions are in a variant other than DEFAULT,
            // or archived, is found too; the inode comes from the row, so it always exists
            final Contentlet favorite = APILocator.getContentletAPI()
                    .find(String.valueOf(row.get("inode")), APILocator.systemUser(), false);
            this.replacePermissions(List.of(
                    new Permission(favorite.getPermissionId(), role.getId(), permissionType, true)),
                    favorite);
        }
        return rows.size();
    }

    /**
     * Gives a permissionable the given rows of one role and no rows of any other role.
     * {@link PermissionAPI#assignPermissions} also saves, as the permissionable's own rows, what
     * locked roles and roles whose permissions cannot be edited get from its parent at that
     * moment, so a grant its site gives such a role would follow it onto its own rows; those rows
     * are deleted again here. Permission references point at a permissionable, not at a role, so
     * deleting them leaves the references valid; the caller clears the permission cache and
     * queues the favorites for reindex once the repair commits. Favorites use
     * {@link #replacePermissions} instead.
     *
     * @param permissions    the rows to give, all belonging to {@code role}
     * @param permissionable the content type that gets them
     * @param role           the only role left with rows on it
     * @throws DotDataException     if the rows cannot be saved or deleted
     * @throws DotSecurityException if the rows cannot be saved
     */
    private void assignRoleOnlyPermissions(final List<Permission> permissions, final Permissionable permissionable,
                                           final Role role) throws DotDataException, DotSecurityException {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        permissionAPI.assignPermissions(permissions, permissionable, APILocator.systemUser(), false);
        new DotConnect().executeUpdate(DELETE_OTHER_ROLES_ROWS_SQL, permissionable.getPermissionId(), role.getId());
        permissionAPI.removePermissionableFromCache(permissionable.getPermissionId());
    }

    /**
     * Replaces every permission row of a favorite with exactly the given rows, written directly in
     * the calling transaction. {@link PermissionAPI#assignPermissions} is not used here because it
     * first reads the favorite's current permissions; with no own rows that read inherits from the
     * favorite's site or folder and queues an asynchronous write of a permission reference to it,
     * which can land after this repair commits. Permission loading adds the rows of the referenced
     * parent to the favorite's own rows, so the favorite would get its site's grants back.
     * Resetting the references afterwards removes any reference from the favorite and queues it
     * for reindex, as saving new rows through the API does. The content type keeps going through
     * {@link #assignRoleOnlyPermissions}: its new inheritable row must repoint the references of
     * favorites that inherit through it, which only the API does, and a late reference from the
     * type to its site adds content type rows, not rows its favorites inherit.
     *
     * @param permissions    the rows the permissionable keeps, each with its inode set to the
     *                       permissionable's permission id
     * @param permissionable the favorite that gets them
     * @throws DotDataException if the rows or references cannot be written
     */
    private void replacePermissions(final List<Permission> permissions, final Permissionable permissionable)
            throws DotDataException {

        new DotConnect().executeUpdate(DELETE_ROWS_SQL, permissionable.getPermissionId());
        for (final Permission permission : permissions) {
            new DotConnect().executeUpdate(INSERT_ROW_SQL, permission.getType(), permission.getInode(),
                    permission.getRoleId(), permission.getPermission());
        }
        APILocator.getPermissionAPI().resetPermissionReferences(permissionable);
    }

    /**
     * Takes the database lock that makes nodes starting together run the favorite permission
     * check and repair one at a time. It is a Postgres transaction-level advisory lock, so it is
     * released when the calling transaction commits or rolls back, or when the holder's
     * connection closes. There is no timeout on purpose: a node waits for another node's repair
     * to end and then checks the rows it left, rather than giving up and leaving them unchecked
     * until the next start if that repair rolls back.
     *
     * @throws DotDataException if the lock cannot be taken
     */
    private void acquireRepairLock() throws DotDataException {

        new DotConnect().setSQL(REPAIR_LOCK_SQL)
                .addParam(FAVORITE_PAGE_PERMISSIONS_LOCK)
                .loadObjectResults();
    }

    /**
     * Tells whether a repair has already reset the favorites' own permission rows, which happens
     * once per install. Reads the system table row directly rather than through its cache, so a
     * node waiting on the repair lock sees the marker another node's repair committed.
     *
     * @return {@code true} if the favorites were reset by an earlier repair
     * @throws DotDataException if the system table cannot be read
     */
    private boolean favoritesWereReset() throws DotDataException {

        return this.systemTableHasKey(FAVORITE_PAGE_PERMISSIONS_RESET_KEY);
    }

    /**
     * Reads the value of {@link #FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY} directly rather
     * than through the system table cache, so a value another node committed is seen.
     *
     * @return the value of the pending cleanup key, or {@code null} if there is none
     * @throws DotDataException if the system table cannot be read
     */
    private String pendingCleanupId() throws DotDataException {

        final List<Map<String, Object>> rows = new DotConnect().setSQL(SYSTEM_TABLE_VALUE_SQL)
                .addParam(FAVORITE_PAGE_PERMISSIONS_CLEANUP_PENDING_KEY).loadObjectResults();
        return rows.isEmpty() ? null : String.valueOf(rows.get(0).get("value"));
    }

    /**
     * Tells whether the system table has a row for the given key, reading the table directly
     * rather than through its cache, so a row another node committed is seen.
     *
     * @param key the system table key
     * @return {@code true} if the key has a row
     * @throws DotDataException if the system table cannot be read
     */
    private boolean systemTableHasKey(final String key) throws DotDataException {

        return new DotConnect().setSQL(COUNT_SYSTEM_TABLE_KEY_SQL).addParam(key).getInt("total") > 0;
    }

    /**
     * Tells whether the contentlets of a content type inherit the given permission bits for a
     * role from it. Favorite pages are saved on the System Host, so without this row they inherit
     * from the System Host instead, whatever the type's own permissions are.
     *
     * @param contentType    the content type the contentlets inherit from
     * @param permissionType the permission bits the contentlets must inherit
     * @param role           the role the bits are granted to
     * @return {@code true} if a row the contentlets inherit grants every bit to the role
     * @throws DotDataException if the permissions cannot be read
     */
    private boolean contentletsInheritPermission(final ContentType contentType, final int permissionType,
                                                 final Role role) throws DotDataException {

        final List<Permission> inheritable = APILocator.getPermissionAPI()
                .getInheritablePermissions(contentType, true);
        return null != inheritable && inheritable.stream().anyMatch(permission ->
                Contentlet.class.getCanonicalName().equals(permission.getType())
                        && role.getId().equals(permission.getRoleId())
                        && (permission.getPermission() & permissionType) == permissionType);
    }

    /**
     * Reads the permission rows a repair is about to delete, so they can be logged and re-created
     * by hand after a rollback. The repair deletes every row of the content type, rewriting only
     * its CMS Owner rows, and on the first reset every row of the favorites themselves. The other
     * deletes it runs only remove rows written earlier in the same repair: the rows of other roles
     * that saving the type's rows adds, and the rows of favorites off the System Host, already
     * removed by the reset.
     *
     * @param contentType    the favorite page content type
     * @param resetFavorites whether this repair also resets the favorites' own rows
     * @return each row's {@code inode_id}, {@code roleid}, {@code permission} and
     *         {@code permission_type}, the type's rows first
     * @throws DotDataException if the rows cannot be read
     */
    private List<Map<String, Object>> rowsTheRepairDeletes(final ContentType contentType,
                                                         final boolean resetFavorites) throws DotDataException {

        final List<Map<String, Object>> rows = new ArrayList<>(new DotConnect().setSQL(TYPE_ROWS_SQL)
                .addParam(contentType.getPermissionId()).loadObjectResults());
        if (resetFavorites) {
            rows.addAll(new DotConnect().setSQL(FAVORITE_ROWS_SQL)
                    .addParam(contentType.inode()).loadObjectResults());
        }
        return rows;
    }

    /**
     * Logs each permission row a committed repair deleted, with what is needed to insert it again,
     * then their count. All lines start with {@link #DELETED_ROW_LOG_PREFIX}. Logs nothing when no
     * row was deleted.
     *
     * @param deletedRows the rows the repair deleted
     */
    private void logDeletedRows(final List<Map<String, Object>> deletedRows) {

        if (deletedRows.isEmpty()) {
            return;
        }
        for (final Map<String, Object> row : deletedRows) {
            Logger.info(this, DELETED_ROW_LOG_PREFIX + " inode_id=" + row.get("inode_id")
                    + " roleid=" + row.get("roleid") + " permission=" + row.get("permission")
                    + " permission_type=" + row.get("permission_type"));
        }
        Logger.info(this, DELETED_ROW_LOG_PREFIX + " total=" + deletedRows.size()
                + ": permission rows deleted by the favorite page permission repair");
    }

    /**
     * Tells whether every permission row on a content type, its own and the ones its contentlets
     * inherit, belongs to the given role. A row for any other role would let favorites be read by
     * someone other than their owner.
     *
     * @param contentType the content type whose rows are checked
     * @param role        the only role the rows may belong to
     * @return {@code true} if no row on the type belongs to another role
     * @throws DotDataException if the permissions cannot be read
     */
    private boolean onlyRoleHasRows(final ContentType contentType, final Role role) throws DotDataException {

        final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
        final List<Permission> rows = new ArrayList<>(permissionAPI.getPermissions(contentType, true, true));
        final List<Permission> inheritable = permissionAPI.getInheritablePermissions(contentType, true);
        if (null != inheritable) {
            rows.addAll(inheritable);
        }
        return rows.stream().allMatch(permission -> role.getId().equals(permission.getRoleId()));
    }
}
