package com.dotcms.rest.api.v1.company;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.adminsite.AdminSiteAPI;
import com.dotcms.company.CompanyAPI;
import com.dotcms.contenttype.model.type.DotAssetContentType;
import com.dotcms.storage.model.Metadata;
import com.dotcms.variant.VariantAPI;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.business.VersionableAPI;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.ContentletVersionInfo;
import com.liferay.portal.ejb.CompanyManagerUtil;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the license parsing and the stock login logo lookup in
 * {@link CompanyConfigHelper}.
 *
 * @author hassandotcms
 */
class CompanyConfigHelperTest {

    private static final String STOCK_ID = "a083e942-5fb0-47ef-9619-6f8f40593474";
    private static final String STOCK_SHA =
            "6f59e8d34e7b67b14948f228110f14ef13bf2f19d949dc19ea3da08cd7ef74d0";
    private static final String LIVE_INODE = "52f6c0e2-7978-483b-a0a2-c589044db9e7";
    /** The dotCMS logo the demo starter ships, under the same identifier in every version. */
    private static final String DEMO_ID = "164bf10d3ef4fdf363d39011e8cab4f4";
    private static final String DEMO_SHA =
            "bda7de8199f4b9fe90b4e2a3ab5755eba44cbb06c64d3f63d0a12470c890016e";
    private static final String DEMO_INODE = "59039fbf-f823-4f8c-97f0-431a603c3068";

    /**
     * The header values are read from the license file, trimmed, and the title carries the
     * license version.
     */
    @Test
    void parseLicenseInfo_readsHeaderValuesAndVersion() {
        final String text = "Licensor:             dotCMS LLC\n\n"
                + "Change Date:     Four years from August 01, 2025\n\n"
                + "Change License:  GNU General Public License (GPL) v3\n\n"
                + "Business Source License 1.1\n\nTerms...";

        final LicenseInfoView info = CompanyConfigHelper.parseLicenseInfo(text);

        assertEquals("dotCMS Business Source License 1.1", info.title());
        assertEquals("dotCMS LLC", info.licensor());
        assertEquals("Four years from August 01, 2025", info.changeDate());
        assertEquals("GNU General Public License (GPL) v3", info.changeLicense());
        assertEquals(text, info.text());
    }

    /**
     * When the file can't be read, the fallback sentence still gives a usable response.
     */
    @Test
    void parseLicenseInfo_fallbackText_givesDefaultTitleAndNullFields() {
        final String fallback = "Please see the LICENSE file in the root directory of the dotCMS "
                + "git hub repo: https://github.com/dotCMS/core/blob/main/LICENSE";

        final LicenseInfoView info = CompanyConfigHelper.parseLicenseInfo(fallback);

        assertEquals("dotCMS Business Source License", info.title());
        assertNull(info.licensor());
        assertNull(info.changeDate());
        assertNull(info.changeLicense());
        assertEquals(fallback, info.text());
    }

    /** Supplies distinct stored and effective URLs so the tests can detect a mix-up. */
    private CompanyConfigHelper brandingHelper(final Company company) {
        final CompanyAPI companyAPI = mock(CompanyAPI.class);
        when(companyAPI.getDefaultCompany()).thenReturn(company);
        when(company.getCompanyId()).thenReturn("dotcms.org");
        when(company.getName()).thenReturn("Sample Company");
        when(company.getEmailAddress()).thenReturn("admin@example.com");
        when(company.getMx()).thenReturn("example.com");
        when(company.getPortalURL()).thenReturn("https://admin.example.com");
        when(company.getOldPortalURL()).thenReturn("https://legacy.example.com");
        return new CompanyConfigHelper(companyAPI, contentletAPI,
                versionableAPI, permissionAPI, mock(UserAPI.class));
    }

    /** Only a configured admin URL locks the stored portal URL. */
    @Test
    void brandingReadsStoredUrl() {
        final CompanyConfigHelper config = brandingHelper(mock(Company.class));
        final AdminSiteAPI adminSite = mock(AdminSiteAPI.class);
        final User user = mock(User.class);
        try (var locator = mockStatic(APILocator.class)) {
            locator.when(APILocator::getAdminSiteAPI).thenReturn(adminSite);
            final CompanyConfigView editable = config.getCompanyConfig(user);
            assertNull(editable.adminSiteURL());
            assertEquals("https://legacy.example.com", editable.portalURL());

            when(adminSite.isAdminSiteConfigured()).thenReturn(true);
            final CompanyConfigView locked = config.getCompanyConfig(user);
            assertEquals("https://admin.example.com", locked.adminSiteURL());
            assertEquals("https://legacy.example.com", locked.portalURL());
        }
    }

    /** A stale branding form cannot overwrite the fallback after an admin URL is configured. */
    @Test
    void saveKeepsLockedPortalUrl() {
        final Company company = mock(Company.class);
        when(company.clone()).thenReturn(mock(Company.class));
        final CompanyConfigHelper config = brandingHelper(company);
        final AdminSiteAPI adminSite = mock(AdminSiteAPI.class);
        when(adminSite.isAdminSiteConfigured()).thenReturn(true);
        final var form = new CompanyBasicInfoForm("localhost", "new@example.com", null,
                "#112233", "#445566", null, null, null, null);

        try (var locator = mockStatic(APILocator.class);
             var manager = mockStatic(CompanyManagerUtil.class)) {
            locator.when(APILocator::getAdminSiteAPI).thenReturn(adminSite);
            config.saveBasicInfo(form, mock(User.class));

            verify(company, never()).setPortalURL(form.getPortalURL());
            verify(company).setEmailAddress(form.getEmailAddress());
            manager.verify(() -> CompanyManagerUtil.updateCompany(company));
        }
    }

    // ==================== Stock login logo ====================

    private ContentletAPI contentletAPI;
    private VersionableAPI versionableAPI;
    private PermissionAPI permissionAPI;
    private Contentlet live;
    private ContentletVersionInfo versionInfo;
    private User anonymous;
    private User systemUser;
    private CompanyConfigHelper helper;

    /**
     * Stubs a stock logo that passes every check; each test breaks one of them.
     */
    @BeforeEach
    void stubStockLogo() throws Exception {
        contentletAPI = mock(ContentletAPI.class);
        versionableAPI = mock(VersionableAPI.class);
        permissionAPI = mock(PermissionAPI.class);
        final UserAPI userAPI = mock(UserAPI.class);
        systemUser = mock(User.class);
        anonymous = mock(User.class);
        when(userAPI.getSystemUser()).thenReturn(systemUser);
        when(userAPI.getAnonymousUser()).thenReturn(anonymous);

        versionInfo = versionInfo(1L, LIVE_INODE);
        stubVersions(versionInfo);

        live = mock(Contentlet.class);
        when(contentletAPI.find(LIVE_INODE, systemUser, false)).thenReturn(live);
        when(permissionAPI.doesUserHavePermission(live, PermissionAPI.PERMISSION_READ,
                anonymous, true)).thenReturn(true);
        stubFile(STOCK_SHA, "company_logo.png");

        helper = new CompanyConfigHelper(mock(CompanyAPI.class), contentletAPI,
                versionableAPI, permissionAPI, userAPI);
    }

    private static ContentletVersionInfo versionInfo(final long lang, final String liveInode) {
        final ContentletVersionInfo info = new ContentletVersionInfo();
        info.setIdentifier(STOCK_ID);
        info.setLang(lang);
        info.setWorkingInode(LIVE_INODE);
        info.setLiveInode(liveInode);
        return info;
    }

    private void stubVersions(final ContentletVersionInfo... infos) throws Exception {
        when(versionableAPI.findContentletVersionInfos(STOCK_ID, VariantAPI.DEFAULT_VARIANT.name()))
                .thenReturn(List.of(infos));
    }

    private void stubFile(final String sha256, final String name) throws Exception {
        when(live.getBinaryMetadata(DotAssetContentType.ASSET_FIELD_VAR)).thenReturn(
                new Metadata(DotAssetContentType.ASSET_FIELD_VAR,
                        Map.<String, Serializable>of("sha256", sha256, "name", name)));
    }

    /**
     * A published, anonymously readable stock logo gives its {@code /dA} path, the same on
     * every call.
     */
    @Test
    void findStockLoginLogoPath_found_returnsDotAssetPath() throws Exception {
        final Optional<String> expected =
                Optional.of("/dA/" + STOCK_ID + "/asset/company_logo.png");

        assertEquals(expected, helper.findStockLoginLogoPath());
        assertEquals(expected, helper.findStockLoginLogoPath());
    }

    /**
     * The path uses the file name the published version actually has.
     */
    @Test
    void findStockLoginLogoPath_renamedFile_pathUsesActualName() throws Exception {
        stubFile(STOCK_SHA, "renamed.png");

        assertEquals(Optional.of("/dA/" + STOCK_ID + "/asset/renamed.png"),
                helper.findStockLoginLogoPath());
    }

    /**
     * No content with the stock identifier gives no path.
     */
    @Test
    void findStockLoginLogoPath_missing_returnsEmpty() throws Exception {
        stubVersions();

        assertEquals(Optional.empty(), helper.findStockLoginLogoPath());
    }

    /**
     * When only another language is published, that version is used, whatever order the
     * versions come back in.
     */
    @Test
    void findStockLoginLogoPath_publishedInOtherLanguageOnly_isFound() throws Exception {
        final ContentletVersionInfo published = versionInfo(2L, LIVE_INODE);
        stubVersions(versionInfo(1L, null), published);

        assertEquals(Optional.of("/dA/" + STOCK_ID + "/asset/company_logo.png"),
                helper.findStockLoginLogoPath());
    }

    /**
     * An archived stock logo gives no path.
     */
    @Test
    void findStockLoginLogoPath_archived_returnsEmpty() throws Exception {
        versionInfo.setDeleted(true);

        assertEquals(Optional.empty(), helper.findStockLoginLogoPath());
    }

    /**
     * A stock logo with no published version gives no path.
     */
    @Test
    void findStockLoginLogoPath_notPublished_returnsEmpty() throws Exception {
        versionInfo.setLiveInode(null);

        assertEquals(Optional.empty(), helper.findStockLoginLogoPath());
    }

    /**
     * A stock logo the anonymous user can't read gives no path, since the login page couldn't
     * load it.
     */
    @Test
    void findStockLoginLogoPath_anonymousCannotRead_returnsEmpty() throws Exception {
        when(permissionAPI.doesUserHavePermission(live, PermissionAPI.PERMISSION_READ,
                anonymous, true)).thenReturn(false);

        assertEquals(Optional.empty(), helper.findStockLoginLogoPath());
    }

    /**
     * A stock logo whose file is not the stock dotCMS image gives no path.
     */
    @Test
    void findStockLoginLogoPath_otherFile_returnsEmpty() throws Exception {
        stubFile("0000000000000000000000000000000000000000000000000000000000000000",
                "company_logo.png");

        assertEquals(Optional.empty(), helper.findStockLoginLogoPath());
    }

    /**
     * Stubs the demo starter's dotCMS logo as published and readable by anonymous users, with
     * the given file.
     *
     * @param sha256 sha256 of its file
     */
    private void stubDemoLogo(final String sha256) throws Exception {
        final ContentletVersionInfo demo = new ContentletVersionInfo();
        demo.setIdentifier(DEMO_ID);
        demo.setLang(1L);
        demo.setWorkingInode(DEMO_INODE);
        demo.setLiveInode(DEMO_INODE);
        when(versionableAPI.findContentletVersionInfos(DEMO_ID, VariantAPI.DEFAULT_VARIANT.name()))
                .thenReturn(List.of(demo));

        final Contentlet demoLive = mock(Contentlet.class);
        when(contentletAPI.find(DEMO_INODE, systemUser, false)).thenReturn(demoLive);
        when(permissionAPI.doesUserHavePermission(demoLive, PermissionAPI.PERMISSION_READ,
                anonymous, true)).thenReturn(true);
        when(demoLive.getBinaryMetadata(DotAssetContentType.ASSET_FIELD_VAR)).thenReturn(
                new Metadata(DotAssetContentType.ASSET_FIELD_VAR,
                        Map.<String, Serializable>of("sha256", sha256, "name",
                                "dotCMS-400x200.png")));
    }

    /**
     * An instance created from the demo starter has no empty-starter logo, so the demo
     * starter's dotCMS logo is offered instead.
     */
    @Test
    void findStockLoginLogoPath_demoStarterLogoOnly_returnsDemoPath() throws Exception {
        stubVersions();
        stubDemoLogo(DEMO_SHA);

        assertEquals(Optional.of("/dA/" + DEMO_ID + "/asset/dotCMS-400x200.png"),
                helper.findStockLoginLogoPath());
    }

    /**
     * The demo starter's logo counts only while its own file is untouched: another image under
     * its identifier gives no path, even the empty starter's.
     */
    @Test
    void findStockLoginLogoPath_demoStarterLogoReplaced_returnsEmpty() throws Exception {
        stubVersions();
        stubDemoLogo(STOCK_SHA);

        assertEquals(Optional.empty(), helper.findStockLoginLogoPath());
    }

    /**
     * When both stock logos are present, the empty starter's one wins, as before the demo
     * starter's logo was recognized.
     */
    @Test
    void findStockLoginLogoPath_bothStarterLogos_prefersEmptyStarterLogo() throws Exception {
        stubDemoLogo(DEMO_SHA);

        assertEquals(Optional.of("/dA/" + STOCK_ID + "/asset/company_logo.png"),
                helper.findStockLoginLogoPath());
    }

    /**
     * A stock logo without file details gives no path.
     */
    @Test
    void findStockLoginLogoPath_noMetadata_returnsEmpty() throws Exception {
        when(live.getBinaryMetadata(DotAssetContentType.ASSET_FIELD_VAR)).thenReturn(null);

        assertEquals(Optional.empty(), helper.findStockLoginLogoPath());
    }
}
