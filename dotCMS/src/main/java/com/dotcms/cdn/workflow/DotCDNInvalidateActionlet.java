package com.dotcms.cdn.workflow;

import com.dotcms.cdn.api.DotCDNAPI;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.workflows.actionlet.WorkFlowActionlet;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClassParameter;
import com.dotmarketing.portlets.workflows.model.WorkflowActionFailureException;
import com.dotmarketing.portlets.workflows.model.WorkflowActionletParameter;
import com.dotmarketing.portlets.workflows.model.WorkflowProcessor;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import io.vavr.control.Try;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringTokenizer;

public class DotCDNInvalidateActionlet extends WorkFlowActionlet {

    private enum FailureMode {
        CONTINUE, BLOCK
    }

    private static final long serialVersionUID = 1L;
    private static final String PURGE_CONTENTLET_PARAM = "purgeContentlet";
    private static final String PURGE_URL_PARAM = "purgeUrl";
    private static final String BLOCK_ON_FAILURE_PARAM = "blockOnFailure";

    @Override
    public List<WorkflowActionletParameter> getParameters() {
        final List<WorkflowActionletParameter> params = new ArrayList<>();
        params.add(new WorkflowActionletParameter(PURGE_CONTENTLET_PARAM,
                "Purge Contentlet", "true", false));
        params.add(new WorkflowActionletParameter(PURGE_URL_PARAM,
                "Additional Url(s) to Purge", "", false));
        params.add(new WorkflowActionletParameter(BLOCK_ON_FAILURE_PARAM,
                "Block on Failure", "false", false));
        return params;
    }

    @Override
    public String getName() {
        return "dotCDN Purge";
    }

    @Override
    public String getHowTo() {
        return "<strong>URL(s) to purge:</strong> can be set to specific url(s) to be purged. "
                + "Use comma (,) as a delimiter.</br>"
                + "<strong>Purge Contentlet:</strong> It creates a list of patterns that should "
                + "be purged using the $contentlet object."
                + "e.g. /dA/$contentlet.identifier/* or /dA/$contentlet.shortyInode/*</br>"
                + "<strong>Block on Failure:</strong> Defaults to false. When true, waits for the purge "
                + "and fails the workflow if it fails.";
    }

    /**
     * Purges the contentlet's CDN URLs and identifier tags, plus any extra URLs set on the action.
     * By default, purges run asynchronously and failures are logged. Block on Failure waits for
     * the purge and fails the workflow on configuration errors or unsuccessful purge results.
     *
     * <p>The action runs inside the workflow's transaction, and a purge sent before the commit
     * lets the CDN fetch the old content again and cache it. The default purge is therefore
     * registered as a commit listener: it is sent only once the transaction commits, never if it
     * rolls back, and at commit it is handed to a background thread so the remote call does not
     * hold up the committing thread. A blocking purge must report its result before the workflow
     * continues, so it runs inside the transaction and keeps that window.
     *
     * @param processor the {@link WorkflowProcessor} holding the contentlet the action runs on
     * @param params whether to purge the contentlet, extra URLs, and whether to block on failure
     * @throws WorkflowActionFailureException if Block on Failure is enabled and the purge fails
     */
    @Override
    public void executeAction(WorkflowProcessor processor,
            Map<String, WorkflowActionClassParameter> params)
            throws WorkflowActionFailureException {

        final boolean blockOnFailure = Try.of(() -> Boolean.parseBoolean(
                params.get(BLOCK_ON_FAILURE_PARAM).getValue().trim())).getOrElse(false);

        try {
            final Contentlet contentlet = processor.getContentlet();
            final String purgeUrls = params.get(PURGE_URL_PARAM).getValue();
            final String purgeContentlet = Try.of(() -> params.get(PURGE_CONTENTLET_PARAM).getValue())
                    .getOrNull();

            // Blocking mode must observe the purge result before the workflow continues.
            if (blockOnFailure) {
                purge(contentlet, purgeUrls, purgeContentlet, FailureMode.BLOCK);
                return;
            }

            final Runnable purgeTask = () -> Try.run(() -> purge(contentlet, purgeUrls,
                    purgeContentlet, FailureMode.CONTINUE))
                    .onFailure(e -> Logger.warn(this, "CDN purge failed; workflow is unaffected", e));

            HibernateUtil.addCommitListenerNoThrow(() -> {
                // Submission happens after executeAction returns, outside its catch block.
                try {
                    DotConcurrentFactory.getInstance().getSubmitter().submit(purgeTask);
                } catch (final RuntimeException e) {
                    Logger.warn(this, "Unable to schedule CDN purge after commit", e);
                }
            });
        } catch (Exception e) {
            if (blockOnFailure) {
                throw new WorkflowActionFailureException("CDN purge failed", e);
            }

            Logger.warn(this.getClass().getName(),
                    "Unable to schedule CDN purge; workflow will continue", e);
        }
    }

    private void purge(final Contentlet contentlet, final String purgeUrls, final String purgeContentlet,
            final FailureMode failureMode) throws Exception {
        final Host host = APILocator.getHostAPI()
                .find(contentlet.getHost(), APILocator.systemUser(), false);
        if (host == null) {
            throw new WorkflowActionFailureException("CDN purge failed: contentlet host not found");
        }

        if (!DotCDNAPI.isConfigured(host)) {
            if (failureMode == FailureMode.BLOCK) {
                throw new WorkflowActionFailureException(
                        "dotCDN not configured for host: " + host.getHostname());
            }

            Logger.debug(this.getClass().getName(),
                    "dotCDN not configured for host: " + host.getHostname() + ", skipping");
            return;
        }

        final DotCDNAPI cdnApi = DotCDNAPI.api(host);
        final List<String> urlsToPurge = parseUrlsParam(purgeUrls);
        final boolean isPurgeContentlet = Try.of(() -> Boolean.parseBoolean(purgeContentlet.trim()))
                .getOrElse(true);

        Logger.debug(this, () -> "dotCDN purge for contentlet " + contentlet.getIdentifier()
                + ", purge the contentlet itself: " + isPurgeContentlet);
        final boolean purged = isPurgeContentlet
                ? cdnApi.invalidateContentlet(contentlet, urlsToPurge)
                : cdnApi.invalidateRelatedPages(contentlet, urlsToPurge);
        if (!purged) {
            throw new WorkflowActionFailureException(
                    "CDN purge incomplete for contentlet: " + contentlet.getIdentifier());
        }
    }

    private List<String> parseUrlsParam(final String urlsParam) {
        final List<String> urls = new ArrayList<>();
        if (urlsParam == null) {
            return urls;
        }
        final StringTokenizer st = new StringTokenizer(urlsParam, ",");
        while (st.hasMoreTokens()) {
            urls.add(st.nextToken().trim());
        }
        urls.removeIf(UtilMethods::isEmpty);
        return urls;
    }
}
