package com.dotcms.cdn.viewtool;

import java.util.Optional;
import javax.servlet.http.HttpServletRequest;
import org.apache.velocity.tools.view.context.ViewContext;
import org.apache.velocity.tools.view.tools.ViewTool;
import com.dotcms.cdn.CDNConstants;
import com.dotcms.cdn.api.DotCDNAPI;
import com.dotcms.security.apps.AppSecrets;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.web.WebAPILocator;
import io.vavr.Lazy;
import io.vavr.control.Try;

public class DotCDNTool implements ViewTool {

    private HttpServletRequest request;
    private Host host;

    private final Lazy<Optional<AppSecrets>> appSecrets = Lazy.of(() ->
            Try.of(() -> APILocator.getAppsAPI()
                    .getSecrets(CDNConstants.DOT_CDN_APP_KEY, true, host, APILocator.systemUser()))
                    .getOrElse(Optional.empty()));

    @Override
    public void init(Object initData) {
        this.request = ((ViewContext) initData).getRequest();
        this.host = WebAPILocator.getHostWebAPI().getCurrentHostNoThrow(this.request);
    }

    /**
     * Creates the full url where the file lives in the cdn. A local path such as
     * {@code /images/a.png} is placed on the configured CDN domain (see
     * {@link DotCDNAPI#baseUrl(String)}); anything else, or any url when dotCDN is not configured,
     * is returned unchanged.
     *
     * @param fileUrl the local path of the file
     * @return the absolute url of the file on the CDN, or {@code fileUrl} unchanged
     */
    public String cdnify(final String fileUrl) {
        if (fileUrl == null || fileUrl.contains("//") || !fileUrl.startsWith("/")) {
            return fileUrl;
        }

        return appSecrets.get()
                .map(config -> config.getSecrets().get(CDNConstants.DOT_CDN_DOMAIN))
                .map(secret -> secret.getString())
                .filter(domain -> !domain.isBlank())
                .map(domain -> DotCDNAPI.baseUrl(domain) + fileUrl)
                .orElse(fileUrl);
    }
}
