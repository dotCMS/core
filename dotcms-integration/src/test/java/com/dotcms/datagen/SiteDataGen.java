package com.dotcms.datagen;


import static com.dotmarketing.business.ModDateTestUtil.updateContentletModeDate;
import static com.dotmarketing.business.ModDateTestUtil.updateContentletVersionDate;

import com.dotcms.business.WrapInTransaction;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.portlets.contentlet.business.HostAPIImpl;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.util.Logger;
import com.liferay.portal.model.User;
import java.util.Date;

/**
 * @author Jonathan Gamba 2019-05-28
 */
public class SiteDataGen extends AbstractDataGen<Host> {

    private final long currentTime = System.currentTimeMillis();

    private String name = "test" + currentTime + ".dotcms.com";
    private String aliases;
    private boolean isDefault;
    private Date modDate;

    public SiteDataGen name(final String name) {
        this.name = name;
        return this;
    }

    public SiteDataGen aliases(final String aliases) {
        this.aliases = aliases;
        return this;
    }

    public SiteDataGen setDefault(final boolean isDefault) {
        this.isDefault = isDefault;
        return this;
    }

    /**
     * Builds a new, unsaved test {@link Host} from this generator's settings, set to index with
     * {@link IndexPolicy#FORCE}.
     *
     * @return the unsaved site
     */
    @Override
    public Host next() {

        final Host site = new Host();
        site.setHostname(name);
        site.setDefault(isDefault);
        site.setLanguageId(language.getId());
        site.setIndexPolicy(IndexPolicy.FORCE);
        site.setBoolProperty(Contentlet.IS_TEST_MODE, true);

        if (aliases != null) {
            site.setAliases(aliases);
        }

        return site;
    }

    /**
     * Saves the given site, and publishes it if requested. Both writes use
     * {@link IndexPolicy#FORCE}, which refreshes the index before returning, so the site is
     * searchable as soon as this method returns.
     *
     * @param site    the site to save
     * @param publish whether to publish the site after saving it
     * @return the saved site
     */
    @WrapInTransaction
    public Host persist(final Host site, boolean publish) {
        try {

            site.setIndexPolicy(IndexPolicy.FORCE);
            site.setBoolProperty(Contentlet.IS_TEST_MODE, true);
            site.setBoolProperty(Contentlet.DISABLE_WORKFLOW, true);

            final Host newSite = APILocator.getHostAPI().save(site, user, false);
            if (publish) {
                newSite.setIndexPolicy(IndexPolicy.FORCE);
                newSite.setBoolProperty(Contentlet.IS_TEST_MODE, true);
                newSite.setBoolProperty(Contentlet.DISABLE_WORKFLOW, true);
                APILocator.getHostAPI().publish(newSite, user, false);
            }

            if (modDate != null) {
                updateContentletModeDate(newSite, modDate);
                updateContentletVersionDate(newSite, modDate);

                ((HostAPIImpl) APILocator.getHostAPI()).flush(newSite);
            }

            return newSite;
        } catch (Exception e) {
            throw new RuntimeException("Unable to persist Host.", e);
        }
    }

    @Override
    public Host persist(final Host site) {
        return persist(site, true);
    }

    /**
     * Creates a new {@link Host} instance and persists it in DB
     *
     * @return A new Role instance persisted in DB
     */
    @Override
    public Host nextPersisted() {
        return persist(next());
    }

    /**
     * Creates a new {@link Host} instance and persists it in DB
     *
     * @return A new Role instance persisted in DB
     */
    public Host nextPersisted(boolean publish) {
        return persist(next(), publish);
    }

    public SiteDataGen modDate(Date modDate) {
        this.modDate = modDate;
        return this;
    }

    /**
     * Archives and deletes a site, with its folders, content types and content, so a test can
     * remove the data it created. A failure is logged, not thrown, so one leftover does not fail
     * the test class.
     *
     * @param site the site to remove; {@code null} is ignored
     */
    public static void remove(final Host site) {
        if (null == site) {
            return;
        }
        try {
            final User systemUser = APILocator.systemUser();
            APILocator.getHostAPI().archive(site, systemUser, false);
            APILocator.getHostAPI().delete(site, systemUser, false);
        } catch (final Exception e) {
            Logger.error(SiteDataGen.class, "Unable to remove Site " + site.getHostname(), e);
        }
    }

}
