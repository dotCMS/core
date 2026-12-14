package com.dotcms.observability.logging;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.cluster.business.ServerAPI;
import com.dotcms.enterprise.LicenseUtil;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.rest.ErrorEntity;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.util.Config;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Response;

/**
 * Shared set-up and clean-up for the logging integration tests: this server's registry row with a fresh heartbeat (so
 * it counts as a running node and confirms its own writes), a short confirmation wait, and removal of every change and
 * record entry a test created, after turning active ones off so no logger is left changed.
 */
public final class LoggingTestSupport {

    private static final String CONFIRM_WAIT = "OBSERVABILITY_LOGGING_CONFIRM_WAIT_SECONDS";
    private static final Set<String> CREATED = ConcurrentHashMap.newKeySet();
    private static boolean createdMyServer;

    private LoggingTestSupport() {
    }

    /**
     * Starts the integration environment, turns the Observability feature on for the test JVM and makes this server a
     * running node.
     *
     * @throws Exception if the environment cannot start
     */
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        ObservabilityFeature.setEnabledForTesting(true);
        final ServerAPI serverAPI = APILocator.getServerAPI();
        createdMyServer = serverAPI.getServer(serverAPI.readServerId()) == null;
        serverAPI.getOrCreateMyServer();
        LicenseUtil.updateLicenseHeartbeat();
        Config.setProperty(CONFIRM_WAIT, "2");
    }

    /**
     * Remembers a change a test created, for {@link #cleanUp()}.
     *
     * @param changeId the change id
     * @return the same id
     */
    public static String created(final String changeId) {
        CREATED.add(changeId);
        return changeId;
    }

    /**
     * Turns off the remembered changes that are still active, deletes them and their record entries, re-applies the
     * stored state on this node and restores the settings.
     *
     * @throws Exception if the database cannot be reached
     */
    public static void cleanUp() throws Exception {
        final LoggingChangeService service = CDIUtils.getBeanThrows(LoggingChangeService.class);
        for (final String changeId : CREATED) {
            service.find(changeId).filter(c -> c.status() == ChangeStatus.ACTIVE)
                    .ifPresent(c -> service.turnOff(changeId, APILocator.systemUser()));
        }
        for (final String changeId : CREATED) {
            new DotConnect().setSQL("DELETE FROM logging_change_record WHERE change_id = ?").addParam(changeId)
                    .loadResult();
            new DotConnect().setSQL("DELETE FROM logging_change WHERE id = ?").addParam(changeId).loadResult();
        }
        DbConnectionFactory.commit();
        CREATED.clear();
        CDIUtils.getBeanThrows(LoggingStateReconciler.class).reconcile();
        Config.setProperty(CONFIRM_WAIT, null);
        ObservabilityFeature.setEnabledForTesting(null);
        if (createdMyServer) {
            final ServerAPI serverAPI = APILocator.getServerAPI();
            serverAPI.removeServerFromClusterTable(serverAPI.readServerId());
        }
    }

    /**
     * Calls a resource method and returns its response, including the response of a refusal the method threw, as the
     * JAX-RS runtime would send it.
     *
     * @param call the resource call
     * @return the response
     * @throws Exception any other exception the call threw
     */
    public static Response invoke(final Callable<Response> call) throws Exception {
        try {
            return call.call();
        } catch (final WebApplicationException refusal) {
            return refusal.getResponse();
        }
    }

    /**
     * Reads the first error code of a refusal.
     *
     * @param response a 4xx response with the observability error shape
     * @return its first {@code errorCode}
     */
    public static String errorCode(final Response response) {
        final List<ErrorEntity> errors = ((ResponseEntityView<?>) response.getEntity()).getErrors();
        return errors.get(0).getErrorCode();
    }

    /**
     * Reads the entity of a successful response.
     *
     * @param response the response
     * @param <T>      the entity type
     * @return the {@code entity} of its {@link ResponseEntityView}
     */
    @SuppressWarnings("unchecked")
    public static <T> T entity(final Response response) {
        return (T) ((ResponseEntityView<?>) response.getEntity()).getEntity();
    }

    /**
     * Counts the record entries of a change with one action.
     *
     * @param changeId the change id
     * @param action   the action
     * @return how many there are
     * @throws Exception if the database cannot be reached
     */
    public static int records(final String changeId, final RecordAction action) throws Exception {
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("SELECT id FROM logging_change_record WHERE change_id = ? AND action = ?")
                .addParam(changeId).addParam(action.name()).loadObjectResults();
        return rows.size();
    }
}
