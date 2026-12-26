package com.dotcms.rest.api.v1.page;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.business.WrapInTransaction;
import com.dotcms.rest.api.v1.page.LayoutScopeView.Availability;
import com.dotcms.rest.api.v1.page.LayoutScopeView.Reason;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ConflictException;
import com.dotcms.variant.VariantAPI;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.exception.WebAssetException;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.templates.business.TemplateAPI;
import com.dotmarketing.portlets.templates.business.TemplateSaveParameters;
import com.dotmarketing.portlets.templates.design.bean.LayoutChanges;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import java.lang.reflect.InvocationTargetException;
import java.util.Optional;
import org.apache.commons.beanutils.BeanUtils;

/**
 * Rules for changing a page's layout for every page on its template: who may do it, when it is possible,
 * and how it is saved.
 */
public class LayoutScopeHelper {

    private final TemplateAPI templateAPI = APILocator.getTemplateAPI();
    private final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
    private final LayoutScopeFactory factory = new LayoutScopeFactory();

    /** Only the page helper uses it. */
    LayoutScopeHelper() {
    }

    /**
     * Describes the template behind a page, and what a layout change on that page can apply to.
     *
     * @param page the {@link HTMLPageAsset} being edited
     * @param user the {@link User} editing it
     * @return the {@link LayoutScopeView}
     * @throws DotDataException     if the template cannot be read
     * @throws DotSecurityException if the user cannot edit the page
     */
    @CloseDBIfOpened
    public LayoutScopeView getScope(final HTMLPageAsset page, final User user)
            throws DotDataException, DotSecurityException {
        checkCanEditPage(page, user);

        final Template template = workingTemplate(page);
        final Template live = templateAPI.findLiveTemplate(template.getIdentifier(), APILocator.systemUser(), false);
        final boolean hasDraft = live != null && !template.getInode().equals(live.getInode());
        // A page can always get a layout of its own, unless there are no rows and columns to start from
        final Reason notThisPage = isAdvanced(template) ? Reason.ADVANCED_TEMPLATE : null;

        return new LayoutScopeView(template.getIdentifier(), template.getTitle(), template.getInode(), hasDraft,
                factory.countPages(template.getIdentifier()), Availability.of(notThisPage),
                Availability.of(whyNotEveryPage(page, template, user).orElse(null)));
    }

    /**
     * Counts the content that leaves the pages if some Containers are removed from the layout.
     *
     * @param page the {@link HTMLPageAsset} being edited
     * @param form the Containers, and what the change applies to
     * @param user the {@link User} editing the page
     * @return the {@link LayoutImpactView}
     * @throws DotDataException     if the content cannot be counted
     * @throws DotSecurityException if the user cannot edit the page
     */
    @CloseDBIfOpened
    public LayoutImpactView getImpact(final HTMLPageAsset page, final LayoutImpactForm form, final User user)
            throws DotDataException, DotSecurityException {
        checkCanEditPage(page, user);

        // Builds the same changes as a save does, which turn Container paths into identifiers
        final LayoutChanges.Builder removed = new LayoutChanges.Builder();
        form.containers().forEach(container -> removed.remove(container.identifier(), container.uuid()));

        return form.scope() == LayoutScope.TEMPLATE
                ? factory.countContentOnEveryPage(page.getTemplateId(), removed.build().getAll())
                : factory.countContentOnPage(page.getIdentifier(), page.getVariantId(), removed.build().getAll());
    }

    /**
     * Changes the layout of the page's template, moves the content of every page on it along with its
     * Containers, and publishes the template. Either all of it happens or none does, so visitors never
     * see content placed for a layout that is not live.
     *
     * @param page the {@link HTMLPageAsset} being edited
     * @param form the new layout, and the version of the template the user was looking at
     * @param user the {@link User} saving
     * @return the saved {@link Template}
     * @throws DotDataException     if something cannot be saved
     * @throws DotSecurityException if the user may not edit and publish the template
     * @throws BadRequestException  if the page's layout cannot be changed for every page
     * @throws ConflictException    if the template changed since the user loaded it
     */
    @WrapInTransaction
    public Template saveForEveryPage(final HTMLPageAsset page, final PageForm form, final User user)
            throws DotDataException, DotSecurityException {
        if (form.getLayout() == null || !UtilMethods.isSet(form.getTemplateInode())) {
            throw new BadRequestException(
                    "Saving a layout for every page needs 'layout' and the 'templateInode' that was loaded");
        }

        final String templateId = page.getTemplateId();
        final Optional<String> workingInode = factory.lockWorkingInode(templateId);
        final Template working = workingTemplate(page);
        checkEveryPage(page, working, user);
        if (!form.getTemplateInode().equals(workingInode.orElse(null))) {
            throw new ConflictException("The template '" + working.getTitle()
                    + "' changed after the page was loaded. Reload the page to see the current layout.");
        }

        final Template edited = copyOf(working);
        edited.setInode(null);
        if (UtilMethods.isSet(form.getThemeId())) {
            edited.setTheme(form.getThemeId());
        }

        final Template saved = templateAPI.saveAndUpdateLayout(new TemplateSaveParameters.Builder()
                .setNewTemplate(edited)
                .setPageIdsByVariant(factory.findPagesByVariant(templateId))
                .setNewLayout(form.getLayout())
                .setSite(templateAPI.getTemplateHost(working))
                .build(), user, false);
        try {
            templateAPI.publishTemplate(saved, user, false);
        } catch (final WebAssetException e) {
            throw new DotDataException("The template '" + working.getTitle() + "' could not be published", e);
        }
        return saved;
    }

    /**
     * Tells whether other pages, or other variants of the same page, use the page's template.
     *
     * @param page the {@link HTMLPageAsset}
     * @return true if changing the template would change more than this page in this variant
     * @throws DotDataException if the database cannot be read
     */
    boolean isTemplateShared(final HTMLPageAsset page) throws DotDataException {
        return factory.findPagesByVariant(page.getTemplateId()).entrySet().stream()
                .anyMatch(pages -> !pages.getKey().equals(page.getVariantId())
                        || pages.getValue().stream().anyMatch(id -> !id.equals(page.getIdentifier())));
    }

    /**
     * Tells whether the current request is about an experiment variant.
     *
     * @return true for any variant except the default one
     */
    static boolean isInVariant() {
        return !VariantAPI.DEFAULT_VARIANT.name().equals(WebAPILocator.getVariantWebAPI().currentVariantId());
    }

    private void checkEveryPage(final HTMLPageAsset page, final Template template, final User user)
            throws DotDataException, DotSecurityException {
        final Optional<Reason> reason = whyNotEveryPage(page, template, user);
        if (reason.isEmpty()) {
            return;
        }
        if (reason.get() == Reason.NO_TEMPLATE_PERMISSION) {
            throw new DotSecurityException(String.format(
                    "User '%s' doesn't have permission to edit and publish Template '%s'", user.getUserId(),
                    template.getIdentifier()));
        }
        throw new BadRequestException("The layout cannot be changed for every page: " + reason.get());
    }

    private Optional<Reason> whyNotEveryPage(final HTMLPageAsset page, final Template template, final User user)
            throws DotDataException {
        if (Template.SYSTEM_TEMPLATE.equals(template.getIdentifier())) {
            return Optional.of(Reason.SYSTEM_TEMPLATE);
        }
        if (template.isAnonymous()) {
            return Optional.of(Reason.OWN_LAYOUT);
        }
        if (isAdvanced(template)) {
            return Optional.of(Reason.ADVANCED_TEMPLATE);
        }
        if (isInVariant() || !VariantAPI.DEFAULT_VARIANT.name().equals(page.getVariantId())) {
            return Optional.of(Reason.VARIANT);
        }
        final boolean allowed = permissionAPI.doesUserHavePermission(template, PermissionAPI.PERMISSION_EDIT, user,
                false) && permissionAPI.doesUserHavePermission(template, PermissionAPI.PERMISSION_PUBLISH, user, false);
        return allowed ? Optional.empty() : Optional.of(Reason.NO_TEMPLATE_PERMISSION);
    }

    /** The system template is drawn by the server, so it counts as having rows and columns. */
    private static boolean isAdvanced(final Template template) {
        return !Template.SYSTEM_TEMPLATE.equals(template.getIdentifier())
                && (!Boolean.TRUE.equals(template.isDrawed()) || !UtilMethods.isSet(template.getDrawedBody()));
    }

    private Template workingTemplate(final HTMLPageAsset page) throws DotDataException, DotSecurityException {
        // Only used after the page's permission was checked, or to check the template's own
        final Template template = templateAPI.findWorkingTemplate(page.getTemplateId(), APILocator.systemUser(), false);
        if (template == null || !UtilMethods.isSet(template.getInode())) {
            throw new BadRequestException("The template of page '" + page.getIdentifier() + "' does not exist");
        }
        return template;
    }

    private void checkCanEditPage(final HTMLPageAsset page, final User user)
            throws DotDataException, DotSecurityException {
        if (!permissionAPI.doesUserHavePermission(page, PermissionAPI.PERMISSION_EDIT, user, false)) {
            throw new DotSecurityException(String.format("User '%s' doesn't have permission to edit page '%s'",
                    user.getUserId(), page.getIdentifier()));
        }
    }

    /** A copy, because the template comes from the cache and must not change there if the save fails. */
    private static Template copyOf(final Template template) throws DotDataException {
        try {
            final Template copy = new Template();
            BeanUtils.copyProperties(copy, template);
            // Not copied with the rest, because their accessors are not a matching pair
            copy.setDrawed(template.isDrawed());
            copy.setDrawedBody(template.getDrawedBody());
            copy.setImage(template.getImage());
            return copy;
        } catch (final IllegalAccessException | InvocationTargetException e) {
            throw new DotDataException("The template could not be copied", e);
        }
    }
}
