package com.dotcms.system.event.local.business;

import com.dotcms.ai.listener.AIAppListener;
import com.dotcms.analytics.listener.AnalyticsAppListener;
import com.dotcms.analytics.listener.ContentAnalyticsAppListener;
import com.dotcms.config.DotInitializer;
import com.dotcms.content.elasticsearch.business.event.ContentletCheckinEvent;
import com.dotcms.graphql.listener.ContentTypeAndFieldsModsListeners;
import com.dotcms.jobs.business.api.events.JobCompletedEvent;
import com.dotcms.jobs.business.api.events.JobFailedEvent;
import com.dotcms.publishing.listener.PushPublishKeyResetEventListener;
import com.dotcms.rendering.velocity.services.MacroCacheRefresherJob;
import com.dotcms.rest.api.v1.asset.bulkdelete.FolderBulkDeleteCompletionListener;
import com.dotcms.rest.api.v1.asset.bulkduplicate.FolderBulkDuplicateCompletionListener;
import com.dotcms.rest.api.v1.asset.bulkupload.BulkUploadCompletionListener;
import com.dotcms.rest.api.v1.content.dotimport.ImportContentletsCompletionListener;
import com.dotcms.rest.api.v1.content.bulkrefresh.BulkRefreshCompletionListener;
import com.dotcms.cdi.CDIUtils;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.logging.ChangeLoggerLevelEventSubscriber;
import com.dotcms.observability.logging.LoggingStateChangedEvent;
import com.dotcms.observability.logging.LoggingStateReconciler;
import com.dotcms.rest.api.v1.system.logger.ChangeLoggerLevelEvent;
import com.dotcms.security.apps.AppSecretSavedEvent;
import com.dotcms.security.apps.AppsKeyResetEventListener;
import com.dotcms.system.event.local.model.EventSubscriber;
import com.dotcms.system.event.local.type.security.CompanyKeyResetEvent;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.containers.business.ContainerStructureFinderStrategyResolver;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.portlets.folders.business.ApplicationContainerFolderListener;
import com.dotmarketing.portlets.folders.business.ApplicationTemplateFolderListener;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.workflows.business.UnassignedWorkflowContentletCheckinListener;
import com.dotmarketing.util.Constants;
import com.dotmarketing.util.Logger;
import com.liferay.portal.model.User;

import java.util.List;

/**
 * Initializer class that allow us to register Local System Events subscribers
 *
 * @author Jonathan Gamba 7/28/17
 */
public class LocalSystemEventSubscribersInitializer implements DotInitializer {

    /**
     * Subscribes the handlers that apply a logging change made on another node. While the Observability feature is
     * off this is main's handler, {@link Logger#onChangeLoggerLevelEventHandler}, and nothing else; while it is on,
     * the level engine's subscribers.
     *
     * @param api the local system events API to subscribe on
     */
    static void subscribeLoggerLevelHandlers(final LocalSystemEventsAPI api) {

        if (!ObservabilityFeature.isEnabled()) {
            api.subscribe(ChangeLoggerLevelEvent.class, new EventSubscriber<ChangeLoggerLevelEvent>() {

                @Override
                public String getId() {
                    return Logger.class.getName();
                }

                @Override
                public void notify(final ChangeLoggerLevelEvent event) {

                    Logger.onChangeLoggerLevelEventHandler(event);
                }
            });
            return;
        }

        // Kept for rolling upgrades only: an older node still sends this event. It is applied as a transient
        // layer of the level engine, never on a single logger instance.
        api.subscribe(ChangeLoggerLevelEvent.class, new ChangeLoggerLevelEventSubscriber());

        // Another node changed the logging state: re-read it. The reconciler is looked up when the event arrives.
        api.subscribe(LoggingStateChangedEvent.class, new EventSubscriber<LoggingStateChangedEvent>() {

            @Override
            public String getId() {
                return LoggingStateReconciler.class.getName();
            }

            @Override
            public void notify(final LoggingStateChangedEvent event) {
                CDIUtils.getBean(LoggingStateReconciler.class).ifPresent(r -> r.onEvent(event));
            }
        });
    }

    @Override
    public void init() {



        APILocator.getLocalSystemEventsAPI().subscribe(new ContentTypeAndFieldsModsListeners());
        APILocator.getLocalSystemEventsAPI().subscribe(ContainerStructureFinderStrategyResolver.getInstance());

        this.initApplicationContainerFolderListener();
        this.initApplicationTemplateFolderListener();

        APILocator.getLocalSystemEventsAPI().subscribe(ContentletCheckinEvent.class,  UnassignedWorkflowContentletCheckinListener.getInstance());

        APILocator.getLocalSystemEventsAPI().subscribe(CompanyKeyResetEvent.class,    PushPublishKeyResetEventListener.INSTANCE.get());

        APILocator.getLocalSystemEventsAPI().subscribe(CompanyKeyResetEvent.class,    AppsKeyResetEventListener.INSTANCE.get());

        subscribeLoggerLevelHandlers(APILocator.getLocalSystemEventsAPI());

        APILocator.getLocalSystemEventsAPI().subscribe(APILocator.getTemplateAPI());
        APILocator.getLocalSystemEventsAPI().subscribe(APILocator.getContainerAPI());

        APILocator.getLocalSystemEventsAPI().subscribe(AppSecretSavedEvent.class, AnalyticsAppListener.Instance.get());
        APILocator.getLocalSystemEventsAPI().subscribe(AppSecretSavedEvent.class, AIAppListener.Instance.get());
        APILocator.getLocalSystemEventsAPI().subscribe(AppSecretSavedEvent.class, ContentAnalyticsAppListener.Instance.get());

        // Tells whoever submitted a bulk content reindex that it finished. Registered here rather than
        // self-subscribing from a CDI @PostConstruct: nothing injects that class, and CDI beans are lazy,
        // so it would never have been constructed and completion would never have been reported.
        APILocator.getLocalSystemEventsAPI().subscribe(JobCompletedEvent.class,
                new BulkRefreshCompletionListener());

        // Same registration for the same reason: nothing injects this listener, so as a CDI bean it
        // would never be constructed and a finished bulk upload would tell nobody — silently.
        APILocator.getLocalSystemEventsAPI().subscribe(JobCompletedEvent.class,
                new BulkUploadCompletionListener());

        // Same registration, same reason (#37063): nothing injects this listener, so as a CDI
        // bean it would never be constructed and a finished bulk folder delete would tell nobody.
        APILocator.getLocalSystemEventsAPI().subscribe(JobCompletedEvent.class,
                new FolderBulkDeleteCompletionListener());

        // The same for a bulk folder duplication (#37062): registered here, not as a CDI bean,
        // for the same reason as the delete listener above.
        APILocator.getLocalSystemEventsAPI().subscribe(JobCompletedEvent.class,
                new FolderBulkDuplicateCompletionListener());

        // A content import job (#37896) ends with JobCompletedEvent when it finishes and with only
        // JobFailedEvent when it throws, so one listener takes both. Registered here for the same
        // reason as the listeners above: nothing injects it, so as a CDI bean it would never run.
        final ImportContentletsCompletionListener importCompletionListener =
                new ImportContentletsCompletionListener();
        APILocator.getLocalSystemEventsAPI().subscribe(JobCompletedEvent.class,
                importCompletionListener);
        APILocator.getLocalSystemEventsAPI().subscribe(JobFailedEvent.class,
                importCompletionListener);

        this.initDotVelocityMacrosVtlFiles();
    }

    private void initDotVelocityMacrosVtlFiles() {

        APILocator.getFileAssetAPI().subscribeFileListener(new MacroCacheRefresherJob(),
                "dot_velocity_macros.*"); // handles the dot_velocity_macros.vtl
    }

    public void initApplicationContainerFolderListener() {

        try {

            final User user  = APILocator.systemUser();
            final List<Host> hosts = APILocator.getHostAPI().findAllFromDB(user,
                    HostAPI.SearchType.INCLUDE_SYSTEM_HOST);
            final ApplicationContainerFolderListener listener = new ApplicationContainerFolderListener();
            for (final Host host : hosts) {

                final Folder appContainerFolder = APILocator.getFolderAPI().findFolderByPath(Constants.CONTAINER_FOLDER_PATH,
                        host, user, false);

                APILocator.getFolderAPI().subscribeFolderListener(appContainerFolder, listener,
                        childName -> null != childName && childName.endsWith(Constants.VELOCITY_FILE_EXTENSION));
            }
        } catch (DotDataException | DotSecurityException e) {

            Logger.error(this, "Could not init the: " +
                    ApplicationContainerFolderListener.class.getName() + ", msg: " + e.getMessage(), e);
        }
    }

    public void initApplicationTemplateFolderListener() {

        try {

            final User user  = APILocator.systemUser();
            final List<Host> hosts = APILocator.getHostAPI().findAllFromDB(user,
                    HostAPI.SearchType.INCLUDE_SYSTEM_HOST);
            final ApplicationTemplateFolderListener listener = new ApplicationTemplateFolderListener();
            for (final Host host : hosts) {

                final Folder appTemplateFolder = APILocator.getFolderAPI().findFolderByPath(Constants.TEMPLATE_FOLDER_PATH,
                        host, user, false);

                APILocator.getFolderAPI().subscribeFolderListener(appTemplateFolder, listener,
                        childName -> null != childName && (childName.endsWith(Constants.VELOCITY_FILE_EXTENSION) || childName.endsWith(Constants.JSON_FILE_EXTENSION)));
            }
        } catch (DotDataException | DotSecurityException e) {

            Logger.error(this, "Could not init the: " +
                    ApplicationTemplateFolderListener.class.getName() + ", msg: " + e.getMessage(), e);
        }
    }

}
