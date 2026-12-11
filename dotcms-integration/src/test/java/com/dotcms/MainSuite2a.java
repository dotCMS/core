package com.dotcms;

import com.dotcms.analytics.ContentAnalyticsPersistenceModeIT;
import com.dotcms.rest.api.v1.analytics.event.EventAnalyticsProxyResourceIntegrationTest;
import com.dotcms.business.interceptor.InterceptorHandlerTest;
import com.dotcms.content.elasticsearch.business.ContentletCheckinDestinationPermissionTest;
import com.dotcms.enterprise.publishing.remote.handler.FolderHandlerTest;
import com.dotcms.enterprise.rules.RulesAPIImplParentChecksIntegrationTest;
import com.dotcms.inference.rest.ChatCompletionsStreamingTest;
import com.dotcms.inference.rest.ChatCompletionsTest;
import com.dotcms.inference.rest.InferenceAuthorizationTest;
import com.dotcms.inference.rest.InferenceClientConformanceTest;
import com.dotcms.inference.rest.InferenceEmbeddingsTest;
import com.dotcms.inference.rest.InferenceFallbackTest;
import com.dotcms.inference.rest.InferenceImagesTest;
import com.dotcms.inference.rest.InferenceLoggingTest;
import com.dotcms.inference.rest.InferenceModelValidationTest;
import com.dotcms.inference.rest.InferenceModelsTest;
import com.dotcms.inference.rest.InferenceSiteIsolationTest;
import com.dotcms.inference.rest.InferenceSiteResolutionTest;
import com.dotcms.inference.rest.InferenceTestsAreRegisteredTest;
import com.dotcms.junit.MainBaseSuite;
import com.dotcms.publisher.pusher.AuthCredentialPushPublishUtilTest;
import com.dotcms.rest.api.v1.authentication.ApiTokenResourceTest;
import com.dotcms.rendering.js.JsModuleImportIntegrationTest;
import com.dotcms.rendering.js.viewtools.UserJsViewToolTest;
import com.dotcms.rendering.velocity.viewtools.CMSUserToolTest;
import com.dotcms.rest.api.v1.content.ContentRelationshipsResourceIntegrationTest;
import com.dotcms.rest.api.v1.maintenance.MaintenanceResourceIntegrationTest;
import com.dotcms.rest.api.v1.sites.ruleengine.RuleRefusedActionsIntegrationTest;
import com.dotcms.rest.api.v1.sites.ruleengine.RuleResourcesAccessIntegrationTest;
import com.dotcms.variant.VariantPromotePermissionTest;
import com.dotmarketing.business.UserDeletionCacheInvalidationTest;
import com.dotmarketing.image.vips.VipsResizeImageFilterIntegrationTest;
import com.dotmarketing.image.vips.VipsResizeOrientationIntegrationTest;
import com.dotmarketing.image.vips.VipsResizePhotoIntegrationTest;
import com.dotmarketing.osgi.GenericBundleActivatorIntegrationTest;
import com.dotmarketing.portlets.cmsmaintenance.action.ViewCMSMaintenanceActionTest;
import com.dotmarketing.portlets.containers.business.ContainerStructureFinderStrategyResolverTest;
import org.junit.runner.RunWith;
import org.junit.runners.Suite.SuiteClasses;

/* grep -l -r "@Test" dotCMS/src/integration-test */
/* ./gradlew integrationTest -Dtest.single=com.dotcms.MainSuite */

/** JUnit 4 integration-test shard; balance additions using current CI runtime measurements. */
@RunWith(MainBaseSuite.class)
@SuiteClasses({
        ChatCompletionsTest.class,
        ChatCompletionsStreamingTest.class,
        com.dotmarketing.portlets.contentlet.business.HostFactoryImplDefaultSiteTest.class,
        com.dotcms.content.index.migration.vtl.IncludeGraphTest.class,
        InferenceAuthorizationTest.class,
        InferenceClientConformanceTest.class,
        InferenceEmbeddingsTest.class,
        InferenceFallbackTest.class,
        InferenceImagesTest.class,
        InferenceLoggingTest.class,
        InferenceModelsTest.class,
        VipsResizeImageFilterIntegrationTest.class,
        VipsResizeOrientationIntegrationTest.class,
        VipsResizePhotoIntegrationTest.class,
        InferenceModelValidationTest.class,
        InferenceSiteIsolationTest.class,
        InferenceTestsAreRegisteredTest.class,
        InferenceSiteResolutionTest.class,
        // Data-scanning tests run FIRST on purpose.
        // Integration tests accumulate content and never clean up, so anything
        // that walks the whole dataset (findAllContent) costs O(all content
        // created so far). Scheduled late these pay for every preceding test's
        // leftovers. Keep new full-scan tests in this block.
        com.dotmarketing.factories.MultiTreeAPITest.class,

        com.dotcms.rest.api.v1.workflow.WorkflowResourceResponseCodeIntegrationTest.class,
        com.dotcms.rest.api.v1.workflow.WorkflowResourceCommentsReadAccessTest.class,
        com.dotcms.rest.api.v1.workflow.WorkflowResourceIntegrationTest.class,
        com.dotcms.rest.api.v1.workflow.WorkflowResourceLockUnlockIntegrationTest.class,
        com.dotcms.rest.api.v1.workflow.WorkflowResourceLicenseIntegrationTest.class,
        com.dotcms.rest.api.v1.authentication.ResetPasswordResourceIntegrationTest.class,
        com.dotcms.rest.api.v1.authentication.CreateJsonWebTokenResourceIntegrationTest.class,
        com.dotcms.browser.ReadableRowFilterTest.class,
        com.dotmarketing.common.reindex.ReindexQueueFactoryTest.class,
        com.dotcms.rest.api.v1.relationships.RelationshipsResourceTest.class,
        com.dotcms.rest.api.v1.contenttype.ContentTypeResourceUpdateMetadataTest.class,
        com.dotcms.rest.api.v1.drive.export.ExportFileBuilderTest.class,
        com.dotcms.rest.api.v1.contenttype.ContentTypeResourceWritableIntegrationTest.class,
        com.dotcms.rest.api.v2.contenttype.FieldResourceTest.class,
        com.dotcms.rest.api.v3.contenttype.FieldResourceTest.class,
        com.dotcms.rest.api.v3.contenttype.MoveFieldFormTest.class,
        com.dotcms.rest.api.CorsFilterTest.class,
        com.dotcms.rest.elasticsearch.ESContentResourcePortletTest.class,
        com.dotcms.filters.VanityUrlFilterTest.class,
        com.dotcms.vanityurl.business.VanityUrlAPITest.class,
        com.dotmarketing.portlets.fileassets.business.FileAssetAPITest.class,
        com.dotmarketing.portlets.languagesmanager.business.LanguageAPITest.class,
        com.dotmarketing.portlets.languagesmanager.business.LanguageFactoryIntegrationTest.class,
        com.dotmarketing.portlets.linkchecker.business.LinkCheckerAPITest.class,
        com.dotmarketing.portlets.contentlet.util.ContentletUtilTest.class,
        com.dotmarketing.portlets.contentlet.business.ContentletCheckInTest.class,
        com.dotcms.content.export.ContentletCsvWriterTest.class,
        com.dotmarketing.portlets.contentlet.business.ContentletFactoryTest.class,
        ContainerStructureFinderStrategyResolverTest.class,
        com.dotmarketing.portlets.contentlet.business.ContentletAPITest.class,
        com.dotmarketing.portlets.contentlet.model.ContentletIntegrationTest.class,
        com.dotcms.rest.api.v1.authentication.AuthenticationResourceStoredPasswordTest.class,
        com.dotmarketing.portlets.contentlet.transform.BinaryToMapTransformerTest.class,
        com.dotcms.content.elasticsearch.business.ContentletPermissionReplacementIntegrationTest.class,
        com.dotmarketing.portlets.contentlet.transform.ContentletTransformerTest.class,
        com.dotmarketing.portlets.contentlet.transform.WidgetViewStrategyTest.class,
        com.dotmarketing.portlets.contentlet.ajax.ContentletAjaxTest.class,
        com.dotmarketing.portlets.workflows.business.SaveContentDraftActionletTest.class,
        com.dotmarketing.portlets.workflows.business.WorkflowFactoryTest.class,
        com.dotmarketing.portlets.workflows.business.SaveContentActionletTest.class,
        com.dotmarketing.portlets.workflows.business.WorkflowAPIMultiLanguageTest.class,
        com.dotmarketing.portlets.workflows.business.WorkflowAPITest.class,
        RulesAPIImplParentChecksIntegrationTest.class,
        RuleResourcesAccessIntegrationTest.class,
        RuleRefusedActionsIntegrationTest.class,
        com.dotmarketing.portlets.workflows.model.WorkflowSearcherTest.class,
        com.dotmarketing.sitesearch.ajax.SiteSearchAjaxActionIntegrationTest.class,
        com.dotmarketing.portlets.workflows.model.SystemActionWorkflowActionMappingTest.class,
        com.dotcms.rest.api.v1.authentication.ForgotPasswordResourceIntegrationTest.class,
        com.dotmarketing.portlets.workflows.actionlet.FourEyeApproverActionletTest.class,
        com.dotmarketing.portlets.workflows.actionlet.SaveContentActionletTest.class,
        com.dotmarketing.portlets.workflows.actionlet.SaveContentActionletWithTagsTest.class,
        com.dotmarketing.portlets.workflows.actionlet.CopyActionletTest.class,
        com.dotcms.content.index.migration.vtl.VelocityCallAnalyzerTest.class,
        com.dotmarketing.portlets.workflows.actionlet.VelocityScriptActionletTest.class,
        com.dotcms.rest.api.v1.page.PageResourceReadAccessTest.class,
        com.dotcms.rest.api.v1.user.PasswordPolicyIntegrationTest.class,
        com.dotmarketing.portlets.personas.business.PersonaAPITest.class,
        com.dotmarketing.portlets.personas.business.DeleteMultiTreeUsedPersonaTagJobTest.class,
        com.dotcms.rest.api.v1.maintenance.MaintenanceToolsAccessIntegrationTest.class,
        com.dotmarketing.portlets.links.business.MenuLinkAPITest.class,
        com.dotcms.rest.api.v1.linkchecker.LinkCheckerResourceIntegrationTest.class,
        com.dotmarketing.portlets.links.factories.LinkFactoryTest.class,
        com.dotmarketing.portlets.categories.business.CategoryAPITest.class,
        com.dotmarketing.filters.FiltersTest.class,
        com.dotcms.rest.IntegrityResourceTest.class,
        InterceptorHandlerTest.class,
        com.dotcms.graphql.datafetcher.page.NumberContentsDataFetcherTest.class,
        com.dotcms.rest.AuditPublishingResourceTest.class,
        com.dotmarketing.portlets.hostvariable.bussiness.HostVariableAPIImplTest.class,
        com.dotmarketing.cms.login.factories.LoginFactoryTest.class,
        com.dotcms.cms.login.LoginTokenInvalidationTest.class,
        MaintenanceResourceIntegrationTest.class,
        FolderHandlerTest.class,
        ContentAnalyticsPersistenceModeIT.class,
        com.dotcms.content.index.migration.equivalence.EquivalenceRenderingTest.class,
        EventAnalyticsProxyResourceIntegrationTest.class,
        com.dotmarketing.portlets.contentlet.action.ExportContentletsToCSVTest.class,
        GenericBundleActivatorIntegrationTest.class,
        com.dotcms.enterprise.publishing.remote.handler.OSGIHandlerTest.class,
        com.dotcms.publisher.receiver.BundlePluginDeploymentTest.class,
        com.dotcms.rest.api.v1.drive.export.ContentDriveExportPermissionTest.class,
        com.dotcms.rest.api.v1.drive.ContentDriveExportRoundTripTest.class,
        com.dotcms.rest.api.v1.drive.ContentDriveExportSelectionModeTest.class,
        com.dotmarketing.portlets.contentlet.transform.ContentMapWidgetFieldRenderTest.class,
        ApiTokenResourceTest.class,
        AuthCredentialPushPublishUtilTest.class,
        com.dotcms.publishing.remote.RemoteReceiverRelationshipsFilterTest.class,
        com.dotcms.rest.ClusterResourceIntegrationTest.class,
        com.dotcms.rest.api.v1.cluster.ClusterNodesResourceIntegrationTest.class,
        com.dotcms.rest.api.v1.system.ConfigurationHelperTest.class,
        com.dotcms.rest.api.v1.container.ContainerResourceDependenciesIntegrationTest.class,
        com.dotmarketing.startup.runonce.Task261103RemoveContainersLegacyPortletFromLayoutsTest.class,
        com.dotmarketing.portlets.templates.business.TemplateAPIFindUsingContainerTest.class,
        com.dotmarketing.startup.runonce.Task261028RemoveSearchLegacyPortletsFromLayoutsTest.class,
        UserDeletionCacheInvalidationTest.class,
        ViewCMSMaintenanceActionTest.class,
        JsModuleImportIntegrationTest.class,
        com.dotcms.rest.api.v1.index.VtlAuditResourceTest.class,
        com.dotcms.content.index.migration.vtl.VtlAuditServiceTest.class,
        com.dotcms.rendering.velocity.WidgetRendererTest.class,
        CMSUserToolTest.class,
        UserJsViewToolTest.class,
        com.dotcms.rest.BundleResourceDeleteResponseTest.class,
        ContentRelationshipsResourceIntegrationTest.class,
        com.dotmarketing.portal.struts.StrutsPathAccessTest.class,
        com.liferay.portal.struts.PortletRequestProcessorAccessTest.class,
        com.dotcms.security.multipart.MultiPartRequestSecurityWebInterceptorTest.class,
        com.dotmarketing.startup.runonce.Task261110PromoteUsersRolesToolsPortletsTest.class,
        com.dotcms.rest.api.v1.temp.TempFileNamingTest.class,
        com.dotcms.content.elasticsearch.business.ESContentletAPIImplTrailingBackslashQueryTest.class,
        com.dotmarketing.webdav.DotWebdavHelperTest.class,
        com.dotcms.enterprise.publishing.remote.handler.UserHandlerTest.class,
        com.dotcms.contenttype.business.StoryBlockReferenceAccessTest.class,
        ContentletCheckinDestinationPermissionTest.class,
        VariantPromotePermissionTest.class
})
public class MainSuite2a {

}
