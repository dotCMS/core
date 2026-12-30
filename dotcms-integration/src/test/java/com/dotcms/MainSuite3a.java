package com.dotcms;

import com.dotcms.ai.api.OpenAIVisionAPIImplTest;
import com.dotcms.ai.util.ContentToStringUtilTest;
import com.dotcms.contenttype.business.StoryBlockValidationTest;
import com.dotcms.contenttype.test.StoryBlockUtilTest;
import com.dotcms.cost.RequestCostReportTest;
import com.dotcms.jitsu.validators.AnalyticsValidatorUtilTest;
import com.dotcms.junit.MainBaseSuite;
import com.dotcms.publisher.business.PublisherQueueJobTest;
import com.dotcms.rest.api.v1.drive.ContentDriveBrowseScopeTest;
import com.dotcms.rest.api.v1.drive.ContentDriveFieldFilterTest;
import com.dotcms.rest.api.v1.drive.ContentDriveHelperContentletAPIComparisonTest;
import com.dotcms.rest.api.v1.drive.ContentDriveKeywordSearchTest;
import com.dotcms.rest.api.v1.drive.ContentDriveLargeCandidateSetTest;
import com.dotcms.rest.api.v1.drive.ContentDriveLiteralTextSearchTest;
import com.dotcms.rest.api.v1.drive.ContentDriveSearchScopeTest;
import com.dotcms.rest.api.v1.drive.ContentDriveLinksTest;
import com.dotcms.rest.api.v1.drive.ContentDriveWorkflowArchiveStepTest;
import com.dotcms.rest.api.v1.drive.ContentDriveWorkflowFilterTest;
import com.dotcms.rest.api.v1.drive.ContentDriveStatusFilterTest;
import com.dotcms.rest.api.v1.layout.LayoutResourceIntegrationTest;
import com.dotcms.rest.api.v1.system.cache.CacheResourceIntegrationTest;
import com.dotcms.rest.api.v1.system.role.RoleResourceIntegrationTest;
import com.dotcms.security.apps.AppsAPIImplTest;
import com.dotcms.security.apps.SecretsStoreConcurrentWriteRaceTest;
import com.dotcms.security.apps.SecretsStoreWipeRegressionTest;
import com.dotcms.telemetry.collectors.MetricTimeoutTest;
import com.dotcms.telemetry.collectors.experiment.CountPagesWithAllEndedExperimentsMetricTypeTest;
import com.dotcms.telemetry.collectors.experiment.CountPagesWithArchivedExperimentsMetricTypeTest;
import com.dotcms.telemetry.collectors.experiment.CountPagesWithDraftExperimentsMetricTypeTest;
import com.dotcms.telemetry.collectors.experiment.CountPagesWithRunningExperimentsMetricTypeTest;
import com.dotcms.telemetry.collectors.experiment.CountPagesWithScheduledExperimentsMetricTypeTest;
import com.dotcms.telemetry.collectors.experiment.CountVariantsInAllArchivedExperimentsMetricTypeTest;
import com.dotcms.telemetry.collectors.experiment.CountVariantsInAllDraftExperimentsMetricTypeTest;
import com.dotcms.telemetry.collectors.experiment.CountVariantsInAllEndedExperimentsMetricTypeTest;
import com.dotcms.telemetry.collectors.experiment.CountVariantsInAllRunningExperimentsMetricTypeTest;
import com.dotcms.telemetry.collectors.experiment.CountVariantsInAllScheduledExperimentsMetricTypeTest;
import com.dotcms.telemetry.collectors.theme.TotalSizeOfFilesPerThemeMetricTypeTest;
import com.dotcms.util.TimeMachineUtilTest;
import com.dotmarketing.business.DeterministicIdentifierAPITest;
import com.dotmarketing.business.SecondaryCategoryPermissionTest;
import com.dotmarketing.db.InodeExistenceCheckIntegrationTest;
import com.dotmarketing.factories.TreeFactoryTest;
import com.dotmarketing.fixtask.tasks.FixTask00090RecreateMissingFoldersInParentPathTest;
import com.dotmarketing.portlets.containers.business.FileAssetContainerPermissionInheritanceTest;
import com.dotmarketing.portlets.contentlet.action.ImportContentletsActionSmokeTest;
import com.dotmarketing.portlets.rules.RuleAPITest;
import com.dotmarketing.startup.runonce.Task230630CreateRunningIdsExperimentFieldIntegrationTest;
import com.dotmarketing.startup.runonce.Task250604UpdateFolderInodesTest;
import com.dotmarketing.startup.runonce.Task250826AddIndexesToUniqueFieldsTableTest;
import com.dotmarketing.startup.runonce.Task251103AddStylePropertiesColumnInMultiTreeTest;
import com.dotmarketing.startup.runonce.Task251212AddVersionColumnIndicesTableTest;
import com.dotmarketing.startup.runonce.Task260206AddUsagePortletToMenuTest;
import com.dotmarketing.startup.runonce.Task260320AddPluginsPortletToMenuTest;
import com.dotmarketing.startup.runonce.Task260407AddBaseTypeColumnToIdentifierTest;
import com.dotmarketing.startup.runonce.Task260505AddPluginsPortletToMenuTest;
import com.dotcms.job.system.event.SystemEventsClusterDeliveryIntegrationTest;
import com.dotcms.job.system.event.SystemEventsCursorIntegrationTest;
import com.dotcms.job.system.event.SystemEventsJobDelegateIntegrationTest;
import com.dotcms.job.system.event.SystemEventsReconciliationIntegrationTest;
import com.dotcms.job.system.event.SystemEventsRetentionIntegrationTest;
import com.dotmarketing.startup.runonce.Task260615AlterClusterIdLengthTest;
import com.dotmarketing.startup.runonce.Task260826CreateSystemEventCursorTableTest;
import org.junit.runner.RunWith;
import org.junit.runners.Suite;

@RunWith(MainBaseSuite.class)
@Suite.SuiteClasses({
    RuleAPITest.class,
    com.dotcms.variant.business.web.CurrentVariantWebInterceptorTest.class,
        DeterministicIdentifierAPITest.class,
    com.dotcms.graphql.datafetcher.ContentletDataFetcherTest.class,
        CountPagesWithAllEndedExperimentsMetricTypeTest.class,
        CountPagesWithArchivedExperimentsMetricTypeTest.class,
        CountPagesWithDraftExperimentsMetricTypeTest.class,
        CountPagesWithRunningExperimentsMetricTypeTest.class,
        CountPagesWithScheduledExperimentsMetricTypeTest.class,
        CountVariantsInAllArchivedExperimentsMetricTypeTest.class,
        CountVariantsInAllDraftExperimentsMetricTypeTest.class,
        CountVariantsInAllEndedExperimentsMetricTypeTest.class,
        CountVariantsInAllRunningExperimentsMetricTypeTest.class,
        CountVariantsInAllScheduledExperimentsMetricTypeTest.class,
    com.dotcms.content.index.migration.drift.JournalAnnotationIntegrationTest.class,
    com.dotcms.rendering.velocity.viewtools.LegacyEsVtlCompatibilityTest.class,
    com.dotmarketing.image.filter.LegacyTruncatedImageIntegrationTest.class,
    com.dotcms.observability.logging.LogLevelEngineIntegrationTest.class,
    com.dotcms.rest.api.v1.system.logger.LoggerResourceIntegrationTest.class,
    com.dotcms.observability.logging.LoggingChangeFactoryIntegrationTest.class,
    com.dotcms.observability.logging.LoggingChangeServiceImplIntegrationTest.class,
    com.dotcms.observability.logging.LoggingStateReconcilerIntegrationTest.class,
        MetricTimeoutTest.class,
        Task230630CreateRunningIdsExperimentFieldIntegrationTest.class,
        TotalSizeOfFilesPerThemeMetricTypeTest.class,
        com.dotmarketing.startup.runonce.Task261112WidenSiteSearchAuditTextColumnsTest.class,
    com.dotmarketing.startup.runonce.Task261201RemoveRetiredAdminToolPortletsFromLayoutsTest.class,
    com.dotmarketing.startup.runonce.Task261202ReplaceLanguagesPortletWithLocalesInLayoutsTest.class,
    com.dotmarketing.startup.runonce.Task261208AddPushedByColumnToPublishingBundleTest.class,
    com.dotmarketing.startup.runonce.Task261209CreateObservabilityLoggingTablesTest.class,
        TimeMachineUtilTest.class,
        Task250604UpdateFolderInodesTest.class,
        com.dotcms.rendering.js.FileJavascriptReaderTest.class,
        FixTask00090RecreateMissingFoldersInParentPathTest.class,
    com.dotcms.adminsite.AdminSiteAPITest.class,
    com.dotcms.ai.rest.AiRateLimitTest.class,
        AnalyticsValidatorUtilTest.class,
        Task250826AddIndexesToUniqueFieldsTableTest.class,
    com.dotcms.rest.api.v1.scheduler.SchedulerJobResourceTest.class,
        SecondaryCategoryPermissionTest.class,
    com.dotmarketing.portlets.workflows.actionlet.PushPublishActionletTest.class,
        RequestCostReportTest.class,
    com.dotcms.contenttype.business.NewFieldSearchMappingTest.class,
    com.dotcms.rest.api.v1.observability.ObservabilityResourceIntegrationTest.class,
    com.dotcms.rest.api.v1.observability.ObservabilityLoggingResourceIntegrationTest.class,
        OpenAIVisionAPIImplTest.class,
    com.dotcms.ai.rest.CompletionsPromptHardeningTest.class,
        com.dotcms.rest.api.v1.container.ContainerResourceCallerPermissionTest.class,
        com.dotcms.rest.api.v1.container.ContainerResourceContentReadAccessTest.class,
        ContentDriveBrowseScopeTest.class,
    com.dotcms.rest.api.v1.drive.ContentDriveExportFilterModeTest.class,
        ContentDriveFieldFilterTest.class,
        ContentDriveHelperContentletAPIComparisonTest.class,
        ContentDriveKeywordSearchTest.class,
        ContentDriveLargeCandidateSetTest.class,
        ContentDriveLiteralTextSearchTest.class,
        ContentDriveSearchScopeTest.class,
        ContentDriveLinksTest.class,
        ContentDriveWorkflowArchiveStepTest.class,
        ContentDriveWorkflowFilterTest.class,
        ContentDriveStatusFilterTest.class,
        AppsAPIImplTest.class,
    com.dotcms.content.index.migration.drift.DriftDatabaseGuardIntegrationTest.class,
    com.dotcms.content.index.migration.drift.DriftQueryPlanIntegrationTest.class,
        com.dotcms.content.elasticsearch.business.ESContentletAPIImplTest.class,
        com.dotcms.rendering.velocity.viewtools.content.util.ContentUtilsTest.class,
    com.dotcms.security.apps.AppsUtilTest.class,
    com.dotcms.browser.BrowserAPIExportTest.class,
        com.dotcms.browser.BrowserAPITest.class,
    com.dotmarketing.portlets.folders.business.FolderSearchPermissionsIT.class,
        com.dotcms.rest.api.v1.content.search.strategies.GlobalSearchAttributeStrategyMatchingTest.class,
    com.dotmarketing.portlets.contentlet.action.ContentImportAccessTest.class,
        com.dotcms.contenttype.test.ContentResourceTest.class,
        com.dotmarketing.portlets.htmlpages.business.render.HTMLPageAssetRenderedAPIImplIntegrationTest.class,
        com.dotcms.contenttype.business.ContentTypeDestroyAPIImplTest.class,
        com.dotcms.rest.api.v1.apps.AppsResourceTest.class,
        Task251103AddStylePropertiesColumnInMultiTreeTest.class,
        StoryBlockValidationTest.class,
        StoryBlockUtilTest.class,
        Task251212AddVersionColumnIndicesTableTest.class,
        Task260206AddUsagePortletToMenuTest.class,
        Task260320AddPluginsPortletToMenuTest.class,
        Task260505AddPluginsPortletToMenuTest.class,
        Task260407AddBaseTypeColumnToIdentifierTest.class,
        Task260615AlterClusterIdLengthTest.class,
        ImportContentletsActionSmokeTest.class,
        TreeFactoryTest.class,
    com.dotmarketing.portlets.contentlet.business.web.UpdatePageTemplatePathJobTest.class,
    com.dotmarketing.portlets.user.ajax.UserAjaxHasUserRolesIntegrationTest.class,
    com.dotcms.rest.api.v1.user.UserResourcePasswordIntegrationTest.class,
    com.dotmarketing.image.vips.VipsTruncatedImageIntegrationTest.class,
    com.dotmarketing.portlets.workflows.ajax.WorkflowAjaxReadAccessIntegrationTest.class,
    com.dotmarketing.portlets.workflows.action.WorkflowTaskAccessTest.class,
    com.dotcms.rendering.velocity.viewtools.XsltToolTest.class,
    com.dotmarketing.portlets.htmlpageasset.business.render.page.PageViewSerializerRelatedContentTest.class,
    com.dotcms.publisher.business.PublishAuditMixedEndpointsTest.class,
        PublisherQueueJobTest.class,
        ContentToStringUtilTest.class,
    com.dotcms.enterprise.publishing.remote.BundleTrustedListRoundTripTest.class,
    com.dotcms.rest.CMSConfigResourceIntegrationTest.class,
        CacheResourceIntegrationTest.class,
    com.dotmarketing.portlets.contentlet.action.ImportContentletsActionTest.class,
        InodeExistenceCheckIntegrationTest.class,
        SecretsStoreWipeRegressionTest.class,
        SecretsStoreConcurrentWriteRaceTest.class,
    com.dotcms.rest.api.v1.system.role.RoleResourceCheckRolesIntegrationTest.class,
        RoleResourceIntegrationTest.class,
    com.dotcms.rest.api.v1.index.ESIndexResourceSiteSearchIntegrationTest.class,
    com.dotmarketing.portlets.workflows.action.EditWorkflowTaskActionTest.class,
    com.dotcms.rest.api.v1.environment.EndpointStatusResourceTest.class,
    com.dotcms.auth.FailedLoginRecordingTest.class,
    com.dotmarketing.common.reindex.FailedReindexRecordsTest.class,
        FileAssetContainerPermissionInheritanceTest.class,

        // System event delivery in a cluster (issue #36827). The migration runs first so the
        // cursor table exists before anything reads it.
        Task260826CreateSystemEventCursorTableTest.class,
        SystemEventsCursorIntegrationTest.class,
        SystemEventsJobDelegateIntegrationTest.class,
        SystemEventsClusterDeliveryIntegrationTest.class,
        SystemEventsReconciliationIntegrationTest.class,
        SystemEventsRetentionIntegrationTest.class,
        com.dotcms.rest.api.v1.portlet.PortletResourceIntegrationTest.class,
        LayoutResourceIntegrationTest.class,
        com.dotmarketing.webdav.DotWebdavTempPathContainmentTest.class,
})

public class MainSuite3a {

}
