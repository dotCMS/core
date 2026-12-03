package com.dotmarketing.business.ajax;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.repackage.org.directwebremoting.WebContext;
import com.dotcms.repackage.org.directwebremoting.WebContextFactory;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.beans.Inode;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.business.web.UserWebAPI;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.factories.InodeFactory;
import com.dotmarketing.portlets.categories.model.Category;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.business.DotContentletStateException;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.model.IHTMLPage;
import com.dotmarketing.portlets.links.model.Link;
import com.dotmarketing.portlets.rules.model.Rule;
import com.dotmarketing.portlets.structure.model.Structure;
import com.dotmarketing.portlets.templates.design.bean.TemplateLayout;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.quartz.ScheduledTask;
import com.dotmarketing.quartz.job.CascadePermissionsJob;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.PortalException;
import com.liferay.portal.SystemException;
import com.liferay.portal.model.Portlet;
import com.liferay.portal.model.User;

import javax.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.dotmarketing.business.ajax.DwrUtil.getLoggedInUser;
import static com.dotmarketing.business.ajax.DwrUtil.validateRolesPortletPermissions;

/**
 * This class exposes Role and Portlet-related information to the DWR framework. This class is used
 * by several Dojo-based portlets in the dotCMS backend, and will be progressively migrated to the
 * respective REST Endpoint classes in the near future.
 *
 * @author root
 * @since Mar 22nd, 2012
 */
public class RoleAjax {

	public List<Map<String, Object>> getRolesTreeFiltered(boolean onlyUserAssignableRoles, String excludeRoles) throws DotDataException{
		return getRolesTree (onlyUserAssignableRoles, excludeRoles, false);
	}

	public List<Map<String, Object>> getRolesTree (boolean onlyUserAssignableRoles, String excludeRoles, boolean excludeUserRoles) throws DotDataException {

		List<Map<String, Object>> toReturn = new ArrayList<>();

		RoleAPI roleAPI = APILocator.getRoleAPI();
		List<Role> rootRoles = roleAPI.findRootRoles();

		List<String> excludeRolesArray = null;
		if(UtilMethods.isSet(excludeRoles)){
			excludeRoles = excludeRoles +","+getWorkflowRolesId();
			excludeRolesArray = Arrays.asList(excludeRoles.split(","));
		} else {
			excludeRolesArray = Arrays.asList(getWorkflowRolesId().split(","));
		}

		for(Role r : rootRoles) {

			if(onlyUserAssignableRoles) {

				//If the role has no children and is not user assignable then we don't include it
				if(!r.isEditUsers() && (r.getRoleChildren() == null || r.getRoleChildren().size() == 0))
					continue;
				//Special case the users roles branch should be entirely hidden
				if(r.getRoleKey() != null && r.getRoleKey().equals(RoleAPI.USERS_ROOT_ROLE_KEY))
					continue;
			}

			if(excludeUserRoles) {
				if(r.getRoleKey() != null && r.getRoleKey().equals(RoleAPI.USERS_ROOT_ROLE_KEY))
					continue;
			}

			Map<String, Object> roleMap = constructRoleMap(r, excludeRolesArray, onlyUserAssignableRoles);
			toReturn.add(roleMap);

		}
		return toReturn;

	}

	private Map<String, Object> constructRoleMap(Role role, List<String> excludeRoles, boolean onlyUserAssignableRoles) throws DotDataException {

		RoleAPI roleAPI = APILocator.getRoleAPI();
		Map<String, Object> roleMap = new HashMap<>();
        if(role!=null){
        	 roleMap = role.toMap();
        }


		List<Map<String, Object>> children = new ArrayList<>();

		if(role!=null && role.getRoleChildren() != null) {
			for(String id : role.getRoleChildren()) {
				Role childRole = roleAPI.loadRoleById(id);

				if(onlyUserAssignableRoles) {
					//If the role has no children and is not user assignable then we don't include it
					if(!childRole.isEditUsers() && (childRole.getRoleChildren() == null || childRole.getRoleChildren().size() == 0))
						continue;

					//Special case the users roles branch should be entirely hidden
					if(childRole.getRoleKey() != null && childRole.getRoleKey().equals(RoleAPI.USERS_ROOT_ROLE_KEY))
						continue;
				}

				// Exclude roles in the excludeRoles list
				if(excludeRoles.contains(id)) {
					continue;
				}

				Map<String, Object> childMap = constructRoleMap(childRole, excludeRoles, onlyUserAssignableRoles);
				children.add(childMap);
			}
		}

		Collections.sort(children, new Comparator<Map<String, Object>> () {

			public int compare(Map<String, Object> o1, Map<String, Object> o2) {
				return ((String)o1.get("name")).compareTo((String)o2.get("name"));
			}

		});
		roleMap.put("children", children);

		return roleMap;

	}

	/**
	 * Verifies that the logged-in user can access the Roles portlet and is a CMS Administrator.
	 * Any other caller is recorded in the security log and rejected.
	 *
	 * @param action The attempted operation, used in the security log entry and the error message.
	 *
	 * @throws DotSecurityException The caller cannot access the Roles portlet or is not a CMS
	 *                              Administrator.
	 */
	private void validateCMSAdmin(final String action)
			throws DotDataException, DotSecurityException, PortalException, SystemException {
		final User caller = getLoggedInUser();
		validateRolesPortletPermissions(caller);
		if (!caller.isAdmin()) {
			SecurityLogger.logWarn(getClass(), "Unauthorized attempt to " + action + " by user "
					+ caller.getUserId() + " from " + DwrUtil.getHttpServletRequest().getRemoteHost());
			throw new DotSecurityException("User does not have permission to " + action);
		}
	}

	/**
	 * This methods returns a list of folders and hosts and for each folder/host includes a property with permissions
	 * of the role over the asset, it also sorts them by hosts first then folders
	 * @param roleId
	 * @return
	 * @throws DotDataException
	 * @throws SystemException
	 * @throws PortalException
	 * @throws DotRuntimeException
	 */
	public List<Map<String, Object>> getRolePermissions(String roleId) throws DotDataException, DotSecurityException, PortalException, SystemException {
		//Validate if this logged in user has the required permissions to access the roles portlet
		validateRolesPortletPermissions(getLoggedInUser());

		UserWebAPI userWebAPI = WebAPILocator.getUserWebAPI();
		WebContext ctx = WebContextFactory.get();
		HttpServletRequest request = ctx.getHttpServletRequest();

		UserAPI userAPI = APILocator.getUserAPI();
		HostAPI hostAPI = APILocator.getHostAPI();
		FolderAPI folderAPI = APILocator.getFolderAPI();

		//Retrieving the current user
		User user = userWebAPI.getLoggedInUser(request);
		User systemUser = userAPI.getSystemUser();
		boolean respectFrontendRoles = !userWebAPI.isLoggedToBackend(request);

		Set<Object> permAssets = new HashSet<>();
		HashMap<String, List<Permission>> permByInode = new HashMap<>();

		RoleAPI roleAPI = APILocator.getRoleAPI();
		PermissionAPI permAPI = APILocator.getPermissionAPI();
		Host systemHost = hostAPI.findSystemHost(systemUser, false);

		Role role = roleAPI.loadRoleById(roleId);

		List<Permission> perms = permAPI.getPermissionsByRole(role, true, true);

		for(Permission p : perms) {
			List<Permission> permList = permByInode.get(p.getInode());
			if(permList == null) {
				permList = new ArrayList<>();
				permByInode.put(p.getInode(), permList);
			}
			permList.add(p);
			final Folder folder =  APILocator.getFolderAPI().find(p.getInode(), systemUser, respectFrontendRoles);
			if(null != folder && UtilMethods.isSet(folder.getIdentifier())) {

				permAssets.add(folder);
			} else {
				Host h = hostAPI.find(p.getInode(), systemUser, respectFrontendRoles);
				if(h != null) {
					permAssets.add(h);
				}
			}
		}

		List<Map<String, Object>> hostMaps = new ArrayList<>();
		List<Map<String, Object>> folderMaps = new ArrayList<>();
		boolean systemHostInList = false;
		for(Object i : permAssets) {
			if(i instanceof Host && ((Host)i).isSystemHost())
				systemHostInList = true;
			Map<String, Object> assetMap = i instanceof Host?((Host)i).getMap():((Folder)i).getMap();
			String assetId = i instanceof Host?((Host)i).getIdentifier():((Folder)i).getInode();
			List<Map<String, Object>> permissionsList = new ArrayList<>();
			for(Permission p: permByInode.get(assetId)) {
				permissionsList.add(p.getMap());
			}
			assetMap.put("permissions", permissionsList);
			if(i instanceof Host) {
				assetMap.put("type", "host");
				hostMaps.add(assetMap);
			} else {
				final Folder folder = (Folder) i;
				Identifier id = APILocator.getIdentifierAPI().find(folder.getIdentifier());
				String hostId = folder.getHostId();
				Host h = hostAPI.find(hostId, systemUser, false);
				assetMap.put("fullPath", h.getHostname() + ":" + id.getParentPath() + folder.getName());
				folderMaps.add(assetMap);
			}
			boolean permissionToEditPermissions = permAPI.doesUserHavePermission((Permissionable)i, PermissionAPI.PERMISSION_EDIT_PERMISSIONS, user, respectFrontendRoles);
			assetMap.put("permissionToEditPermissions", permissionToEditPermissions);
		}

		if(!systemHostInList) {
			Map<String, Object> systemHostMap = systemHost.getMap();
			systemHostMap.put("type", "host");
			boolean permissionToEditPermissions = permAPI.doesUserHavePermission(systemHost, PermissionAPI.PERMISSION_EDIT_PERMISSIONS, user, respectFrontendRoles);
			systemHostMap.put("permissionToEditPermissions", permissionToEditPermissions);
			systemHostMap.put("permissions", new ArrayList<Map<String, Object>>());
			hostMaps.add(systemHostMap);
		}
		List<Map<String, Object>> toReturn = new ArrayList<>();
		toReturn.addAll(hostMaps);
		toReturn.addAll(folderMaps);
		return toReturn;
	}

	public void saveRolePermission(String roleId, String folderHostId, Map<String, String> permissions, boolean cascade) throws DotDataException, DotSecurityException, PortalException, SystemException {
		validateCMSAdmin("save role permissions");

		Logger.info(this, "Applying role permissions for role " + roleId + " and folder/host id " + folderHostId);

		UserAPI userAPI = APILocator.getUserAPI();
		HostAPI hostAPI = APILocator.getHostAPI();
        RoleAPI roleAPI = APILocator.getRoleAPI();

		HibernateUtil.startTransaction();
		try {
			//Retrieving the current user
			User systemUser = userAPI.getSystemUser();
			boolean respectFrontendRoles = false;

			PermissionAPI permissionAPI = APILocator.getPermissionAPI();
			Host host = hostAPI.find(folderHostId, systemUser, false);
			Folder folder = null;
			if ( host == null ) {
				folder = APILocator.getFolderAPI().find(folderHostId, APILocator.getUserAPI().getSystemUser(), false);
			}
			Permissionable permissionable = host == null ? folder : host;
			List<Permission> permissionsToSave = new ArrayList<>();

			if ( APILocator.getPermissionAPI().isInheritingPermissions(permissionable) ) {
				Permissionable parentPermissionable = permissionAPI.findParentPermissionable(permissionable);
				permissionAPI.permissionIndividuallyByRole(parentPermissionable, permissionable, systemUser, roleAPI.loadRoleById(roleId));
			}

			if ( permissions.get("individual") != null ) {
				int permission = Integer.parseInt(permissions.get("individual"));
				permissionsToSave.add(new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE, permissionable.getPermissionId(), roleId, permission, true));
			}
			if ( permissions.get("hosts") != null ) {
				int permission = Integer.parseInt(permissions.get("hosts"));
				permissionsToSave.add(new Permission(Host.class.getCanonicalName(), permissionable.getPermissionId(), roleId, permission, true));
			}
			if ( permissions.get("folders") != null ) {
				int permission = Integer.parseInt(permissions.get("folders"));
				permissionsToSave.add(new Permission(Folder.class.getCanonicalName(), permissionable.getPermissionId(), roleId, permission, true));
			}
			if ( permissions.get("containers") != null ) {
				int permission = Integer.parseInt(permissions.get("containers"));
				permissionsToSave.add(new Permission(Container.class.getCanonicalName(), permissionable.getPermissionId(), roleId, permission, true));
			}
			if ( permissions.get("templates") != null ) {
				int permission = Integer.parseInt(permissions.get("templates"));
				permissionsToSave.add(new Permission(Template.class.getCanonicalName(), permissionable.getPermissionId(), roleId, permission, true));
			}
			if ( permissions.get("templateLayouts") != null ) {
				int permission = Integer.parseInt(permissions.get("templateLayouts"));
				permissionsToSave.add(new Permission(TemplateLayout.class.getCanonicalName(), permissionable.getPermissionId(), roleId, permission, true));
			}

			if ( permissions.get("links") != null ) {
				int permission = Integer.parseInt(permissions.get("links"));
				permissionsToSave.add(new Permission(Link.class.getCanonicalName(), permissionable.getPermissionId(), roleId, permission, true));
			}
			if ( permissions.get("content") != null ) {
				int permission = Integer.parseInt(permissions.get("content"));
				permissionsToSave.add(new Permission(Contentlet.class.getCanonicalName(), permissionable.getPermissionId(), roleId, permission, true));
			}
			// DOTCMS - 3755
			if ( permissions.get("pages") != null ) {
				int permission = Integer.parseInt(permissions.get("pages"));
				permissionsToSave.add(new Permission(IHTMLPage.class.getCanonicalName(), permissionable.getPermissionId(), roleId, permission, true));
			}
			if ( permissions.get("structures") != null ) {
				int permission = Integer.parseInt(permissions.get("structures"));
				permissionsToSave.add(new Permission(Structure.class.getCanonicalName(), permissionable.getPermissionId(), roleId, permission, true));
			}
			if ( permissions.get("categories") != null ) {
				int permission = Integer.parseInt(permissions.get("categories"));
				permissionsToSave.add(new Permission(Category.class.getCanonicalName(), permissionable.getPermissionId(), roleId, permission, true));
			}
			if ( permissions.get("rules") != null ) {
				int permission = Integer.parseInt(permissions.get("rules"));
				permissionsToSave.add(new Permission(Rule.class.getCanonicalName(), permissionable.getPermissionId(), roleId, permission, true));
			}


			if ( permissionsToSave.size() > 0 ) {
				// NOTE: Method "assignPermissions" is deprecated in favor of "save", which has subtle functional differences. Please take these differences into consideration if planning to replace this method with the "save"
				permissionAPI.assignPermissions(permissionsToSave, permissionable, systemUser, respectFrontendRoles);
			}

			if ( cascade && permissionable.isParentPermissionable() ) {
				Logger.info(this, "Cascading permissions for role " + roleId + " and folder/host id " + folderHostId);
				Role role = APILocator.getRoleAPI().loadRoleById(roleId);
				CascadePermissionsJob.triggerJobImmediately(permissionable, role);
				Logger.info(this, "Done cascading permissions for role " + roleId + " and folder/host id " + folderHostId);
			}
			
			HibernateUtil.closeAndCommitTransaction();

		} catch (Exception e) {
			Logger.error(this, "Error saving permissions for role " + roleId + " and folder/host id:" + folderHostId, e);
			HibernateUtil.rollbackTransaction();
		} finally {
			HibernateUtil.closeSession();
		}

		Logger.info(this, "Done applying role permissions for role " + roleId + " and folder/host id " + folderHostId);
	}

	public List<Map<String, Object>> getCurrentCascadePermissionsJobs () throws DotDataException, DotSecurityException, PortalException, SystemException {
		//Validate if this logged in user has the required permissions to access the roles portlet
		validateRolesPortletPermissions(getLoggedInUser());

		HostAPI hostAPI = APILocator.getHostAPI();
		FolderAPI folderAPI = APILocator.getFolderAPI();
		RoleAPI roleAPI = APILocator.getRoleAPI();
		List<ScheduledTask> tasks = CascadePermissionsJob.getCurrentScheduledJobs();
		List<Map<String, Object>> scheduled = new ArrayList<>();
		for (ScheduledTask task : tasks) {
			Map<String, Object> taskMap = new HashMap<>();
			Map<String, Object> props = task.getProperties();
			String permissionableId = (String) props.get("permissionableId");
			String roleId = (String) props.get("roleId");
			if(permissionableId == null || roleId == null)
				continue;
			Host host = hostAPI.find(permissionableId, APILocator.getUserAPI().getSystemUser(), false);
			if(host == null) {
				Folder folder = APILocator.getFolderAPI().find(permissionableId, APILocator.getUserAPI().getSystemUser(), false);
				if(folder == null)
					continue;
				taskMap.put("folder", folder.getMap());
				host = hostAPI.findParentHost(folder,APILocator.getUserAPI().getSystemUser(), false);
				taskMap.put("host", host.getMap());
			} else {
				taskMap.put("host", host.getMap());
			}
			Role role = roleAPI.loadRoleById(roleId);
			if(role == null)
				continue;
			taskMap.put("role", role.toMap());
			scheduled.add(taskMap);
		}
		return scheduled;
	}

	public Map<String, Object> getRole(String roleId) throws DotDataException, DotSecurityException, PortalException, SystemException {
		//Validate if this logged in user has the required permissions to access the roles portlet
		validateRolesPortletPermissions(getLoggedInUser());

		RoleAPI roleAPI = APILocator.getRoleAPI();
		return roleAPI.loadRoleById(roleId).toMap();

	}

	public Map<String, Object> getUserRole(String userId) throws DotDataException, DotSecurityException, PortalException, SystemException {
		//Validate if this logged in user has the required permissions to access the roles portlet
		validateRolesPortletPermissions(getLoggedInUser());

		Map<String, Object> toReturn = new HashMap<>();

		if(UtilMethods.isSet(userId)){
			UserAPI userAPI = APILocator.getUserAPI();
			User userForRole = userAPI.loadUserById(userId);
			RoleAPI roleAPI = APILocator.getRoleAPI();
			toReturn = roleAPI.getUserRole(userForRole).toMap();
		}
		return toReturn;

	}

	@CloseDBIfOpened
	public Map<String, Object>  isPermissionableInheriting(String assetId) throws DotDataException, DotRuntimeException, PortalException, SystemException, DotSecurityException{
		//Validate if this logged in user has the required permissions to access the roles portlet
		validateRolesPortletPermissions(getLoggedInUser());

		UserWebAPI userWebAPI = WebAPILocator.getUserWebAPI();
		WebContext ctx = WebContextFactory.get();
		HttpServletRequest request = ctx.getHttpServletRequest();

		Map<String, Object> ret =  new HashMap<>();
		ret.put("isInheriting", false);


		//Retrieving the current user
		User user = userWebAPI.getLoggedInUser(request);
		boolean respectFrontendRoles = !userWebAPI.isLoggedToBackend(request);

        HostAPI hostAPI = APILocator.getHostAPI();

		Permissionable perm = null;

		//Determining the type

		//Host?
		perm = hostAPI.find(assetId, user, respectFrontendRoles);
		if(perm == null) {
			//Content?
			ContentletAPI contAPI = APILocator.getContentletAPI();
			try {
				perm = contAPI.findContentletByIdentifier(assetId, false, APILocator.getLanguageAPI().getDefaultLanguage().getId(), user, respectFrontendRoles);
			} catch (DotContentletStateException e) {
			}
		}
		if(perm == null) {
			DotConnect dc = new DotConnect();
			dc.setSQL("select asset_type as type from identifier where id = ?");
			dc.addParam(assetId);
			ArrayList idResults = dc.loadResults();
			if(idResults.size()>0){
				String assetType = (String)((Map)idResults.get(0)).get("type");

				 if (Folder.FOLDER_TYPE.equals(assetType)){
					 perm = APILocator.getFolderAPI().find(assetId, user, respectFrontendRoles);
				 } else{
					 dc.setSQL("select inode, type from inode,"+assetType+" asset,identifier where inode.inode = asset.inode and " +
							 "asset.identifier = identifier.id and asset.identifier = ?");
					 dc.addParam(assetId);
					 ArrayList results = dc.loadResults();

					 if(results.size() > 0) {
						 String inode = (String) ((Map)results.get(0)).get("inode");
						 perm = InodeFactory.getInode(inode, Inode.class);
					 }
				 }
			}
		}

		if(perm == null || !UtilMethods.isSet(perm.getPermissionId())) {
			perm = InodeFactory.getInode(assetId, Inode.class);
		}

		if(perm!=null && UtilMethods.isSet(perm.getPermissionId())){
			boolean isInheriting=APILocator.getPermissionAPI().isInheritingPermissions(perm);
			if(isInheriting){
				ret.put("isInheriting", true);
			}
		}

		return ret;

	}

	/**
	 * Get a string comma separated with the workflow special roles. These Workflow roles should not
	 * be displayed in the permission tabs
	 *
	 * @return String of comma separated ID's of the workflow roles
	 */
	private String getWorkflowRolesId() throws DotDataException {

		StringBuilder workflowRolesIds = new StringBuilder();
		try {
			for (Role role : APILocator.getRoleAPI().findWorkflowSpecialRoles()) {
				if (workflowRolesIds.length() > 0) {
					workflowRolesIds.append(",").append(role.getId());
				} else {
					workflowRolesIds.append(role.getId());
				}
			}

		} catch (DotSecurityException e) {
			Logger.error(this, "Error getting workflow roles.", e);

		}
		return workflowRolesIds.toString();
	}

}
