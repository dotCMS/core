package com.dotmarketing.cms.login.factories;

import com.dotcms.auth.LoginLockout;
import com.dotcms.cms.login.PreventSessionFixationUtil;
import com.dotcms.concurrent.lock.DotKeyLockManager;
import com.dotcms.concurrent.lock.DotKeyLockManagerBuilder;
import com.dotcms.enterprise.PasswordFactoryProxy;
import com.dotcms.enterprise.de.qaware.heimdall.PasswordException;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.DuplicateUserException;
import com.dotmarketing.business.LoginAsSession;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portal.struts.DotCustomLoginPostAction;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.WebKeys;
import com.liferay.portal.NoSuchUserException;
import com.liferay.portal.ejb.UserManagerUtil;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import com.liferay.portal.util.PortalUtil;
import com.liferay.util.Validator;

import io.vavr.control.Try;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;


/**
 * @author will
 *
 */
@Deprecated
public class LoginFactory {


    private static final String LOCK_PREFIX = "UserIdLogin:";
    private static final DotKeyLockManager<String> lockManager = DotKeyLockManagerBuilder.newLockManager("LOGIN_LOCK");
    

    /**
     * Re-establishes a verified cookie or SSO identity only after active-account and admin-site
     * policy checks. An existing session for the same identity is revalidated without replacement.
     *
     * @param userId the verified user ID, encrypted ID or company-scoped email
     * @param request the login request
     * @param response the response used by the login flow
     * @return true when login policy permits the identity
     */
    public static boolean doCookieLogin(String userId, HttpServletRequest request, HttpServletResponse response) {

        try {
            return lockManager.tryLock(LOCK_PREFIX + userId, () -> {

                // Check the incoming SSO identity, not a possibly different existing session user.
                final String currentUserId = PortalUtil.getUserId(request);
                final String decryptedId = Try.of(() -> PublicEncryptionFactory.decryptString(userId)).getOrElse(userId);
                final String resolvedId = Validator.isEmailAddress(decryptedId)
                        ? UserManagerUtil.getUserId(PortalUtil.getCompany(request).getCompanyId(), decryptedId)
                        : decryptedId;
                final User user = APILocator.getUserAPI()
                        .loadUserById(resolvedId, APILocator.getUserAPI().getSystemUser(), false);

				if(user == null) {
					SecurityLogger.logInfo(LoginFactory.class,"Auto login failed (No user found) from  id: " + userId);
					return false;
				}

				if(!user.isActive()){
					SecurityLogger.logInfo(LoginFactory.class,"Auto login failed (User is not active) for user: "+ user.getEmailAddress() + " id: " +user.getUserId());
					return false;
				}


                if (!APILocator.getAdminSiteAPI().isBackendLoginAllowed(user, request)) {
                    SecurityLogger.logInfo(LoginFactory.class, "Cookie/SSO login rejected by admin-site policy.");
                    return false;
                }
                if (user.getUserId().equals(currentUserId)) {
                    return true;
                }

                final boolean backend = user.isBackendUser() || user.isAdmin();
                if (!backend && !user.isFrontendUser()) {
                    return false;
                }

                // Session rotation copies attributes, including any previous Login As identity.
                final HttpSession session = PreventSessionFixationUtil.getInstance().preventSessionFixation(request, true);
                session.removeAttribute(com.liferay.portal.util.WebKeys.PRINCIPAL_USER_ID);
                session.removeAttribute(LoginAsSession.SESSION_KEY);
                if (backend) {
                    session.removeAttribute(WebKeys.VISITOR);
                    session.setAttribute(com.liferay.portal.util.WebKeys.USER_ID, user.getUserId());
                } else {
                    session.removeAttribute(com.liferay.portal.util.WebKeys.USER_ID);
                }

                session.setAttribute(WebKeys.CMS_USER, user);
                request.setAttribute(com.liferay.portal.util.WebKeys.USER_ID, user.getUserId());
                request.setAttribute(com.liferay.portal.util.WebKeys.USER, user);
                SecurityLogger.logInfo(LoginFactory.class, "Successful cookie/SSO login for user " + user.getUserId());
                return true;

            });
        } catch (Throwable e) {
    		SecurityLogger.logInfo(LoginFactory.class,"Auto login failed (No user found) from : " + request.getRemoteAddr() + " :  " + e );

    		doLogout(request, response);

    		return false;

        }
    }

    /**
     * Signs a user in and puts them on the session, checking the password they typed.
     *
     * @param userName   the email address or user id, depending on the company's authentication type
     * @param password   the password typed by the user
     * @param rememberMe whether the login should be remembered beyond the session
     * @param request    the request the login was sent on
     * @param response   the response the session is established on
     * @return {@code true} when the user was signed in
     * @throws NoSuchUserException when dotCMS holds no account for the given name
     */
	public static boolean doLogin(String userName, String password, boolean rememberMe, HttpServletRequest request,
			HttpServletResponse response) throws NoSuchUserException {
		return doLogin(userName, password, rememberMe, request, response, false);
	}

	/**
	 * Signs a user in and puts them on the session.
	 *
	 * <p>The password stored in dotCMS is checked unless {@code skipPasswordCheck} is set, which is
	 * how a login that already proved the identity some other way, such as the cookie login, signs
	 * the user in.</p>
	 *
	 * @param userName          the email address or user id, depending on the company's authentication type
	 * @param password          the password typed by the user, ignored when the check is skipped
	 * @param rememberMe        whether the login should be remembered beyond the session
	 * @param request           the request the login was sent on
	 * @param response          the response the session is established on
	 * @param skipPasswordCheck when {@code true} the identity is taken as already proven and no
	 *                          password is checked
	 * @return {@code true} when the user was signed in
	 * @throws NoSuchUserException when dotCMS holds no account for the given name
	 */
    public static boolean doLogin(String userName, String password, boolean rememberMe, HttpServletRequest request, HttpServletResponse response, boolean skipPasswordCheck) throws NoSuchUserException {
        try {
        	User user = null;
        	boolean match = false;
        	Company comp = com.dotmarketing.cms.factories.PublicCompanyFactory.getDefaultCompany();

        	if (comp.getAuthType().equals(Company.AUTH_TYPE_EA)) {
				if(userName.equalsIgnoreCase(APILocator.getUserAPI().getSystemUser().getEmailAddress())){
	        		SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login with email as " + userName + " from IP: " + request.getRemoteAddr());

					return false;
				}
			} else {
				if(userName.equalsIgnoreCase(APILocator.getUserAPI().getSystemUser().getUserId())){
	        		SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login with userID as " + userName + " from IP: " + request.getRemoteAddr());

					return false;
				}
			}

            final String resolvedId = Company.AUTH_TYPE_EA.equals(comp.getAuthType())
                    ? UserManagerUtil.getUserId(comp.getCompanyId(), userName) : userName;
            user = APILocator.getUserAPI().loadUserById(resolvedId,
                    APILocator.getUserAPI().getSystemUser(), false);

            if ((user == null) || (!UtilMethods.isSet(user.getEmailAddress()))) {
        		SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login or no email set for " + userName + " from IP: " + request.getRemoteAddr());

            	throw new NoSuchUserException();
            }

            if (user.isNew() || (!user.isActive() && (skipPasswordCheck
                    || !Config.getBooleanProperty("ALLOW_INACTIVE_ACCOUNTS_TO_LOGIN", false)))) {
        		SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login to an inactive account as " + userName + " from IP: " + request.getRemoteAddr());

            	return false;
            }
            match = true;
            if (!skipPasswordCheck) {
            // Validate password and rehash when is needed. Refused while a lockout applies to this
            // address or account; a failure counts toward the lock.
            match = LoginLockout.getInstance().passwordMatch(password, user,
            		LoginLockout.clientAddress(request), (secret, candidate) -> false);
            }

            if (match && !APILocator.getAdminSiteAPI().isBackendLoginAllowed(user, request)) {
                SecurityLogger.logInfo(LoginFactory.class, "Login rejected by admin-site policy.");
                return false;
            }

            if (match) {
                if (!hasLoginRole(user)) {
                    SecurityLogger.logInfo(LoginFactory.class, "Login rejected: no frontend or backend role.");
                    return false;
                }

            	user.setLastLoginDate(new java.util.Date());
				user.setLastLoginIP(request.getRemoteAddr());
            	APILocator.getUserAPI().save(user,APILocator.getUserAPI().getSystemUser(),false);

            } else {

				SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login as " + userName + " from IP: " + request.getRemoteAddr());

            }

            // if passwords match
            if (match) {
            	final HttpSession session = PreventSessionFixationUtil.getInstance().preventSessionFixation(request, true);
            	session.removeAttribute(com.dotmarketing.util.WebKeys.VISITOR);
                // session stuff
                session.setAttribute(WebKeys.CMS_USER, user);

                //set personalization stuff on session
				// ....

        		SecurityLogger.logInfo(LoginFactory.class,"User " + userName + " has sucessfully logged in from IP: " + request.getRemoteAddr());

                return true;
            }
        } catch (NoSuchUserException e) {
            Logger.debug(LoginFactory.class, e, () -> "User " + userName + " does not exist.");
			SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login as " + userName + " has been made from IP: " + request.getRemoteAddr());
        	throw e;
        } catch (Exception e) {
            Logger.error(LoginFactory.class, "Login Failed: " + e, e);
			SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login as " + userName + " has been made from IP: " + request.getRemoteAddr());
        }

        return false;
    }


    /**
     * Checks login roles after the account and admin-site checks. For an opted-in inactive
     * account, check membership without granting active-user permissions.
     *
     * @param user the authenticated account
     * @return whether the account has a frontend or backend role
     * @throws DotDataException if role membership cannot be read
     */
    private static boolean hasLoginRole(final User user) throws DotDataException {
        if (user.isActive()) {
            return user.isFrontendUser() || user.isBackendUser();
        }

        final RoleAPI roles = APILocator.getRoleAPI();
        return !user.isAnonymousUser() && (roles.doesUserHaveRole(user, roles.loadFrontEndUserRole())
                || roles.doesUserHaveRole(user, roles.loadBackEndUserRole()));
    }

	/**
    * Checks a user's credentials without creating a session. The password stored in dotCMS is
    * always checked, under the same login lockout as a login that does create a session.
    *
    * @param userName the email address or user id, depending on the company's authentication type
    * @param password the password typed by the user
    * @return {@code true} if the credentials are valid, {@code false} otherwise
    */
    public static boolean doLogin(String userName, String password) throws NoSuchUserException {
        try {
        	User user = null;
        	boolean match = false;
        	Company comp = com.dotmarketing.cms.factories.PublicCompanyFactory.getDefaultCompany();

        	if (comp.getAuthType().equals(Company.AUTH_TYPE_EA)) {
 				if(userName.equalsIgnoreCase(APILocator.getUserAPI().getSystemUser().getEmailAddress())){
 					SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login as " + userName + " has been made  - you cannot login as the system user");

 					return false;
 				}
 			} else {
 				if(userName.equalsIgnoreCase(APILocator.getUserAPI().getSystemUser().getUserId())){
 					SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login as " + userName + " has been made  - you cannot login as the system user");

 					return false;
 				}
 			}

 	            if (comp.getAuthType().equals(Company.AUTH_TYPE_EA)) {
 	            	user = APILocator.getUserAPI().loadByUserByEmail(userName, APILocator.getUserAPI().getSystemUser(), false);
 	            } else {
 	            	user = APILocator.getUserAPI().loadUserById(userName, APILocator.getUserAPI().getSystemUser(), false);
 	            }

 	            if ((user == null) || (!UtilMethods.isSet(user.getEmailAddress()))) {
 					SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login as " + userName + " has been made  - user cannot be found");

 	            	throw new NoSuchUserException();
 	            }

 	            if (user.isNew() ||
 	            		(!Config.getBooleanProperty("ALLOW_INACTIVE_ACCOUNTS_TO_LOGIN", false) && !user.isActive())) {
 					SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login as " + userName + " has been made  - user is marked inactive");

 	            	return false;
 	            }

                // Refused while a lockout applies to this address or account; a failure counts toward the lock.
                match = LoginLockout.getInstance().passwordMatch(password, user);

            // if passwords match
            if (match) {
                return true;
            }
        } catch (NoSuchUserException e) {
			SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login as " + userName + " has been made :" + e);

        	throw e;
        } catch (Exception e) {
			SecurityLogger.logInfo(LoginFactory.class,"An invalid attempt to login as " + userName + " has been made :" + e);

        }

        return false;
    }

    public static void doLogout(HttpServletRequest request, HttpServletResponse response) {
        request.getSession().removeAttribute("PENDING_ALERT_SEEN");
        request.getSession().removeAttribute("createAccountForm");
        request.getSession().removeAttribute("checkoutForm");
        request.getSession().removeAttribute(WebKeys.CMS_USER);
        request.getSession().removeAttribute(WebKeys.REDIRECT_AFTER_LOGIN);
        request.getSession().removeAttribute(WebKeys.LOGGED_IN_USER_CATS);
        request.getSession().removeAttribute(WebKeys.LOGGED_IN_USER_TAGS);
        request.getSession().removeAttribute(WebKeys.USER_FAVORITES);
        request.getSession().removeAttribute(WebKeys.VISITOR);
        request.getSession().invalidate();
    }

    /**
     * Checks whether the password a user typed matches the one stored for that user. The typed
     * password is always hashed before it is compared: against the stored secure hash, or, for
     * values stored in the older digest format, against the digest of the typed password. A
     * stored value is never compared directly with the typed text. When an older format matches,
     * the stored value is upgraded to a secure hash and saved.
     *
     * <p>The value {@link DotCustomLoginPostAction#FAKE_PASSWORD} is what older versions stored
     * for accounts synced from an external directory. Nothing writes it any more, and it never
     * matches, so a row left holding it cannot be signed in to.</p>
     *
     * @param password the password typed by the user
     * @param user     the {@link User}, loaded from the database with all its information,
     *                 because it is saved again when its stored password needs upgrading
     * @return {@code true} if the password matches, {@code false} otherwise
     */
    public static boolean passwordMatch(final String password, final User user) {
        if (DotCustomLoginPostAction.FAKE_PASSWORD.equals(password)) {
            return false;
        }

        if (!UtilMethods.isSet(user.getPassword())) {
            // Nothing to verify against. The hash verifier rejects a null or empty stored
            // value with an unchecked exception, which would surface as a server error
            // rather than as failed credentials.
            return false;
        }

        boolean needsToRehashPassword = false;

        try {
            if (PasswordFactoryProxy.isUnsecurePasswordHash(user.getPassword())) {
                // Older digest format: only the digest of the typed password can match it
                final boolean match = user.getPassword().equals(PublicEncryptionFactory.digestString(password));

                // Bad credentials
                if (!match) {
                    return false;
                }

                // Force password rehash
                needsToRehashPassword = true;
            } else {
                final PasswordFactoryProxy.AuthenticationStatus authStatus = PasswordFactoryProxy.authPassword(password,
                        user.getPassword());

                // Bad credentials
                if (authStatus.equals(PasswordFactoryProxy.AuthenticationStatus.NOT_AUTHENTICATED)) {
                    return false;
                }

                // Force password rehash
                if (authStatus.equals(PasswordFactoryProxy.AuthenticationStatus.NEEDS_REHASH)) {
                    needsToRehashPassword = true;
                }
            }
            if (needsToRehashPassword) {
				// Apply new hash to the password and update user
                user.setPassword(PasswordFactoryProxy.generateHash(password));
                user.setLastLoginDate(new java.util.Date());
                APILocator.getUserAPI().save(user, APILocator.getUserAPI().getSystemUser(), false);
                SecurityLogger.logInfo(LoginFactory.class, String.format("User (%s) password was re-hashed 600000 times", user.getUserId()));
            }
        } catch (final PasswordException | DuplicateUserException | DotDataException | DotSecurityException e) {
            Logger.error(LoginFactory.class, "Error validating password from userId: " + user.getUserId(), e);
            return false;
        }

        return true;
    }

}
