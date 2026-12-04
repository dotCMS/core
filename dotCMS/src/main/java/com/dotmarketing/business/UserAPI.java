package com.dotmarketing.business;

import com.dotcms.rest.api.v1.authentication.DotInvalidTokenException;
import com.dotcms.util.pagination.OrderDirection;
import com.dotmarketing.common.util.SQLUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.liferay.portal.model.User;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * UserAPI is an API intended to be a helper class for class to get User
 * entities. Classes within the dotCMS should use this API for user management.
 * The UserAPI does not do cache management. It delegates this responsibilities
 * to underlying classes.
 * 
 * @author Jason Tesser
 * @version 1.9
 * @since 1.6
 */
public interface UserAPI {
	
	final static String SYSTEM_USER_ID = "system";

	final static String CMS_ANON_USER_ID="anonymous";

	final static String SYSTEM_USER_EMAIL = "system@dotcms.systemuser";

	final static String CMS_ANON_USER_EMAIL = "anonymous@dotcms.anonymoususer";
	
	
	
	/**
	 * Used to encrypt a User's userid
	 * @param userId
	 * @return
	 * @throws DotStateException if userid doesn't exist
	 */
	public String encryptUserId(java.lang.String userId) throws DotStateException;

	/**
	 *
	 * @param userId - UserID being searched for
	 * @param user - The user who is requesting the user to be returned
	 * @param respectFrontEndRoles
	 * @return
	 * @throws DotDataException
	 */
	public User loadUserById(String userId, User user, boolean respectFrontEndRoles) throws DotDataException, DotSecurityException, NoSuchUserException;

	/**
	 *
	 * @param userId - UserID being searched for
	 * @return
	 * @throws DotDataException
	 */
	public User loadUserById(String userId) throws DotDataException, DotSecurityException, NoSuchUserException;

	/**
	 * This method finds a User by email, if the user was not found it returns a new user instance
	 * ready to be filled and stored. This methods pulls a new userid from liferay counters.
	 * If the user is not found it will return a new user.
	 * @param email
	 * @param user - The user who is requesting the user to be returned
	 * @param respectFrontEndRoles
	 * @return User
	 * @version 1.9
	 * @since 1.9
	 */
	public User loadByUserByEmail(String email, User user, boolean respectFrontEndRoles) throws DotDataException, DotSecurityException, NoSuchUserException;

	/**
	 * This method return a list of all the existing users in the cms.  It will ALWAYS hit the database
	 * @param begin
	 * @param end
	 * @return
	 * @throws DotDataException
	 */
	public  List<User> findAllUsers (int begin, int end) throws DotDataException;

	/**
	 * This method return a list of all the existing users in the cms.  It will ALWAYS hit the database
	 * @return
	 * @throws DotDataException
	 */
	public  List<User> findAllUsers () throws DotDataException;

	/**
	 * This method returns a list of users whose names are like the string passed in.
	 * This method WILL hit the DB EVERY time
	 * @param filter compare string
	 * @param start First element to display. For a negative value, zero is assumed.
	 * @param limit Max number of elements to show. For a negative value, zero is assumed.
	 * @param user
	 * @param respectFrontEndRoles
	 * @return
	 * @throws DotDataException
	 */
	public List<User> getUsersByName(String filter, int start,int limit, User user, boolean respectFrontEndRoles) throws  DotDataException;

	public List<User> getUsersByName(String filter, List<Role> roles, int start,int limit) throws DotDataException;

	/**
	 * Returns a list of Users in dotCMS that match the specified search criteria. It's worth noting that this method
	 * WILL hit the database EVERY time.
	 *
	 * @param filter          Any character sequence that might be present in a User's ID, first name, last name, email
	 *                        address, or the combination of their first and last name. For example, for a {@code
	 *                        filter} value of {@code "hn Do"}, the User named {@code "John Doe"} will match this
	 *                        filter.
	 * @param roles           The list of {@link Role} objects that Users must match.
	 * @param start           The start page of the result set, for pagination purposes.
	 * @param limit           The end or limit page of the result set, for pagination purposes.
	 * @param filteringParams Additional filtering parameters for the query. Please refer to {@link FilteringParams}.
	 *
	 * @return The list of {@link User} objects matching the specified search criteria.
	 *
	 * @throws DotDataException An error occurred when accessing the data source.
	 */
	List<User> getUsersByName(final String filter, final List<Role> roles, final int start, final int limit, final FilteringParams filteringParams) throws DotDataException;

	public long getCountUsersByName(String filter) throws DotDataException;

	public long getCountUsersByName(String filter, List<Role> roles) throws DotDataException;

	/**
	 * Returns the total number of Users matching the specified search criteria, applying the exact same exclusions as
	 * {@link #getUsersByName(String, List, int, int, FilteringParams)} so paginated counts stay consistent with the
	 * returned items.
	 *
	 * @param filter          Any character sequence that might be present in a User's ID, first name, last name, email
	 *                        address, or the combination of their first and last name.
	 * @param roles           The list of {@link Role} objects that Users must match.
	 * @param filteringParams Additional filtering parameters. Please refer to {@link FilteringParams}.
	 *
	 * @return The number of Users matching the specified search criteria.
	 *
	 * @throws DotDataException An error occurred when accessing the data source.
	 */
	long getCountUsersByName(String filter, List<Role> roles, FilteringParams filteringParams) throws DotDataException;
	/**
	 * Creates an instance of a user
     * @param userId Can be null
     * @param email Can be null
	 * @return
	 * @throws DotDataException
	 */
	public User createUser(String userId, String email) throws DotDataException, DuplicateUserException;

	/**
	 * This method return the default user of the system
	 * @return User
	 * @version 1.9
	 * @throws DotDataException
	 * @since 1.9
	 */
	public User getDefaultUser() throws DotDataException;

	/**
	 * 
	 * @return
	 * @throws DotDataException
	 */
	public User getSystemUser() throws DotDataException;

	 /**
	 * This method return an anonymous user, created to manage the submitContent macro with no user logged in
	 * @return User
	 * @throws DotDataException
	 */
	public User getAnonymousUser() throws DotDataException;

	/**
	 * Verify is exists a user with the specified email address
	 * @param email user email
	 * @return boolean
	 * @version 1.9
	 * @since 1.9
	 */
	public boolean userExistsWithEmail(String email) throws DotDataException, NoSuchUserException;

	/**
	 * This Method return the number of user that have a firstname, lastname or email like the filter string.
	 * For example all amount of user with lastName "Andrews"
	 * This method will ALWAYS hit DB
	 * @param filter Compare string
	 * @return long
	 * @version 1.9
	 * @throws DotDataException
	 */
    public long getCountUsersByNameOrEmail(String filter) throws DotDataException;
    
    /**
	 * This Method return the number of user that have a firstname, lastname or email like the filter string.
	 * For example all amount of user with lastName "Andrews", includes anonymous
	 * This method will ALWAYS hit DB
	 * @param filter Compare string
	 * @return long
	 * @version 1.9
	 * @throws DotDataException
	 */
    public long getCountUsersByNameOrEmailOrUserID(String filter) throws DotDataException;

    /**
	 * This Method return the number of user that have a firstname, lastname or email like the filter string.
	 * For example all amount of user with lastName "Andrews", this might exclude anonymous
	 * This method will ALWAYS hit DB
	 * @param filter Compare string
	 * @return long
	 * @throws DotDataException
	 */
    public long getCountUsersByNameOrEmailOrUserID(String filter, boolean includeAnonymous) throws DotDataException;

    /**
	 * Return the number of users whose first name, last name, or email are
	 * similar to the value specified in the {@code filter} parameter. For
	 * example, retrieving all users that match {@code filter = "and"} will
	 * return records like these:
	 * <ul>
	 * <li>Where {@code firstname = "Andrew"}</li>
	 * <li>Or {@code firstname = "Alexander"}</li>
	 * <li>Or {@code lastname = "Andrews"}</li>
	 * <li>Or {@code lastname = "Allmand"}</li>
	 * <li>Or {@code email = "john.anderson@domain.com"}</li>
	 * <li>Etc.</li>
	 * </ul>
	 * <p>
	 * If the filter is not specified, all users will be returned. This method 
	 * <b>ALWAYS</b> hits the database.
	 * 
	 * @param filter
	 *            - A set of characters that can match the value of the user's
	 *            first name, last name, or e-mail. If not specified, all users
	 *            will be returned.
	 * @param includeAnonymous
	 *            - If set to {@code true}, the "Anonymous" user will be
	 *            included in the result. Otherwise, set to {@code false}.
	 * @param includeDefault
	 *            - If set to {@code true}, the "Default" user will be included
	 *            in the result. Otherwise, set to {@code false}.
	 * @return The total count of users that match the specified criteria.
	 * @throws DotDataException
	 *             An error occurred when retrieving the information from the
	 *             database.
	 */
    public long getCountUsersByNameOrEmailOrUserID(String filter, boolean includeAnonymous, boolean includeDefault)
			throws DotDataException;

    /**
     * This method return a a paginated list of user that have a firstname, lastname or email like
     * the compare string passed
	 * This method will ALWAYS hit DB
     * @param filter compare string
     * @param page page to display
     * @param pageSize number of element to show in the page
     * @return List<User>
     * @version 1.9
     */
    public List<User> getUsersByNameOrEmail(String filter,int page,int pageSize) throws DotDataException;

    /**
     * Returns a list of users ids filtering by a given creation date
     * <br>This method will ALWAYS hit DB
     *
     * @param filterDate
     * @param page
     * @param pageSize   -1 for no limit
     * @return
     * @throws DotDataException
     */
    public List<String> getUsersIdsByCreationDate ( Date filterDate, int page, int pageSize ) throws DotDataException;

    /**
     * This method return a a paginated list of user that have a firstname, lastname or email like
     * the compare string passed, includes anonymous
	 * This method will ALWAYS hit DB
     * @param filter compare string
     * @param page page to display
     * @param pageSize number of element to show in the page
     * @return List<User>
     * @version 1.9
     */
    public List<User> getUsersByNameOrEmailOrUserID(String filter,int page,int pageSize) throws DotDataException;

    /**
     * This method return a a paginated list of user that have a firstname, lastname or email like
     * the compare string passed, this might exclude the anonymous user
	 * This method will ALWAYS hit DB
     * @param filter compare string
     * @param page page to display
     * @param pageSize number of element to show in the page
     * @return List<User>
     */
    public List<User> getUsersByNameOrEmailOrUserID(String filter,int page,int pageSize, boolean includeAnonymous) throws DotDataException;

    /**
	 * Return the list of {@link User} objects whose first name, last name, or
	 * email are similar to the value specified in the {@code filter} parameter.
	 * For example, retrieving all users that match {@code filter = "and"} will
	 * return records like these:
	 * <ul>
	 * <li>Where {@code firstname = "Andrew"}</li>
	 * <li>Or {@code firstname = "Alexander"}</li>
	 * <li>Or {@code lastname = "Andrews"}</li>
	 * <li>Or {@code lastname = "Allmand"}</li>
	 * <li>Or {@code email = "john.anderson@domain.com"}</li>
	 * <li>Etc.</li>
	 * </ul>
	 * <p>
	 * If the filter is not specified, all users will be returned. This method
	 * <b>ALWAYS</b> hits the database.
	 * 
	 * @param filter
	 *            - A set of characters that can match the value of the user's
	 *            first name, last name, or e-mail. If not specified, all users
	 *            will be returned.
	 * @param includeAnonymous
	 *            - If set to {@code true}, the "Anonymous" user will be
	 *            included in the result. Otherwise, set to {@code false}.
	 * @param includeDefault
	 *            - If set to {@code true}, the "Default" user will be included
	 *            in the result. Otherwise, set to {@code false}.
	 * @return The list of users that match the specified criteria.
	 * @throws DotDataException
	 *             An error occurred when retrieving the information from the
	 *             database.
	 */
    public List<User> getUsersByNameOrEmailOrUserID(String filter, int page,
			int pageSize, boolean includeAnonymous, boolean includeDefault, String roleId) throws DotDataException;

    /**
     * Save or update in db the user object
     * @param user - User to save
     * @param user - User to check permissions to save
     * @param respectFrontEndRoles
     */
    public void save(User userToSave, User user, boolean respectFrontEndRoles) throws DotDataException, DotSecurityException, DuplicateUserException;

    /**
	 * Save or update in DB the user object. If <code>validatePassword</code> is
	 * <code>true</code>, the specified password will be validated as per the
	 * portal security settings (character set, length, recycling policy, etc.)
	 * and then safely encrypted for database storage.
	 * <p>
	 * It's important to note that the password <b>must not be encrypted</b> for
	 * the validation to perform correctly. Otherwise, it will be ignored.
	 * 
	 * @param userToSave
	 *            - User to save
	 * @param user
	 *            - User to check permissions to save
	 * @param validatePassword
	 *            - If <code>true</code>, the specified password will be
	 *            validated and then properly encrypted, and the user is
	 *            flagged as having an encrypted password.
	 * @param respectFrontEndRoles
	 */
	public void save(User userToSave, User user, boolean validatePassword,
			boolean respectFrontEndRoles) throws DotDataException,
			DotSecurityException, DuplicateUserException;

    /**
     *
     * @param userToDelete
     * @param user
     * @param respectFrontEndRoles
     * @throws DotDataException
     * @throws DotSecurityException
     */
    public void delete(User userToDelete, User user, boolean respectFrontEndRoles) throws DotDataException, DotSecurityException;

    /**
     * Delete the specified user on the permission, users_cms_roles, cms_role, user_ tables and change the user references in the db with another replacement user
     * on the contentlet, containers, template, links, htmlpage, workflow_task, workflow_comment
     * inode and version info tables. 
     * @param userToDelete User to delete 
     * @param replacementUser User to replace the db reference of the user to delete
     * @param user User requesting the delete user
     * @param respectFrontEndRoles
     * @throws DotDataException If the user to delete or the replacement user are not set
     * @throws DotSecurityException If the user requesting the delete doesn't have permission
     */
    public void delete(User userToDelete, User replacementUser, User user, boolean respectFrontEndRoles) throws DotDataException,DotSecurityException;

	/**
	 * Returns true if the user is a cms admin
	 *
	 * @param user
	 * @return
	 * @throws DotDataException
	 * @throws DotRuntimeException
	 * @throws DotSecurityException
	 */
	public boolean isCMSAdmin(User user) throws DotDataException;
	
	/**
	 * Updates user password using PwdToolkitUtil validation.
	 * It uses Encriptor to put a password digest in the user record. 
	 * 
	 * @param user
	 * @param newpass
	 * @throws DotDataException
	 * @throws DotRuntimeException
	 */
	public void updatePassword(User user, String newpass, User currentUser, boolean respectFrontEndRoles) throws DotSecurityException, DotDataException, DotInvalidPasswordException;

	/**
	 * Makes every login token issued to the user so far unusable, by storing a new random UUID as
	 * the user's login token id ({@link User#getRememberMeToken()}).
	 * <p>
	 * A login JWT (the login cookie, also accepted as a Bearer header) carries the login token id
	 * the user had when it was issued, as its {@code jti}, and is accepted only while that id still
	 * equals the stored value. No token issued so far carries the new random value, so all of them
	 * fail that check from now on, on every node. The next login issues JWTs with the new value, so
	 * they work as usual. API tokens are checked against their own records, not this value, so they
	 * are not affected.
	 * <p>
	 * The user APIs change the login token id only through this method: on logout, on a password
	 * change, when revoking a user's login tokens, and to set the first value on login. (The legacy
	 * Liferay persistence also gives the user a fresh random value when it saves certain changes.)
	 * Only that column is written, so concurrent changes to other user fields are kept, and no save
	 * writes the value held by a {@link User} object, so saving one loaded earlier cannot bring an
	 * old value back.
	 *
	 * @param userId the id of the user whose login tokens are invalidated
	 * @return the new login token id, so a caller holding a {@link User} can keep it current
	 * @throws DotDataException if {@code userId} is blank or the new value cannot be stored
	 */
	String invalidateLoginTokens(String userId) throws DotDataException;

	/**
	 * 
	 * @param userToDelete
	 * @throws DotDataException
	 */
    public void markToDelete(User userToDelete) throws DotDataException;

    /**
     * 
     * @return
     * @throws DotDataException
     */
	public List<User> getUnDeletedUsers() throws DotDataException;

    User getAnonymousUserNoThrow();

  public List<User> getUsersByNameOrEmailOrUserID(String filter, int page, int pageSize, boolean includeAnonymous, String roleId)
        throws DotDataException;

  /**
   * Returns a list of users that
   * @param filter
   * @param includeAnonymous
   * @param includeDefault
   * @param roleId
   * @return
   * @throws DotDataException
   */
  public long getCountUsersByNameOrEmailOrUserID(String filter, boolean includeAnonymous, boolean includeDefault, String roleId)
      throws DotDataException;

	/**
	 * Get the userId by its token.
	 * If the token is not set a DotInvalidTokenException will be thrown
	 *
	 * @param token to search for
	 * @return userId that the token is associated with
	 */
	public Optional<String> getUserIdByToken(final String token)
            throws DotInvalidTokenException, DotDataException;

	/**
	 * This class allows you to provide more filtering criteria when retrieving lists of Users in dotCMS. Most of the
	 * search operations are meant for internal back-end use only.
	 */
	class FilteringParams {

		private final String orderBy;
		private final String orderDirection;

		private final boolean includeAnonymousUser;
		private final boolean includeDefaultUser;
		private final Boolean active;

		public static final String INCLUDE_ANONYMOUS_PARAM = "includeanonymous";
		public static final String INCLUDE_DEFAULT_PARAM = "includedefault";
		public static final String ORDER_BY_PARAM = "orderby";
		public static final String ORDER_DIRECTION_PARAM = "orderdirection";
		/**
		 * Extra-params key of the account-status filter: {@code "active"} or {@code "inactive"}, absent for no
		 * status filter. It matches the REST query parameter, so the pagination {@code Link} header, built from
		 * the extra params, keeps the filter.
		 */
		public static final String STATUS_PARAM = "status";
		/** Value of {@link #STATUS_PARAM} for users who can sign in. */
		public static final String STATUS_ACTIVE = "active";
		/** Value of {@link #STATUS_PARAM} for deactivated users. */
		public static final String STATUS_INACTIVE = "inactive";

		/**
		 * Creates an instance of the filtering params object with the provided criteria.
		 *
		 * @param builder The filtering params builder object.
		 */
		private FilteringParams(final Builder builder) {
			this.orderBy = builder.orderBy;
			this.orderDirection = builder.orderDirection;
			this.includeAnonymousUser = builder.includeAnonymousUser;
			this.includeDefaultUser = builder.includeDefaultUser;
			this.active = builder.active;
		}

		/**
		 * Maps a REST {@link OrderDirection} to the SQL direction token this class expects in
		 * {@link Builder#orderDirection(String)} / {@link #ORDER_DIRECTION_PARAM}: {@link SQLUtil#_DESC} for
		 * {@code DESC}, otherwise {@link SQLUtil#_ASC}. Shared by the resources that feed {@code UserPaginator}.
		 *
		 * @param direction The requested direction; {@code null} means ascending.
		 *
		 * @return The SQL direction token, leading space included.
		 */
		public static String sqlDirection(final OrderDirection direction) {
			return OrderDirection.DESC == direction ? SQLUtil._DESC : SQLUtil._ASC;
		}

		/**
		 * Returns the ordering criterion for the result list.
		 *
		 * @return The ordering criterion.
		 */
		public String orderBy() {
			return orderBy;
		}

		/**
		 * Returns the order direction for the result list, e.g., {@code ASC} or {@code DESC}.
		 *
		 * @return The order direction.
		 */
		public String orderDirection() {
			return orderDirection;
		}

		/**
		 * Returns whether the Anonymous User must be included in the result list or not.
		 *
		 * @return If the Anonymous User must be part of the result list, returns {@code true}.
		 */
		public boolean includeAnonymousUser() {
			return includeAnonymousUser;
		}

		/**
		 * Returns whether the Default User must be included in the result list or not.
		 *
		 * @return If the Default User must be part of the result list, returns {@code true}.
		 */
		public boolean includeDefaultUser() {
			return includeDefaultUser;
		}

		/**
		 * Returns the account status the result list is restricted to.
		 *
		 * @return {@code true} for active users only, {@code false} for inactive users only, or {@code null} when
		 * the list is not filtered by status.
		 */
		public Boolean active() {
			return active;
		}

		/**
		 * Internal builder class
		 */
		public static final class Builder {

			private String orderBy = null;
			private String orderDirection = SQLUtil._ASC;

			private boolean includeAnonymousUser = false;
			private boolean includeDefaultUser = false;
			private Boolean active = null;

			/**
			 * Specifies the criterion used to order the result list. Keep in mind that only a specific lit of columns
			 * can be used for this. Please refer to {@link SQLUtil#ORDERBY_WHITELIST}.
			 *
			 * @param orderBy The term used to order the result list.
			 */
			public void orderBy(String orderBy) {
				this.orderBy = orderBy;
			}

			/**
			 * The order direction for the result list. Defaults to ascending order: {@code "ASC"}.
			 *
			 * @param orderDirection The order direction.
			 */
			public void orderDirection(String orderDirection) {
				this.orderDirection = orderDirection;
			}

			/**
			 * Specifies whether the Anonymous User must be included in the result list or not. Keep in mind that,
			 * depending on the other filtering parameters, such a user might not be part of the result list either.
			 *
			 * @param includeAnonymousUser If the Anonymous User must be part of the result list, set it to {@code
			 * true}.
			 */
			public void includeAnonymousUser(boolean includeAnonymousUser) {
				this.includeAnonymousUser = includeAnonymousUser;
			}

			/**
			 * Specified whether the Anonymous User must be included in the result list or not. Keep in mind that,
			 * depending on the other filtering parameters, such a user might not be part of the result list either.
			 *
			 * @param includeDefaultUser If the Default User must be part of the result list, set it to {@code true}.
			 */
			public void includeDefaultUser(boolean includeDefaultUser) {
				this.includeDefaultUser = includeDefaultUser;
			}

			/**
			 * Restricts the result list to one account status.
			 *
			 * @param active {@code true} for active users only, {@code false} for inactive users only, or
			 *               {@code null} (the default) to leave the list unfiltered by status.
			 */
			public void active(final Boolean active) {
				this.active = active;
			}

			/**
			 * Maps a {@link #STATUS_PARAM} value to the account-active flag it filters by.
			 *
			 * @param status {@link #STATUS_ACTIVE} or {@link #STATUS_INACTIVE}, in any letter case.
			 *
			 * @return {@code true} for active, {@code false} for inactive.
			 *
			 * @throws IllegalArgumentException If the value is neither, so an unexpected value never silently
			 *                                  turns into an inactive-only filter.
			 */
			private static boolean toActive(final String status) {
				if (STATUS_ACTIVE.equalsIgnoreCase(status)) {
					return true;
				}
				if (STATUS_INACTIVE.equalsIgnoreCase(status)) {
					return false;
				}
				throw new IllegalArgumentException("Unknown user status: allowed values are '" + STATUS_ACTIVE
						+ "' and '" + STATUS_INACTIVE + "'");
			}

			/**
			 * Creates an instance of the {@link FilteringParams} class with the specified filtering criteria.
			 *
			 * @return An instance of the {@link FilteringParams} class.
			 */
			public FilteringParams build() {
				return new FilteringParams(this);
			}

			/**
			 * Creates an instance of the {@link FilteringParams} class based on the values specified in the provided
			 * Map. If any of the is not available, the default value provided by this Builder will be used instead.
			 *
			 * @return An instance of the {@link FilteringParams} class.
			 */
			public FilteringParams build(final Map<String, Object> extraParams) {
				this.orderBy = (String) extraParams.getOrDefault(ORDER_BY_PARAM, this.orderBy);
				this.orderDirection = (String) extraParams.getOrDefault(ORDER_DIRECTION_PARAM, this.orderDirection);
				this.includeAnonymousUser = (boolean) extraParams.getOrDefault(INCLUDE_ANONYMOUS_PARAM,
						this.includeAnonymousUser);
				this.includeDefaultUser = (boolean) extraParams.getOrDefault(INCLUDE_DEFAULT_PARAM,
						this.includeDefaultUser);
				if (extraParams.containsKey(STATUS_PARAM)) {
					this.active = toActive(String.valueOf(extraParams.get(STATUS_PARAM)));
				}
				return new FilteringParams(this);
			}

		}

	}

}
