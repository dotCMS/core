package com.dotcms.ai.listener;

import com.dotcms.ai.api.EmbeddingsAPI;
import com.dotcms.ai.app.AppConfig;
import com.dotcms.ai.app.ConfigService;
import com.dotcms.ai.db.EmbeddingsDTO;
import com.dotcms.ai.exception.DotAIAppConfigDisabledException;
import com.dotcms.content.elasticsearch.business.event.ContentletArchiveEvent;
import com.dotcms.content.elasticsearch.business.event.ContentletDeletedEvent;
import com.dotcms.content.elasticsearch.business.event.ContentletPublishEvent;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.business.WrapInTransaction;
import com.dotcms.system.event.local.model.Subscriber;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.ContentletListener;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.json.JSONObject;
import io.vavr.control.Try;

import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;

import static com.dotcms.ai.db.EmbeddingsDTO.ALL_INDICES;

/**
 * This class listens to various contentlet events and performs actions based on those events.
 * It implements the ContentletListener interface and overrides its methods to provide custom functionality.
 * The class uses a LoadingCache to store and retrieve configuration JSON objects for different hosts.
 * It also provides methods to add contentlets to indexes and delete them from indexes based on certain conditions.
 */
public class EmbeddingContentListener implements ContentletListener<Contentlet> {

    @Override
    public String getId() {
        return getClass().getCanonicalName();
    }

    @Override
    public void onModified(final ContentletPublishEvent<Contentlet> contentletPublishEvent) {
        final Contentlet contentlet = contentletPublishEvent.getContentlet();
        if (contentletPublishEvent.isPublish()) {
            logEvent("onModified - PublishEvent:true ", contentlet);
        } else {
            logEvent("onModified - PublishEvent:false ", contentlet);
            deleteFromIndexes(contentlet);
        }
    }

    @Subscriber
    public void onPublish(final ContentletPublishEvent<Contentlet> contentletPublishEvent) {
        final Contentlet contentlet = contentletPublishEvent.getContentlet();
        if (contentletPublishEvent.isPublish()) {
            logEvent("onPublish - PublishEvent:true", contentlet);
            addToIndexesIfNeeded(contentlet);
        } else {
            logEvent("onPublish - PublishEvent:false", contentlet);
            deleteFromIndexes(contentlet);
        }
    }

    @Subscriber
    @Override
    public void onArchive(final ContentletArchiveEvent<Contentlet> contentletArchiveEvent) {
        final Contentlet contentlet = contentletArchiveEvent.getContentlet();
        logEvent("onArchive", contentlet);
        deleteFromIndexes(contentlet);
    }

    @Subscriber
    @Override
    public void onDeleted(final ContentletDeletedEvent<Contentlet> contentletDeletedEvent) {
        final Contentlet contentlet = contentletDeletedEvent.getContentlet();
        logEvent("onDeleted", contentlet);
        deleteFromIndexes(contentlet);
    }

    private Host resolveHost(final String hostId) {
        return Try
                .of(() -> APILocator.getHostAPI().find(hostId, APILocator.systemUser(), false))
                .getOrElse(APILocator.systemHost());
    }

    private AppConfig getAppConfig(final String hostId) {
        final AppConfig appConfig = ConfigService.INSTANCE.config(resolveHost(hostId));
        if (!appConfig.isEnabled()) {
            appConfig.debugLogger(
                    getClass(),
                    () -> "dotAI is not enabled since no API urls or API key found in app config");
            throw new DotAIAppConfigDisabledException("App dotAI config without API urls or API key");
        }

        return appConfig;
    }

    /**
     * JSONObject that has a list of indexes and the content types that should be indexed in them.
     *
     * @param hostId the host id
     * @return
     */
    private JSONObject getConfigJson(final String hostId) {
        return Try
                .of(() -> new JSONObject(getAppConfig(hostId).getListenerIndexer()))
                .onFailure(e -> Logger.debug(getClass(), () -> "error in json config from app: " + e.getMessage()))
                .getOrElse(new JSONObject());
    }

    /**
     * Adds the content to the embeddings index based on the JSON configuration in the app.  The JSON key is the
     * indexName and the property is a comma or br delimited string of contentType.field to index
     *
     * @param contentlet
     */
    @WrapInTransaction
    private void addToIndexesIfNeeded(final Contentlet contentlet) {
        final String contentType = contentlet.getContentType().variable();
        if (contentType == null) {
            return;
        }

        try {
            final Host host = resolveHost(contentlet.getHost());
            final JSONObject config = getConfigJson(contentlet.getHost());

            for (final Entry<String, Object> entry : (Set<Entry<String, Object>>) config.entrySet()) {
                final String indexName = entry.getKey();
                final EmbeddingsAPI embeddingsAPI = APILocator.getDotAIAPI().getEmbeddingsAPI(host);
                final Map<String, List<Field>> typesAndFields =
                        embeddingsAPI.parseTypesAndFields((String) entry.getValue());
                typesAndFields.entrySet()
                        .stream()
                        .filter(typeFields -> contentType.equalsIgnoreCase(typeFields.getKey()))
                        .forEach(e -> embeddingsAPI.generateEmbeddingsForContent(
                                        contentlet,
                                        e.getValue(),
                                        indexName));
            }
        } catch (final Exception e) {
            Logger.error(getClass(), "Error adding content to embeddings index: " + e.getMessage(), e);
            throw new DotRuntimeException("Error adding content to embeddings index: " + e.getMessage(), e);
        }
    }

    /**
     * If a contentlet is unpublished, we delete it from the dot_embeddings no matter what index it is part of
     * @param contentlet
     */
    @WrapInTransaction
    private void deleteFromIndexes(final Contentlet contentlet) {
        try {
            final Host host = resolveHost(contentlet.getHost());
            getConfigJson(contentlet.getHost());

            final EmbeddingsDTO dto = new EmbeddingsDTO.Builder()
                    .withIdentifier(contentlet.getIdentifier())
                    .withLanguage(contentlet.getLanguageId())
                    .withIndexName(ALL_INDICES)
                    .build();
            APILocator.getDotAIAPI().getEmbeddingsAPI(host).deleteEmbedding(dto);
        } catch (final Exception e) {
            Logger.error(getClass(), "Error deleting content from embeddings index: " + e.getMessage(), e);
            throw new DotRuntimeException("Error deleting content from embeddings index: " + e.getMessage(), e);
        }
    }

    /**
     * Logs the event type and the contentlet title and identifier.
     * @param eventType
     * @param contentlet
     */
    private void logEvent(final String eventType, final Contentlet contentlet) {
        Logger.debug(
                getClass().getCanonicalName(),
                "GOT " + eventType + " for content: " + contentlet.getTitle() + " id:" + contentlet.getIdentifier());
    }

}
