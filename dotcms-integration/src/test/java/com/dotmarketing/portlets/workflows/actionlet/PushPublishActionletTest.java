package com.dotmarketing.portlets.workflows.actionlet;

import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.EnvironmentDataGen;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.publisher.ajax.RemotePublishAjaxAction;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publishing.FilterDescriptor;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.workflows.model.WorkflowProcessor;
import com.liferay.portal.model.User;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Integration tests for {@link PushPublishActionlet}: the bundles the Push Publish workflow action
 * saves record the workflow user as the one who pushed them (#38074).
 */
public class PushPublishActionletTest {

    private static User workflowUser;
    private static Environment environment;
    private static ContentType contentType;
    private static String filterKey;
    private static final List<String> createdBundleIds = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        workflowUser = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadCMSAdminRole(), APILocator.getRoleAPI().loadBackEndUserRole())
                .nextPersisted();
        environment = new EnvironmentDataGen().name("push-publish-actionlet-" + System.nanoTime()).nextPersisted();
        contentType = new ContentTypeDataGen().nextPersisted();
        filterKey = "push-publish-actionlet-" + System.nanoTime() + ".yml";
        APILocator.getPublisherAPI().addFilterDescriptor(
                new FilterDescriptor(filterKey, filterKey, new HashMap<>(), false, "DOTCMS_BACK_END_USER"));
    }

    @AfterClass
    public static void cleanup() throws Exception {
        // Cleared after use: the runner may call this more than once.
        for (final String bundleId : createdBundleIds) {
            APILocator.getBundleAPI().deleteBundleAndDependencies(bundleId, APILocator.systemUser());
        }
        createdBundleIds.clear();
        if (environment != null) {
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
            environment = null;
        }
        if (contentType != null) {
            ContentTypeDataGen.remove(contentType);
            contentType = null;
        }
        if (workflowUser != null) {
            UserDataGen.remove(workflowUser, Boolean.TRUE);
            workflowUser = null;
        }
    }

    /**
     * Method to Test: {@link PushPublishActionlet#executeAction(WorkflowProcessor, Map)}
     * Given: a contentlet sent to an environment with "publish and expire"
     * When:  a user fires the Push Publish action on it
     * Should: save both bundles, the publish one and the expire one, with that user as the pusher.
     */
    @Test
    public void test_executeAction_publishAndExpire_recordsWorkflowUserOnEveryBundle() throws Exception {
        final Contentlet contentlet = new ContentletDataGen(contentType).nextPersisted();
        final LocalDateTime publish = LocalDateTime.now().plusHours(1);
        final LocalDateTime expire = LocalDateTime.now().plusDays(1);
        contentlet.setStringProperty(Contentlet.WORKFLOW_PUBLISH_DATE, publish.format(DateTimeFormatter.ISO_LOCAL_DATE));
        contentlet.setStringProperty(Contentlet.WORKFLOW_PUBLISH_TIME, publish.getHour() + "-" + publish.getMinute());
        contentlet.setStringProperty(Contentlet.WORKFLOW_EXPIRE_DATE, expire.format(DateTimeFormatter.ISO_LOCAL_DATE));
        contentlet.setStringProperty(Contentlet.WORKFLOW_EXPIRE_TIME, expire.getHour() + "-" + expire.getMinute());
        contentlet.setStringProperty(Contentlet.WORKFLOW_NEVER_EXPIRE, "false");
        contentlet.setStringProperty(Contentlet.WHERE_TO_SEND, environment.getId());
        contentlet.setStringProperty(Contentlet.FILTER_KEY, filterKey);
        contentlet.setStringProperty(Contentlet.I_WANT_TO, RemotePublishAjaxAction.DIALOG_ACTION_PUBLISH_AND_EXPIRE);

        final WorkflowProcessor processor = mock(WorkflowProcessor.class);
        when(processor.getContentlet()).thenReturn(contentlet);
        when(processor.getUser()).thenReturn(workflowUser);

        new PushPublishActionlet().executeAction(processor, new HashMap<>());

        final List<Map<String, Object>> bundles = new DotConnect()
                .setSQL("SELECT id, pushed_by FROM publishing_bundle WHERE owner = ?")
                .addParam(workflowUser.getUserId())
                .loadObjectResults();
        bundles.forEach(row -> createdBundleIds.add(String.valueOf(row.get("id"))));
        assertEquals("one bundle to publish and one to expire", 2, bundles.size());
        bundles.forEach(row -> assertEquals(workflowUser.getUserId(), row.get("pushed_by")));
    }
}
