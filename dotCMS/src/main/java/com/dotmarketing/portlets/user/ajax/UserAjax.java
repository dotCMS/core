package com.dotmarketing.portlets.user.ajax;

import static com.dotmarketing.business.ajax.DwrUtil.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.servlet.http.HttpServletRequest;
import com.dotcms.api.system.user.UserServiceFactory;
import com.dotcms.repackage.org.directwebremoting.WebContext;
import com.dotcms.repackage.org.directwebremoting.WebContextFactory;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.business.web.UserWebAPI;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.PortalException;
import com.liferay.portal.SystemException;
import com.liferay.portal.model.User;

/**
 * Provides utility methods that are accessed via DWR to build up the UI of the
 * dotCMS back-end. Most of user-related widgets use these services to display 
 * data.
 * 
 * @author root
 * @version 1.0
 * @since Mar 22, 2012
 *
 */
public class UserAjax {

	// Constants for internal use only
	public static final String USER_TYPE_VALUE = "user";
	public static final String ROLE_TYPE_VALUE = "role";

	/**
	 * 
	 * @param userId
	 * @return
	 * @throws DotDataException
	 * @throws DotSecurityException
	 * @throws PortalException
	 * @throws SystemException
	 */
	public Map<String, Object> getUserById(String userId) throws DotDataException,DotSecurityException, PortalException, SystemException {
		//auth
		User modUser = getLoggedInUser();
		UserWebAPI uWebAPI = WebAPILocator.getUserWebAPI();

		WebContext ctx = WebContextFactory.get();
		HttpServletRequest request = ctx.getHttpServletRequest();

		UserAPI uAPI = APILocator.getUserAPI();

		User user = null;
		try {

			user = uAPI.loadUserById(userId,modUser, !uWebAPI.isLoggedToBackend(request));

			Map<String, Object> aRecord = user.toMap();




			return aRecord;

		} catch (Exception e) {
			Logger.error(this, e.getMessage(), e);
			throw new DotDataException(e.getMessage(), e);
		}
	}

	/**
	 * 
	 * @param userId
	 * @param hostIdentifier
	 * @return
	 * @throws Exception
	 */
	public Map<String, Boolean> getUserRolesValues (String userId, String hostIdentifier) throws Exception {
		//auth
		User modUser = getLoggedInUser();

		Map<String, Boolean> userPerms = new HashMap<>();
		if(UtilMethods.isSet(userId)){
			RoleAPI roleAPI = APILocator.getRoleAPI();
			List<com.dotmarketing.business.Role> roles = roleAPI.loadRolesForUser(userId, false);
			for(com.dotmarketing.business.Role r : roles) {
				List<Permission> perms = APILocator.getPermissionAPI().getPermissionsByRole(r, false);
				for (Permission p : perms) {
					String permType = p.getType();
					permType = permType.equals(Folder.class.getCanonicalName())?"folderModifiable":
						 permType.equals(Template.class.getCanonicalName())?"templateModifiable":
						 permType.equals(Container.class.getCanonicalName())?"containerModifiable":"";

					Boolean hasPerm = userPerms.get(permType)!=null?userPerms.get(permType):false;

					 if(UtilMethods.isSet(permType) && p.getInode().equals(hostIdentifier)) {
						 userPerms.put(permType, hasPerm | (p.getPermission()==PermissionAPI.PERMISSION_EDIT ||
								 p.getPermission()==PermissionAPI.PERMISSION_PUBLISH));
					 }
				}
			}
		}
		return userPerms;
	}


	/**
	 * Returns a list of dotCMS users based on the specified search criteria.
	 * Two types of result can be obtained by calling this method:
	 * <ul>
	 * <li>If both the {@code assetInode} and the {@code permission} values
	 * <b>are set</b>, this method will return the list of users that have the
	 * specified permission type on the specified Inode.</li>
	 * <li>If the {@code assetInode} or the {@code permission} value <b>is NOT
	 * set</b>, this method will return a list of users based on the criteria
	 * specified in the {@code params} Map:
	 * <ul>
	 * <li>{@code query}: The String or characters that can match the first
	 * name, last name, or e-mail of a user. This is the same value that would
	 * be passed to the {@code LIKE} keyword in SQL. This value will be
	 * automatically sanitized to strip off malicious code.</li>
	 * <li>{@code start}: For pagination purposes. The bottom range of records
	 * to include in the result.</li>
	 * <li>{@code end}: For pagination purposes. The top range of records to
	 * include in the result.</li>
	 * <li>{@code includeAnonymous}: Set to {@code true} if anonymous users will
	 * be included in the result list. Otherwise, set to {@code false}.</li>
	 * <li>{@code includeDefault}: Set to {@code true} if the default user will
	 * be included in the result list. Otherwise, set to {@code false}.</li>
	 * </ul>
	 * </li>
	 * </ul>
	 * 
	 * @param assetInode
	 *            - (Optional) The Inode of the asset that one or more users
	 *            have permission on.
	 * @param permission
	 *            - (Optional) The type of permission assigned to the specified
	 *            asset.
	 * @param params
	 *            - Additional parameters for more specific queries.
	 * @return A {@code Map} containing the dotCMS users that match the filter
	 *         criteria.
	 * @throws Exception
	 *             An error occurred when retrieving the user list.
	 */
	public Map<String, Object> getUsersList(String assetInode, String permission, Map<String, String> params) throws Exception {
		// Validate if this logged in user has the required permissions to access the users portlet
		validateUsersPortletPermissions(getLoggedInUser());
		return UserServiceFactory.getInstance().getUserService().getUsersList(assetInode, permission, params);
	}

	/**
	 * 
	 * @param assetInode
	 * @param permission
	 * @param params
	 * @return
	 * @throws Exception
	 */
	public List getUsersList2(String assetInode, String permission, Map<String, String> params) throws Exception {

		//auth
		User modUser = getLoggedInUser();
		int start = 0;
		if(params.containsKey("start"))
			start = Integer.parseInt((String)params.get("start"));

		int limit = -1;
		if(params.containsKey("limit"))
			limit = Integer.parseInt((String)params.get("limit"));

		String query = "";
		if(params.containsKey("query"))
			query = (String) params.get("query");

		Map<String, Object> results;

		if ( (UtilMethods.isSet(assetInode) && !assetInode.equals("0")) && (UtilMethods.isSet(permission) && !permission.equals("0")) ) {
			results = processUserListWithPermissionOnInode(assetInode, permission, query, start, limit);
		} else {
			results = processUserList(query, start, limit);
		}

		return (List) results.get("data");
	}

	/**
	 * 
	 * @param assetInode
	 * @param permission
	 * @param query
	 * @param start
	 * @param limit
	 * @return
	 */
	private Map<String, Object> processUserListWithPermissionOnInode(String assetInode, String permission, String query, int start, int limit) {

		Map<String, Object> results;

		try {
			int permissionType = Integer.parseInt(permission);
			String inode = assetInode;
			results = new UsersListTemplate(inode, permissionType, query, start, limit) {

				PermissionAPI perAPI = APILocator.getPermissionAPI();

				@Override
				public int getUserCount() {
					return perAPI.getUserCount(inode, permissionType, filter);
				}

				@Override
				public List<User> getUsers() {
					return perAPI.getUsers(inode, permissionType, filter, start, limit);
				}
			}.perform();
		}
		catch(NumberFormatException nfe) {
			Logger.warn(UserAjax.class, String.format("::getUsersList -> Invalid parameters inode(%s) permission(%s).", assetInode, permission));
			results = new HashMap<>(0);
		}

		return results;
	}

	/**
	 * Returns a {@link Map} containing a list of dotCMS {@link User}
	 * objects based on the specified search criteria.
	 * 
	 * @param query
	 *            - The string or characters that are part of the first
	 *            name, last name, or e-mail of the user.
	 * @param start
	 *            - For pagination purposes. Lower range of the set to
	 *            include in the query result.
	 * @param limit
	 *            - For pagination purposes. Upper range of the set to
	 *            include in the query result.
	 * @return A Map containing the user list and additional query
	 *         information.
	 */
	private Map<String, Object> processUserList(String query, int start, int limit) {

		Map<String, Object> results = new UsersListTemplate("", 0, query, start, limit)
		{
				UserAPI userAPI = APILocator.getUserAPI();

				@Override
				public int getUserCount() {
					try {
						return Long.valueOf(userAPI.getCountUsersByNameOrEmailOrUserID(filter, false)).intValue();
					} catch (DotDataException e) {
						Logger.error(this, e.getMessage(), e);
						return 0;
					}
				}

				@Override
				public List<User> getUsers() {
					try {
						int page = (start/limit)+1;
						int pageSize = limit;
						return userAPI.getUsersByNameOrEmailOrUserID(filter, page, pageSize,false);
					} catch (DotDataException e) {
						Logger.error(this, e.getMessage(), e);
						return new ArrayList<>();
					}
				}
		}
		.perform();

		return results;
	}

	/**
	 * Tells whether a user holds at least one of the given roles, on behalf of the logged-in user.
	 * Legacy DWR entry point kept as a delegate: the rule lives in
	 * {@link RoleAPI#doesUserHaveRoles(String, List, User)}, which lets any user check their own
	 * roles and requires the role membership privilege for another user's.
	 *
	 * @param userId the id of the {@link User} whose roles are checked
	 * @param roles  the ids of the roles to look for
	 * @return {@code true} if the user holds at least one of the roles
	 * @throws DotSecurityException if there is no logged-in user, or if the user to check is not the
	 *                              caller and the caller does not have the role membership privilege
	 * @throws Exception            if the logged-in user or the roles cannot be resolved
	 */
	public boolean hasUserRoles(final String userId, final String[] roles) throws Exception {
		return APILocator.getRoleAPI().doesUserHaveRoles(userId, Arrays.asList(roles), getLoggedInUser());
	}



	// Helper classes. They implement the template method design pattern.

	/**
	 * This inner class is used to process the information related to
	 * internal queries that ultimately generate a final useful result for
	 * the services using this functionality.
	 * 
	 * @author root
	 * @version 1.0
	 * @since Mar 22, 2012
	 *
	 */
	private abstract class UsersListTemplate {

		protected String inode;
		protected int permissionType;
		protected String filter;
		protected int start;
		protected int limit;

		/**
		 * Returns the official count of {@link User} objects that make up
		 * the user list.
		 * 
		 * @return The number of users in the list.
		 */
		public abstract int getUserCount();

		/**
		 * Returns the list of {@link User} objects that will be returned
		 * according the the specified filtering criteria.
		 * 
		 * @return The user list.
		 */
		public abstract List<User> getUsers();

		/**
		 * Creates an instance of this class.
		 * 
		 * @param inode
		 *            - The Inode of a given asset in order to get the list
		 *            of users that have access to it.
		 * @param permissionType
		 *            - The permission type that users with access to the
		 *            asset Inode must have.
		 * @param filter
		 *            - The string or characters that are part of the first
		 *            name, last name, or e-mail of the user.
		 * @param start
		 *            - For pagination purposes. Lower range of the set to
		 *            include in the query result.
		 * @param limit
		 *            - For pagination purposes. Upper range of the set to
		 *            include in the query result.
		 */
		public UsersListTemplate(String inode, int permissionType, String filter, int start, int limit) {
			this.inode = inode;
			this.permissionType = permissionType;
			this.filter = filter;
			this.start = start;
			this.limit = limit;
		}

		/**
		 * Executes this filtering template based on the specified search
		 * criteria.
		 * 
		 * @return A {@link Map} with the result of the filtering query.
		 */
		public Map<String, Object> perform() {

			ArrayList<Map<String, String>> list = null;						// Keeps a list of users
			Map<String, Object> results = new HashMap<>(2);	// Keeps the objects in container needed by the Ajax proxy (client-side)
			int totalItemCount = 0;											// Keeps the grand total of items
																			// (No. of users)
			List<User> users = null;
			int realUserCount = 0;

			// Step 1. Retrieve users, beginning from "start" parameter, up to a number of "limit" items, filtered by "filter" parameter.
			try {

				totalItemCount = getUserCount();
				if( start < totalItemCount ) {
					users = getUsers();
					realUserCount = users.size();
				}

			// Step 2. Assemble all of this information into an appropriate container to the view
				if( users != null ) {

					int pageSize = realUserCount;
					list = new ArrayList<>(pageSize);

					for( User aUser : users ) {
						Map<String, String> aRecord = new HashMap<>();
						String fullName = aUser.getFullName();
						fullName = (UtilMethods.isSet(fullName) ? fullName : " ");
						String emailAddress = aUser.getEmailAddress();
						emailAddress = (UtilMethods.isSet(emailAddress) ? emailAddress : " ");
						aRecord.put("id", aUser.getUserId());
						aRecord.put("type", USER_TYPE_VALUE);
						aRecord.put("name", fullName);
						aRecord.put("emailaddress",emailAddress);
						list.add(aRecord);
					}
				}
				// No users retrieved. So create an empty list.
				else {
					list = new ArrayList<>(0);
				} //end if
			}
			catch(Exception ex) {
	    		Logger.warn(UserAjax.class, "::processUsersList -> Could not process list of users.");
				list = new ArrayList<>(0);
			}

			results.put("data", list);
			results.put("total", totalItemCount);

			return results;

		}

	}

	/** UserAPI getAnonymousUser() wrapper use to validate anonymous on the UI
	 * @return Anonymous user
	 * @throws DotDataException
	 */
	public String getAnonymousUserId() throws DotDataException{
		return APILocator.getUserAPI().getAnonymousUser().getUserId();
	}

}
