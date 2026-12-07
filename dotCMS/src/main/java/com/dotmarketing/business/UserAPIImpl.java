package com.dotmarketing.business;

import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.auth.LoginLockout;
import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.business.WrapInTransaction;
import com.dotcms.listeners.SessionMonitor;
import com.dotmarketing.db.HibernateUtil;
import com.dotcms.enterprise.PasswordFactoryProxy;
import com.dotcms.enterprise.de.qaware.heimdall.PasswordException;
import com.dotcms.publisher.bundle.business.BundleAPI;
import com.dotcms.rest.api.v1.authentication.DotInvalidTokenException;
import com.dotcms.util.PasswordRejectionReason;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.factories.InodeFactory;
import com.dotmarketing.portlets.containers.business.ContainerAPI;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.links.business.MenuLinkAPI;
import com.dotmarketing.portlets.templates.business.TemplateAPI;
import com.dotmarketing.portlets.workflows.business.WorkflowAPI;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.UUIDUtil;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.DuplicateUserEmailAddressException;
import com.liferay.portal.DuplicateUserIdException;
import com.liferay.portal.PortalException;
import com.liferay.portal.SystemException;
import com.liferay.portal.ejb.PasswordTrackerLocalManager;
import com.liferay.portal.ejb.PasswordTrackerLocalManagerFactory;
import com.liferay.portal.ejb.UserManagerUtil;
import com.liferay.portal.language.LanguageException;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import com.liferay.portal.pwd.PwdToolkitUtil;
import com.liferay.portal.util.PropsUtil;
import com.liferay.util.GetterUtil;
import io.vavr.control.Try;
import org.apache.commons.lang.StringUtils;

import java.text.MessageFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import javax.servlet.http.HttpServletRequest;

import static com.dotmarketing.business.UserHelper.validateMaximumLength;
import static com.dotmarketing.business.UserHelper.validateName;
import static com.dotmarketing.util.Constants.DONT_RESPECT_FRONT_END_ROLES;

/**
 * UserAPIImpl is an API intended to be a helper class for class to get User
 * entities from liferay's repository. Classes within the dotCMS should use this
 * API for user management. The UserAPIImpl does not do cache management. It
 * delegates this responsabilities to underlying classes.
 *
 * @author David Torres
 * @author Carlos Rivas (crivas)
 * @author Jason Tesser
 * @version 1.9
 * @since 1.6
 */
public class UserAPIImpl implements UserAPI {

    private final UserFactory userFactory;
    private final UserFactoryLiferay userFactoryLiferay;
    private final PermissionAPI permissionAPI;
    private final UserProxyAPI userProxyAPI;
    private final BundleAPI bundleAPI;
    static User systemUser, anonUser=null;
    /**
     * Creates an instance of the class.
     */
    public UserAPIImpl() {
        userFactory = FactoryLocator.getUserFactory();
        userFactoryLiferay = FactoryLocator.getUserFactoryLiferay();
        permissionAPI = APILocator.getPermissionAPI();
        userProxyAPI = APILocator.getUserProxyAPI();
        bundleAPI = APILocator.getBundleAPI();
    }

    @CloseDBIfOpened
    @Override
    public User loadUserById(final String userId, final User user, final boolean respectFrontEndRoles)
            throws DotDataException, DotSecurityException,com.dotmarketing.business.NoSuchUserException {
        if(!UtilMethods.isSet(userId)){
            throw new DotDataException("User ID is null or empty");
        }

        final User retrievedUser = userFactory.loadUserById(userId);
        if (!UtilMethods.isSet(retrievedUser)) {
            throw new com.dotmarketing.business.NoSuchUserException(String.format("No user matches User ID '%s'",
                    userId));
        }
        if (user != null && user.getUserId().equals(retrievedUser.getUserId())) {
            return retrievedUser;
        }
        if (permissionAPI.doesUserHavePermission(
                userProxyAPI.getUserProxy(retrievedUser, APILocator.getUserAPI().getSystemUser(),
                        DONT_RESPECT_FRONT_END_ROLES), PermissionAPI.PERMISSION_READ, user, respectFrontEndRoles)) {
            return retrievedUser;
        } else {
            throw new DotSecurityException(String.format("User '%s' does not have permissions to return data from User ID " +
                    "'%s'", null != user ? user.getUserId() : "N/A", userId));
        }
    }

    @CloseDBIfOpened
    @Override
    public User loadUserById(final String userId) throws DotDataException,com.dotmarketing.business.NoSuchUserException {
        if(!UtilMethods.isSet(userId)){
            throw new DotDataException("You must specifiy an userId to search for");
        }

        final User user = userFactory.loadUserById(userId);
        if(!UtilMethods.isSet(user)){
            throw new com.dotmarketing.business.NoSuchUserException("No user found with passed in email");
        }
        return user;
    }

    @CloseDBIfOpened
    @Override
    public User loadByUserByEmail(final String email, final User user,
            final boolean respectFrontEndRoles) throws DotDataException, DotSecurityException, com.dotmarketing.business.NoSuchUserException {

        if(!UtilMethods.isSet(email)){
            throw new DotDataException("You must specifiy an email to search for");
        }

        final User u = userFactory.loadByUserEmail(email);
        if(!UtilMethods.isSet(u)){
            throw new com.dotmarketing.business.NoSuchUserException("No user found with passed in email");
        }
        if(permissionAPI.doesUserHavePermission(userProxyAPI.getUserProxy(u,APILocator.getUserAPI().getSystemUser(), false), PermissionAPI.PERMISSION_READ, user, respectFrontEndRoles)){
            return u;
        }else{
            throw new DotSecurityException("The User being passed in doesn't have permission to requested User");
        }
    }

    @CloseDBIfOpened
    @Override
    public String encryptUserId(final String userId) throws DotStateException{
        try{
            return UserManagerUtil.encryptUserId(userId);
        }catch (Exception e) {
            throw new DotStateException("Unable to encrypt userID : ", e);
        }
    }

    @CloseDBIfOpened
    @Override
    public long getCountUsersByName(String filter) throws DotDataException {
        return getCountUsersByName(filter, null);
    }

    @CloseDBIfOpened
    @Override
    public long getCountUsersByName(String filter, List<Role> roles) {
        return userFactory.getCountUsersByName(filter, roles);
    }

    @CloseDBIfOpened
    @Override
    public long getCountUsersByName(final String filter, final List<Role> roles,
                                    final FilteringParams filteringParams) {
        return userFactory.getCountUsersByName(filter, roles, filteringParams);
    }

    @CloseDBIfOpened
    @Override
    public List<User> getUsersByName(String filter, int start,int limit, User user, boolean respectFrontEndRoles) throws DotDataException {
        return getUsersByName(filter, null, start, limit);
    }

    @CloseDBIfOpened
    @Override
    public List<User> getUsersByName(String filter, List<Role> roles, int start,int limit) throws DotDataException {
        return userFactory.getUsersByName(filter, roles, start, limit);
    }

    @Override
    public List<User> getUsersByName(final String filter, final List<Role> roles, final int start, final int limit, final FilteringParams filterParams) throws DotDataException {
        return this.userFactory.getUsersByName(filter, roles, start, limit, filterParams);
    }

    @WrapInTransaction
    @Override
    public User createUser(String userId, String email) throws DotDataException, DuplicateUserException {

        final Company company = APILocator.getCompanyAPI().getDefaultCompany();
        final String companyId = company.getCompanyId();

        final User defaultUser = APILocator.getUserAPI().getDefaultUser();

        if (!UtilMethods.isSet(userId)) {
            userId = "user-" + UUIDUtil.uuid();
        }

        if (!UtilMethods.isSet(email)) {
            email = userId + "@fakedotcms.com";
        }

        User user;
        try {
            user = UserHelper.getInstance()
                    .getUserObject(companyId, false, userId, true, null, null, false, userId, null,
                            userId, null, true, null, email, defaultUser.getLocale());
        } catch (DuplicateUserEmailAddressException e) {

            final String defaultMessage = "User already exists with this email";
            final String message = Objects.nonNull(e.getMessage())?e.getMessage():defaultMessage;
            Logger.debug(this, defaultMessage);

            throw new DuplicateUserException(message, e);
        } catch (DuplicateUserIdException e) {

            final String defaultMessage = "User already exists with this ID";
            final String message = Objects.nonNull(e.getMessage())?e.getMessage():defaultMessage;
            Logger.debug(this, defaultMessage);

            throw new DuplicateUserException(message, e);
        } catch (Exception e) {
            Logger.error(this, e.getMessage(), e);
            throw new DotDataException(e.getMessage(), e);
        }

        user.setNew(false);
        return userFactory.save(user);
    }

    @CloseDBIfOpened
    @Override
    public User getDefaultUser() throws DotDataException {
        try {
            return userFactory.loadDefaultUser(APILocator.getCompanyAPI().getDefaultCompany());
        } catch (Exception e) {
            throw new DotDataException("getting default user user failed", e);
        }
    }

    @Override
    public User getSystemUser() throws DotDataException {
        if(this.systemUser==null){
            this.systemUser=_getSystemUser();
        }
        return this.systemUser;
    }

    @CloseDBIfOpened
    private User _getSystemUser() throws DotDataException {

        User user = null;
        final RoleAPI roleAPI   = APILocator.getRoleAPI();
        final Role cmsAdminRole = roleAPI.loadCMSAdminRole();

        try {
            user = userFactory.loadUserById(SYSTEM_USER_ID);
        } catch (NoSuchUserException e) {
            user = createSystemUser();
        }

        if(!roleAPI.doesUserHaveRole(user, cmsAdminRole)) {
            roleAPI.addRoleToUser(cmsAdminRole.getId(), user);
        }

        return user;
    }

    @WrapInTransaction
    private User createSystemUser () throws DotDataException {

        Logger.debug(this, ()-> "Creating the system user");
        final User user = createUser(SYSTEM_USER_ID, SYSTEM_USER_EMAIL);
        user.setUserId(SYSTEM_USER_ID);
        user.setFirstName("system user");
        user.setLastName("system user");
        user.setCreateDate(new java.util.Date());
        user.setCompanyId(APILocator.getCompanyAPI().getDefaultCompany().getCompanyId());
        userFactory.save(user);

        return user;
    }


    @Override
    public User getAnonymousUser() throws DotDataException {
        if(this.anonUser==null){
            this.anonUser=_getAnonymousUser();
        }
        return this.anonUser;
    }


    @Override
    public User getAnonymousUserNoThrow()  {
        return Try.of(() -> getAnonymousUser()).getOrElseThrow(e->new DotRuntimeException(e));
    }

    @CloseDBIfOpened
    private synchronized User _getAnonymousUser() throws DotDataException {

        if(this.anonUser != null) {

            return this.anonUser;
        }

        User user = null;
        try {

            user = userFactory.loadUserById(CMS_ANON_USER_ID);
        } catch (DotDataException | NoSuchUserException e) {
            user = this.createAnonUser();
        }

        this.anonUser = user;
        return this.anonUser;
    }

    @WrapInTransaction
    private User createAnonUser () throws DotDataException {

        final User user = createUser(CMS_ANON_USER_ID, CMS_ANON_USER_EMAIL);
        user.setUserId(CMS_ANON_USER_ID);
        user.setFirstName("Anonymous");
        user.setLastName("User");
        user.setCreateDate(new java.util.Date());
        user.setCompanyId(APILocator.getCompanyAPI().getDefaultCompany().getCompanyId());
        userFactory.save(user);


        // Assure CMS ANON has the anon role and the Front End User Role
        Role cmsAnon = APILocator.getRoleAPI().loadCMSAnonymousRole();

        if(cmsAnon!=null) {

            APILocator.getRoleAPI().addRoleToUser(cmsAnon, user);
        }

        APILocator.getRoleAPI().addRoleToUser(Role.DOTCMS_FRONT_END_USER, user);

        return user;
    }

    @CloseDBIfOpened
    @Override
    public boolean userExistsWithEmail(String email) throws DotDataException {
        return userFactory.userExistsWithEmail(email);
    }

    @CloseDBIfOpened
    @Override
    public List<User> findAllUsers(int begin, int end) throws DotDataException {
        return userFactory.findAllUsers(begin, end);
    }

    @CloseDBIfOpened
    @Override
    public List<User> findAllUsers() throws DotDataException {
        return findAllUsers(0, 100000);
    }

    @CloseDBIfOpened
    @Override
    public long getCountUsersByNameOrEmail(String filter) throws DotDataException {
        return userFactory.getCountUsersByNameOrEmail(filter);
    }

    @CloseDBIfOpened
    @Override
    public List<User> getUsersByNameOrEmail(String filter, int page, int pageSize) throws DotDataException {
        return userFactory.getUsersByNameOrEmail(filter, page, pageSize);
    }

    @CloseDBIfOpened
    @Override
    public List<String> getUsersIdsByCreationDate ( Date filterDate, int page, int pageSize ) throws DotDataException {
        return userFactory.getUsersIdsByCreationDate(filterDate, page, pageSize );
    }

    @CloseDBIfOpened
    @Override
    public long getCountUsersByNameOrEmailOrUserID(String filter) throws DotDataException {
        return userFactory.getCountUsersByNameOrEmailOrUserID(filter);
    }

    @CloseDBIfOpened
    @Override
    public long getCountUsersByNameOrEmailOrUserID(String filter, boolean includeAnonymous) throws DotDataException {
        return userFactory.getCountUsersByNameOrEmailOrUserID(filter, includeAnonymous);
    }

    @Override
    public long getCountUsersByNameOrEmailOrUserID(String filter, boolean includeAnonymous, boolean includeDefault) throws DotDataException {
        return getCountUsersByNameOrEmailOrUserID(filter, includeAnonymous, includeDefault, null);
    }

    @CloseDBIfOpened
    @Override
    public long getCountUsersByNameOrEmailOrUserID(String filter, boolean includeAnonymous, boolean includeDefault, String roleId)
            throws DotDataException {
        return userFactory.getCountUsersByNameOrEmailOrUserID(filter, includeAnonymous, includeDefault, roleId);
    }

    @CloseDBIfOpened
    @Override
    public Optional<String> getUserIdByToken(final String token)
            throws DotInvalidTokenException, DotDataException {
        if(!UtilMethods.isSet(token)){
            throw new DotInvalidTokenException("icqId is not set");
        }
        return Optional.ofNullable(userFactory.getUserIdByToken(token));
    }

    @CloseDBIfOpened
    @Override
    public List<User> getUsersByNameOrEmailOrUserID(String filter, int page, int pageSize) throws DotDataException {
        return userFactory.getUsersByNameOrEmailOrUserID(filter, page, pageSize);
    }

    @CloseDBIfOpened
    @Override
    public List<User> getUsersByNameOrEmailOrUserID(String filter, int page, int pageSize, boolean includeAnonymous) throws DotDataException {
        return userFactory.getUsersByNameOrEmailOrUserID(filter, page, pageSize, includeAnonymous);
    }

    @CloseDBIfOpened
    @Override
    public List<User> getUsersByNameOrEmailOrUserID(String filter, int page, int pageSize, boolean includeAnonymous, String roleId) throws DotDataException {
        return userFactory.getUsersByNameOrEmailOrUserID(filter, page, pageSize, includeAnonymous,false, roleId);
    }

    @CloseDBIfOpened
    @Override
    public List<User> getUsersByNameOrEmailOrUserID(String filter, int page,
            int pageSize, boolean includeAnonymous, boolean includeDefault, String roleId) throws DotDataException {
        return userFactory.getUsersByNameOrEmailOrUserID(filter, page, pageSize, includeAnonymous, includeDefault,roleId);
    }

    /**
     * Saves the user after checking that {@code user} may edit it and that the names and email
     * fit. When the save turns an active user into an inactive one, the login tokens issued to
     * that user so far are invalidated and the user's sessions tracked on this node are ended once
     * the transaction commits, so the account stops being usable at once. A user loaded through
     * this API can be the cached instance, so a caller changing it before a save that then fails
     * would leave the cache ahead of the data source; the entry is evicted in that case.
     *
     * @param userToSave            the {@link User} to store
     * @param user                  the {@link User} making the change
     * @param respectFrontEndRoles  whether front-end roles count for the permission check
     * @throws DotDataException      the user cannot be saved, or a field does not fit
     * @throws DotSecurityException  {@code user} may not edit {@code userToSave}
     * @throws DuplicateUserException another user already has the same id or email
     */
    @WrapInTransaction
    @Override
    public void save(final User userToSave, final User user, final boolean respectFrontEndRoles) throws DotDataException, DotSecurityException,DuplicateUserException {
        String userId = userToSave.getUserId();
        if (userId == null) {
            throw new DotDataException("Can't save a user without a userId");
        }
        final User storedUser;
        try {
            if (!permissionAPI.doesUserHavePermission(userProxyAPI.getUserProxy(userToSave,
                    APILocator.getUserAPI().getSystemUser(), false),
                    PermissionAPI.PERMISSION_EDIT, user, respectFrontEndRoles)) {
                throw new DotSecurityException(
                        "User doesn't have permission to save the user which is trying to be saved");
            }
            validateName(userToSave.getFirstName(), userToSave.getLastName());
            validateMaximumLength(userToSave.getFirstName(),userToSave.getLastName(),userToSave.getEmailAddress());
            // Only a change from active to inactive matters after the save. The stored record is read
            // straight from the data source because the object being saved can be the cached instance,
            // which already carries the new status.
            storedUser = userToSave.isActive() ? null : userFactory.loadStoredUser(userId).orElse(null);
        } catch (final DotDataException | DotSecurityException | DotRuntimeException e) {
            // the object may be the cached instance, already changed by the caller: do not keep it
            CacheLocator.getUserCache().remove(userId);
            throw e;
        }
        userFactory.save(userToSave);
        PasswordTrackerLocalManager passwordTracker = PasswordTrackerLocalManagerFactory
                .getManager();
        try {
            if (passwordTracker.isPasswordRecyclingActive()
                    && StringUtils.isNotBlank(userToSave.getPassword())) {
                passwordTracker.trackPassword(userId, userToSave.getPassword());
            }
        } catch (PortalException | SystemException e) {
            SecurityLogger.logInfo(UserAPIImpl.class, "Password for user ["
                    + userId + "] could not be added for tracking.");
        }
        APILocator.getRoleAPI().getUserRole(userToSave);
        if (deactivates(storedUser, userToSave)) {
            userToSave.setRememberMeToken(invalidateLoginTokens(userId));
            endTrackedSessionsOnCommit(userId);
        }
    }

    /**
     * Tells whether saving {@code userToSave} turns an active user into an inactive one. Only that
     * change counts: saving a user that stays active or stays inactive, activating a user again,
     * or creating a new user (no stored record) is not a deactivation.
     *
     * @param storedUser the {@link User} as currently stored, or {@code null} when there is none
     * @param userToSave the {@link User} about to be saved
     * @return {@code true} only when the stored user is active and the one being saved is not
     */
    static boolean deactivates(final User storedUser, final User userToSave) {
        return null != storedUser && storedUser.isActive()
                && null != userToSave && !userToSave.isActive();
    }

    /**
     * Ends the sessions of the user tracked on this node (see
     * {@link SessionMonitor#endSessionsOf(String)}) once the surrounding transaction commits, so
     * the sessions only end when the change that made them unusable is stored. With no transaction
     * open, the sessions end right away. The caller's own session is among them when it belongs
     * to that user: a user making their own account inactive, or an administrator impersonating the
     * user through Login As.
     *
     * @param userId the id of the user whose tracked sessions end
     * @throws DotDataException if the commit listener cannot be registered
     */
    private void endTrackedSessionsOnCommit(final String userId) throws DotDataException {
        HibernateUtil.addSyncCommitListener(() -> SessionMonitor.endSessionsOf(userId));
    }

    /**
     * Saves the user. When {@code validatePassword} is true the password on {@code userToSave} is a
     * new plain-text password: it is checked against the password policy and hashed, and after the
     * save {@link #invalidateLoginTokens(String)} runs in the same transaction, so login tokens
     * issued before the change stop working.
     */
    @WrapInTransaction
    @Override
    public void save(User userToSave, User user, boolean validatePassword,
            boolean respectFrontEndRoles) throws DotDataException,
            DotSecurityException, DuplicateUserException {
        String pwd = userToSave.getPassword();
        if (validatePassword) {
            PasswordTrackerLocalManager passwordTracker = PasswordTrackerLocalManagerFactory
                    .getManager();
            try {
                if (!passwordTracker.isValidPassword(userToSave.getUserId(),
                        pwd)) {
                    logPasswordRejection(userToSave.getUserId(), user, pwd);
                    // Get the first validation error and display it
                    throw new DotDataException(passwordTracker
                            .getValidationErrors().get(0).toString(),"User-Info-Save-Password-Failed");
                }
            } catch (PortalException | SystemException e) {
                throw new DotDataException(
                        "An error occurred during the save process.");
            }

            // Use new password hash method
            try {
                userToSave.setPassword(PasswordFactoryProxy.generateHash(pwd));
                // flag it as hashed so EncryptPlainPasswordsJob doesn't hash the hash
                userToSave.setPasswordEncrypted(true);
            } catch (PasswordException e) {
                Logger.error(UserAPIImpl.class, "An error occurred generating the hashed password for userId: " + userToSave.getUserId(), e);
                throw new DotDataException("An error occurred generating the hashed password.");
            }
            userToSave.setFailedLoginAttempts(0);
        }
        save(userToSave, user, respectFrontEndRoles);
        if (validatePassword) {
            // A new password set by an administrator (or the user) unlocks an account locked out by failed logins
            LoginLockout.getInstance().clear(userToSave.getUserId());
            userToSave.setRememberMeToken(invalidateLoginTokens(userToSave.getUserId()));
        }
    }

    @Override
    public void delete(User userToDelete, User user, boolean respectFrontEndRoles) throws DotDataException,	DotSecurityException {
        if (userToDelete.getUserId() == null) {
            throw new DotDataException("Can't delete a user without a userId");
        }
        if(!permissionAPI.doesUserHavePermission(userProxyAPI.getUserProxy(userToDelete,APILocator.getUserAPI().getSystemUser(), false), PermissionAPI.PERMISSION_EDIT, user, respectFrontEndRoles)){
            throw new DotSecurityException("User doesn't have permission to userToDelete the user which is trying to be saved");
        }
        delete(userToDelete,user, user, respectFrontEndRoles);
    }

    /**
     * Deletes the user after moving every reference it owns (content, folders, templates,
     * workflows, bundles and the rest) to {@code replacementUser} and removing its roles. The
     * deleted user's sessions tracked on this node are ended once the transaction commits.
     *
     * @param userToDelete          the {@link User} to delete
     * @param replacementUser       the {@link User} that takes over its references
     * @param user                  the {@link User} making the change
     * @param respectFrontEndRoles  whether front-end roles count for the permission check
     * @throws DotDataException      a reference cannot be moved or the user cannot be deleted
     * @throws DotSecurityException  {@code user} may not delete {@code userToDelete}
     */
    @WrapInTransaction
    @Override
    public void delete(User userToDelete, User replacementUser, User user, boolean respectFrontEndRoles) throws DotDataException,	DotSecurityException {
        if (!UtilMethods.isSet(userToDelete) || userToDelete.getUserId() == null) {
            throw new DotDataException("Can't delete a user without a userId");
        }
        if (!UtilMethods.isSet(replacementUser) || replacementUser.getUserId() == null) {
            throw new DotDataException("Can't delete a user without a replacement userId");
        }
        if (userToDelete.getUserId() == replacementUser.getUserId()) {
            throw new DotDataException("Can't delete a user without a replacement userId");
        }
        if (getAnonymousUser().getUserId() == userToDelete.getUserId()){
            throw new DotDataException("Anonymous user can not be deleted.");
        }
        if(!permissionAPI.doesUserHavePermission(userProxyAPI.getUserProxy(userToDelete,APILocator.getUserAPI().getSystemUser(), false), PermissionAPI.PERMISSION_EDIT, user, respectFrontEndRoles)){
            throw new DotSecurityException("User doesn't have permission to userToDelete the user which is trying to be saved");
        }

        //replace the user reference in Inodes
        logDelete(DeletionStage.BEGINNING, userToDelete, user, "Inodes");

        InodeFactory.updateUserReferences(userToDelete.getUserId(), replacementUser.getUserId());

        //replace the user reference in Folders
        APILocator.getFolderAPI().updateUserReferences(userToDelete.getUserId(), replacementUser.getUserId());

        logDelete(DeletionStage.END, userToDelete, user, "Inodes");

        //replace the user reference in Identifier
        logDelete(DeletionStage.BEGINNING, userToDelete, user, "Identifier");

        APILocator.getIdentifierAPI().updateUserReferences(userToDelete.getUserId(), replacementUser.getUserId());

        logDelete(DeletionStage.END, userToDelete, user, "Identifier");

        //replace the user references in contentlets
        logDelete(DeletionStage.BEGINNING, userToDelete, user, "Contentlets");

        ContentletAPI conAPI = APILocator.getContentletAPI();
        conAPI.updateUserReferences(userToDelete,replacementUser.getUserId(), user);

        logDelete(DeletionStage.END, userToDelete, user, "Contentlets");

        //replace the user references in menulink
        logDelete(DeletionStage.BEGINNING, userToDelete, user, "Menulinks");

        MenuLinkAPI menuAPI = APILocator.getMenuLinkAPI();
        menuAPI.updateUserReferences(userToDelete.getUserId(), replacementUser.getUserId());

        logDelete(DeletionStage.END, userToDelete, user, "Menulinks");

        //replace the user references in HostVariables
        logDelete(DeletionStage.BEGINNING, userToDelete, user, "HostVariables");
        APILocator.getHostVariableAPI().updateUserReferences(userToDelete.getUserId(), replacementUser.getUserId());
        logDelete(DeletionStage.END, userToDelete, user, "HostVariables");

        //replace user references in containers
        logDelete(DeletionStage.BEGINNING, userToDelete, user, "Containers");

        ContainerAPI contAPI = APILocator.getContainerAPI();
        contAPI.updateUserReferences(userToDelete.getUserId(), replacementUser.getUserId());

        logDelete(DeletionStage.END, userToDelete, user, "Containers");

        //replace user references in templates
        logDelete(DeletionStage.BEGINNING, userToDelete, user, "Templates");

        TemplateAPI temAPI = APILocator.getTemplateAPI();
        temAPI.updateUserReferences(userToDelete.getUserId(), replacementUser.getUserId());

        logDelete(DeletionStage.END, userToDelete, user, "Templates");

        RoleAPI roleAPI = APILocator.getRoleAPI();
        Role userRole = roleAPI.loadRoleByKey(userToDelete.getUserId());
        Role replacementUserRole = roleAPI.loadRoleByKey(replacementUser.getUserId());

        //replace the user reference in workflows
        logDelete(DeletionStage.BEGINNING, userToDelete, user, "Workflows");

        WorkflowAPI wofAPI = APILocator.getWorkflowAPI();
        wofAPI.updateUserReferences(userToDelete.getUserId(), userRole.getId(), replacementUser.getUserId(),replacementUserRole.getId());

        logDelete(DeletionStage.END, userToDelete, user, "Workflows");

        //replace the user reference in publishing bundles
        logDelete(DeletionStage.BEGINNING, userToDelete, user, "Publishing Bundles");

        bundleAPI.updateOwnerReferences(userToDelete.getUserId(), replacementUser.getUserId());

        logDelete(DeletionStage.END, userToDelete, user, "Publishing Bundles");

        //removing user roles
        permissionAPI.removePermissionsByRole(userRole.getId());
        roleAPI.removeAllRolesFromUser(userToDelete);

        /**
         * Need to edit user name role system value
         * to allow delete the role
         * */
        userRole.setSystem(false);
        userRole=roleAPI.save(userRole);
        roleAPI.delete(userRole);

        /*Delete role*/
        userFactory.delete(userToDelete);

        endTrackedSessionsOnCommit(userToDelete.getUserId());
    }

    /**
     *
     * @author Daniel Silva
     * @version 3.7
     * @since Jul 25, 2016
     *
     */
    private enum DeletionStage {
        BEGINNING,
        END
    }

    /**
     *
     * @param stage
     * @param userToDelete
     * @param user
     * @param referenceType
     */
    private void logDelete(DeletionStage stage, User userToDelete, User user, String referenceType) {

        String userToDeleteStr = userToDelete.getUserId() + "/" + userToDelete.getFullName();

        try {
            String msg = stage==DeletionStage.BEGINNING
                    ?
                    MessageFormat.format(LanguageUtil.get(user,
                            "com.dotmarketing.business.UserAPI.delete.beginning"), userToDeleteStr, referenceType)
                    :
                            MessageFormat.format(LanguageUtil.get(user,
                                    "com.dotmarketing.business.UserAPI.delete.end"), userToDeleteStr, referenceType);

            Logger.info(this, msg);

        } catch (LanguageException e) {
            Logger.error(this, "Error logging info of Delete user operation. User: " + userToDeleteStr);
        }
    }

    @Override
    public boolean isCMSAdmin(User user) throws DotDataException {
        RoleAPI roleAPI = APILocator.getRoleAPI();
        return roleAPI.doesUserHaveRole(user, roleAPI.loadCMSAdminRole());
    }

    /**
     * Writes one security log entry for a rejected password: the target user, the acting user, the
     * entry point of the request (or {@code internal} when there is none) and the rule that failed.
     * The password, its length and anything derived from it are never written. The client address
     * is added by {@link SecurityLogger} itself. A failure to log never changes the outcome of the
     * rejection.
     *
     * @param targetUserId the user whose password was refused
     * @param actingUser the user making the change, may be {@code null}
     * @param password the rejected password, used only to tell which rule it breaks
     */
    private void logPasswordRejection(final String targetUserId, final User actingUser, final String password) {
        try {
            final HttpServletRequest request = HttpServletRequestThreadLocal.INSTANCE.getRequest();
            final String entryPoint = null != request
                    ? request.getMethod() + " " + request.getRequestURI() : "internal";
            final PasswordRejectionReason reason = PasswordRejectionReason.classify(password,
                    PropsUtil.get(PropsUtil.PASSWORDS_REGEXPTOOLKIT_PATTERN));
            final String actingUserId = null != actingUser ? actingUser.getUserId() : "unknown";
            SecurityLogger.logWarn(UserAPIImpl.class, () -> "Password rejected: target="
                    + PasswordRejectionReason.sanitizeForLog(targetUserId)
                    + ", actor=" + PasswordRejectionReason.sanitizeForLog(actingUserId)
                    + ", entry=" + PasswordRejectionReason.sanitizeForLog(entryPoint)
                    + ", rule=" + reason);
        } catch (final RuntimeException e) {
            Logger.debug(UserAPIImpl.class, () -> "Could not log the rejected password: " + e.getMessage());
        }
    }

    /**
     * Sets a new password on the user and saves it. After the save,
     * {@link #invalidateLoginTokens(String)} runs in the same transaction, so login tokens issued
     * before the change stop working.
     */
    @WrapInTransaction
    @Override
    public void updatePassword(User user, String newpass, User currentUser, boolean respectFrontEndRoles) throws DotDataException, DotInvalidPasswordException, DotSecurityException {
        if(!PwdToolkitUtil.validate(newpass)) {
            logPasswordRejection(null != user ? user.getUserId() : null, currentUser, newpass);
            throw new DotInvalidPasswordException("Invalid password");
        }

        // Use new password hash method
        try {
            user.setPassword(PasswordFactoryProxy.generateHash(newpass));
        } catch (PasswordException e) {
            Logger.error(UserAPIImpl.class, "An error occurred generating the hashed password for userId: " + user.getUserId(), e);
            throw new DotDataException("An error occurred generating the hashed password.");
        }

        user.setIcqId("");
        user.setPasswordReset(GetterUtil.getBoolean(
                PropsUtil.get(PropsUtil.PASSWORDS_CHANGE_ON_FIRST_USE)));
        user.setFailedLoginAttempts(0);
        save(user, currentUser, respectFrontEndRoles);
        // A new password (reset token flow or set by an administrator) unlocks an account locked out by failed logins
        LoginLockout.getInstance().clear(user.getUserId());
        user.setRememberMeToken(invalidateLoginTokens(user.getUserId()));
    }

    /**
     * Stores a new random UUID as the user's login token id, with a single-column update that
     * leaves the other user fields untouched. A random UUID works because a login JWT is accepted
     * only while its id matches the stored value, and no token issued so far carries the new one;
     * {@link UserAPI#invalidateLoginTokens(String)} has the full contract.
     */
    @WrapInTransaction
    @Override
    public String invalidateLoginTokens(final String userId) throws DotDataException {
        final String rememberMeToken = UUIDGenerator.uuid();
        userFactory.updateRememberMeToken(userId, rememberMeToken);
        return rememberMeToken;
    }

    @WrapInTransaction
    @Override
    public void markToDelete(User userToDelete) throws DotDataException {
        userToDelete.setDeleteInProgress(true);
        userToDelete.setDeleteDate(Calendar.getInstance().getTime());
        userFactory.save(userToDelete);
    }

    @CloseDBIfOpened
    @Override
    public List<User> getUnDeletedUsers() throws DotDataException {
        return userFactory.getUnDeletedUsers();
    }

}
