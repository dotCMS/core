package com.dotcms.company;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.business.WrapInTransaction;
import com.dotcms.contenttype.model.field.BinaryField;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.system.event.local.business.LocalSystemEventsAPI;
import com.dotcms.system.event.local.type.security.CompanyKeyResetEvent;
import com.dotcms.uuid.shorty.ShortType;
import com.dotcms.variant.VariantAPI;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.ContentletVersionInfo;
import com.dotmarketing.util.CompanyUtils;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.UtilMethods;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.PortalException;
import com.liferay.portal.SystemException;
import com.liferay.portal.ejb.CompanyManagerUtil;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import com.liferay.portal.util.ImageKey;
import com.liferay.portal.util.PortalUtil;
import com.liferay.portal.util.WebKeys;
import com.liferay.util.Base64;
import com.liferay.util.Encryptor;
import com.liferay.util.EncryptorException;
import java.io.File;
import java.io.IOException;
import java.io.Serializable;
import java.net.URI;
import java.security.Key;
import java.text.MessageFormat;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.StringTokenizer;
import javax.servlet.ServletContext;
import javax.servlet.http.HttpServletRequest;

/**
 * Factory to get the CompanyAPI, this encapsulates the creation of it, however in order to
 * get the instance please see {@link com.dotmarketing.business.APILocator}
 * @author jsanca
 */
public class CompanyAPIFactory implements Serializable {

    private final CompanyAPI companyAPI = new CompanyAPIImpl();

    private final LocalSystemEventsAPI localSystemEventsAPI = APILocator.getLocalSystemEventsAPI();

    private CompanyAPIFactory () {
        // singleton
    }

    private static class SingletonHolder {
        private static final CompanyAPIFactory INSTANCE = new CompanyAPIFactory();
    }

    /**
     * Get the instance.
     * @return JsonWebTokenFactory
     */
    public static CompanyAPIFactory getInstance() {

        return CompanyAPIFactory.SingletonHolder.INSTANCE;
    } // getInstance.

    public CompanyAPI getCompanyAPI() {

        return this.companyAPI;
    }

    private class CompanyAPIImpl implements CompanyAPI {

        @Override
        public Company getCompany(final HttpServletRequest req) throws SystemException, PortalException {

            return PortalUtil.getCompany(req);
        }

        @Override
        public String getCompanyId(final HttpServletRequest req) {

            return PortalUtil.getCompanyId(req);
        }

        @Override
        public Company getDefaultCompany() {

            return CompanyUtils.getDefaultCompany();
        }

        @Override
        public Company getCompany() throws SystemException, PortalException {

            return CompanyManagerUtil.getCompany();
        }

        @Override
        public Company getCompany(final String companyId) throws PortalException, SystemException {

            return CompanyManagerUtil.getCompany(companyId);
        }

        @Override
        public List<User> getUsers() throws PortalException, SystemException {

            return CompanyManagerUtil.getUsers();
        }

        @Override
        public Company updateCompany(String portalURL, String homeURL, String mx, String name,
                                     String shortName, String type, String size, String street,
                                     String city, String state, String zip, String phone, String fax,
                                     String emailAddress, String authType, boolean autoLogin,
                                     boolean strangers) throws PortalException, SystemException {

            return CompanyManagerUtil.updateCompany(portalURL, homeURL, mx, name,
                    shortName, type, size, street,
                    city, state, zip, phone, fax,
                    emailAddress, authType, autoLogin,
                    strangers);
        }

        @Override
        public Company updateCompany(final Company company) throws SystemException {

            return CompanyManagerUtil.updateCompany(company);
        }

        @Override
        public void updateDefaultUser(String languageId, String timeZoneId, String skinId,
                                      boolean dottedSkins, boolean roundedSkins, String resolution) throws PortalException, SystemException {

            CompanyManagerUtil.updateDefaultUser(languageId,  timeZoneId,  skinId,
                                         dottedSkins,  roundedSkins,  resolution);
        }

        @Override
        public void updateLogo(final File file) throws PortalException, SystemException {

            CompanyManagerUtil.updateLogo(file);
        }

        @Override
        public String getDefaultLogoPath() {

            return this.getLogoPath(this.getDefaultCompany());
        }

        @Override
        public String getLogoPath(final Company company) {

            String logoPath = null;

            try {
                final ServletContext c = Config.CONTEXT;
                final String imagePath = (String)c.getAttribute(WebKeys.IMAGE_PATH);

                logoPath = MessageFormat.format("{0}/company_logo?img_id={1}&key={2}",
                        imagePath, company.getCompanyId(), ImageKey.get(company.getCompanyId()));
            } catch (Exception e) {

                throw new DotRuntimeException("No Default Company Id!");
            }

            return logoPath;
        }

        @Override
        @CloseDBIfOpened
        public Optional<File> getLoginLogoFile() throws DotDataException, DotSecurityException, IOException {
            final Optional<String> logoPath = CompanyLogoPath.forwardPath(getDefaultCompany().getCity());
            if (logoPath.isEmpty()) {
                return Optional.empty();
            }

            final StringTokenizer tokens = new StringTokenizer(URI.create(logoPath.get()).getPath(), "/");
            tokens.nextToken(); // dA
            final var shorty = APILocator.getShortyAPI().getShorty(tokens.nextToken()).orElse(null);
            if (shorty == null || (shorty.type != ShortType.IDENTIFIER && shorty.type != ShortType.INODE)) {
                return Optional.empty();
            }

            // Email must not expose private or unpublished binaries.
            final String variant = VariantAPI.DEFAULT_VARIANT.name();
            final String inode = shorty.type == ShortType.INODE ? shorty.longId
                    : APILocator.getVersionableAPI().findContentletVersionInfos(shorty.longId, variant)
                            .stream()
                            .filter(info -> !info.isDeleted() && UtilMethods.isSet(info.getLiveInode()))
                            .min(Comparator.comparingLong(ContentletVersionInfo::getLang))
                            .map(ContentletVersionInfo::getLiveInode)
                            .orElse(null);
            if (inode == null) {
                return Optional.empty();
            }

            final User anonymous = APILocator.getUserAPI().getAnonymousUser();
            final Contentlet logo = APILocator.getContentletAPI().find(inode, anonymous, true);
            if (logo == null || !variant.equals(logo.getVariantId())
                    || (shorty.type == ShortType.INODE && (!logo.isLive() || logo.isArchived()))) {
                return Optional.empty();
            }

            final Field field = tokens.hasMoreTokens()
                    ? logo.getContentType().fieldMap().get(tokens.nextToken()) : null;
            final String fieldName = field instanceof BinaryField ? field.variable()
                    : logo.getContentType().fields().stream()
                            .filter(BinaryField.class::isInstance)
                            .map(Field::variable)
                            .findFirst()
                            .orElse(null);
            return fieldName == null ? Optional.empty() : Optional.ofNullable(logo.getBinary(fieldName));
        }

        @Override
        public void updateDefaultUserSettings(String languageId, String timeZoneId,
                                              String skinId, boolean dottedSkins, boolean roundedSkins,
                                              String resolution) throws PortalException, SystemException, DotRuntimeException {

            CompanyManagerUtil.updateUsers(languageId, timeZoneId,
                    skinId, dottedSkins, roundedSkins,
                    resolution);
        }

        @Override
        @WrapInTransaction
        public Company regenerateKey(final Company company, final User user)
                throws DotDataException, DotSecurityException {
            try {
                if (!user.isAdmin()) {
                    throw new DotSecurityException(String.format(
                            "User `%s` does not have permission to regenerate company Key operation.",
                            user.getUserId()));
                }
                final String originalKey = company.getKey();
                final String newKey = Base64.objectToString(Encryptor.generateKey());
                company.setKey(newKey);
                company.setModified(true);
                CompanyManagerUtil.updateCompany(company);
                final Key originalKeyObj = (Key) Base64.stringToObject(originalKey);
                final Key newKeyObj = (Key) Base64.stringToObject(newKey);
                HibernateUtil.addCommitListener(() -> {
                    localSystemEventsAPI
                            .notify(new CompanyKeyResetEvent(company.getCompanyId(), originalKeyObj,
                                    newKeyObj));
                });
                return company;
            } catch (EncryptorException | SystemException e) {
                throw new DotDataException(e);
            }
        }

    }
} // E:O:F:CompanyAPI.
