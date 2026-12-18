package com.dotcms.cdn.viewtool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.dotcms.cdn.CDNConstants;
import com.dotcms.security.apps.AppSecrets;
import com.dotcms.security.apps.AppsAPI;
import com.dotcms.security.apps.Secret;
import com.dotcms.security.apps.Type;
import com.dotmarketing.business.APILocator;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * Unit tests for {@link DotCDNTool#cdnify(String)}. The URL it returns is written into pages, so
 * it must be absolute (a bare domain would be read as a relative path) and must not carry a
 * double slash when the domain is configured with a trailing one.
 */
class DotCDNToolTest {

    @Test
    void cdnify_domainWithoutSchemeOrWithTrailingSlash_givesOneAbsoluteUrl() throws Exception {
        assertEquals("https://cdn.example.com/a.png", cdnify("cdn.example.com", "/a.png"));
        assertEquals("https://cdn.example.com/a.png", cdnify("cdn.example.com/", "/a.png"));
        assertEquals("https://cdn.example.com/a.png", cdnify("https://cdn.example.com/", "/a.png"));
        assertEquals("http://cdn.example.com/a.png", cdnify("http://cdn.example.com", "/a.png"));
    }

    @Test
    void skipsUnusableDomainOrUrl() throws Exception {
        assertEquals("https://other.example/a.png",
                cdnify("cdn.example.com", "https://other.example/a.png"));
        assertEquals("a.png", cdnify("cdn.example.com", "a.png"));
        assertEquals("/a.png", cdnify(null, "/a.png"));
        assertEquals("/a.png", cdnify("  ", "/a.png"));
    }

    private static String cdnify(final String cdnDomain, final String fileUrl) throws Exception {
        final AppSecrets appSecrets = mock(AppSecrets.class);
        when(appSecrets.getSecrets()).thenReturn(cdnDomain == null ? Map.of() : Map.of(CDNConstants.DOT_CDN_DOMAIN,
                Secret.builder().withValue(cdnDomain).withHidden(false).withType(Type.STRING)
                        .build()));
        final AppsAPI appsAPI = mock(AppsAPI.class);
        when(appsAPI.getSecrets(eq(CDNConstants.DOT_CDN_APP_KEY), anyBoolean(), any(), any()))
                .thenReturn(Optional.of(appSecrets));
        try (MockedStatic<APILocator> apiLocator = mockStatic(APILocator.class)) {
            apiLocator.when(APILocator::getAppsAPI).thenReturn(appsAPI);
            return new DotCDNTool().cdnify(fileUrl);
        }
    }
}
