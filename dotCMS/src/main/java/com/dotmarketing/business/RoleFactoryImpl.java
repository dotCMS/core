package com.dotmarketing.business;

import com.dotmarketing.business.RoleCache.UserRoleCacheHelper;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotHibernateException;
import com.dotmarketing.util.AdminLogger;
import com.dotmarketing.util.InodeUtils;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.StringUtils;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import java.lang.reflect.InvocationTargetException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.beanutils.BeanUtils;

/**
 * @author Jason Tesser
 *
 */
public class RoleFactoryImpl extends RoleFactory {

	/** Users holding any of the role ids bound as one array parameter. */
	private static final String SELECT_USER_IDS_FOR_ROLE_IDS =
			"select distinct user_id from users_cms_roles where role_id = any(?)";

	/** Children of any of the parent role ids bound as one array parameter, ordered by name. */
	private static final String SELECT_CHILDREN_FOR_ROLE_IDS =
			"select cr1.id as childId, cr1.role_name as roleName, cr2.id as parentId"
					+ " from cms_role cr1, cms_role cr2 where cr1.parent = any(?)"
					+ " and cr1.parent = cr2.id and cr1.parent != cr1.id order by lower(cr1.role_name) asc";

	private RoleCache rc = CacheLocator.getCmsRoleCache();

	@Override
	protected List<Role> findAllAssignableRoles(final boolean showSystemRoles) throws DotDataException {
		final HibernateUtil hu = new HibernateUtil(Role.class);
		String query = "from com.dotmarketing.business.Role where edit_permissions = ?";
		if(!showSystemRoles){
			query = query + " and system = ?";
		}

		hu.setQuery(query);
		hu.setParam(Boolean.TRUE);
		if(!showSystemRoles){
			hu.setParam(Boolean.FALSE);
		}
		final List<Role> roles = hu.list();
		for (final Role role : roles) {
			translateFQNFromDB(role);
		}
		return roles;
	}

	@Override
	protected Role getRoleById(String roleId) throws DotDataException {
		return getRoleById(roleId, true);
	}

	protected Role getRoleById(String roleId, boolean translateFQN) throws DotDataException {
		Role r = null;
		r = rc.get(roleId);
		if(r == null){
			HibernateUtil hu = new HibernateUtil(Role.class);
			hu.setQuery("from com.dotmarketing.business.Role where id = ?");
			hu.setParam(roleId);
			r = (Role)hu.load();
			if(r == null)
				return null;
			rc.add(r);
			try {
				if(r != null && InodeUtils.isSet(r.getId())){
					List<Role> roles = new ArrayList<>();
					roles.add(r);
					populateChildrenForRoles(roles);
					if(translateFQN) {
						for (Role role : roles) {
							translateFQNFromDB(role);
						}
					}
					r = roles.get(0);
				}else{
					return null;
				}
			} catch (Exception e) {
				Logger.error(this, e.getMessage(), e);
				throw new DotDataException(e.getMessage(), e);
			}
			rc.add(r);
			HibernateUtil.evict(r);
		}
		return r;
	}

	/**
	 * Returns the roles of a user, each role once. The user's cached role list always holds both
	 * directly assigned and inherited roles; the flag only filters what is returned.
	 *
	 * @param userId the user to look up
	 * @param includeImplicitRoles true to include roles inherited through parent roles
	 * @return the user's roles, without duplicates
	 * @throws DotDataException if the roles cannot be read
	 */
	@Override
	protected List<Role> loadRolesForUser(String userId, boolean includeImplicitRoles) throws DotDataException {
		try {
			List<Role> roles = new ArrayList<>();
			List<UserRoleCacheHelper> helpers = rc.getRoleIdsForUser(userId);
			if(helpers != null){
				for (UserRoleCacheHelper h : helpers) {
					if(includeImplicitRoles || !h.isInherited()){
						Role r = getRoleById(h.getRoleId());
						if(r != null){
							roles.add(r);
						}
					}
				}
			}else{
				helpers = new ArrayList<>();
				LinkedList<Role> rolesToProcess = new LinkedList<>();
				Set<String> rids = new HashSet<>();
				DotConnect dc = new DotConnect();
				dc.setSQL("select distinct role_id from users_cms_roles where users_cms_roles.user_id  = ?");
				dc.addParam(userId);
				List<Map<String,Object>> rows = dc.loadObjectResults();
				for (Map<String, Object> map : rows) {
					Role r = null;
					try{
						r = getRoleById(map.get("role_id").toString());
					}catch (Exception e) {
						Logger.error(this, e.getMessage() + " While loading the user with id " + userId == null? "not passed in":userId + " Unable to load role with roleid " + map.get("role_id").toString() == null? "null":map.get("role_id").toString(), e);
					}
					rids.add(r.getId());
					rolesToProcess.add(r);
				}

				if(UserAPI.CMS_ANON_USER_ID.equals(userId)
						&& !rolesToProcess.contains(APILocator.getRoleAPI().loadCMSAnonymousRole())){
					rolesToProcess.add(APILocator.getRoleAPI().loadCMSAnonymousRole());
				}
				// a role reachable more than once (held directly and through its parent, or a
				// parent/child cycle) is listed and walked only the first time
				final Set<String> processed = new HashSet<>();
				while(!rolesToProcess.isEmpty()) {
					Role r = rolesToProcess.poll();
					if(r == null || !processed.add(r.getId())) continue;
					UserRoleCacheHelper h = new UserRoleCacheHelper(r.getId(),rids.contains(r.getId())?false:true);
					helpers.add(h);
					if(includeImplicitRoles || rids.contains(r.getId())){
						roles.add(r);
					}
					// always walk the children: the cached list serves both kinds of lookup, so a
					// direct-only call must still store the inherited roles for later callers
					if(r.getRoleChildren() != null)
						for(String roleId: r.getRoleChildren()) {
							rolesToProcess.add(getRoleById(roleId));
						}
				}
				rc.addRoleListForUser(helpers, userId);
			}

			return roles;
		} catch (Exception e) {
			Logger.error(this,e.getMessage() + " Unable to load the user roles for user " + userId == null? "not passed in":userId, e);
			throw new DotDataException(e.getMessage() + " Unable to load the user roles for user " + userId == null? "not passed in":userId, e);
		}
	}


	@Override
	protected List<Role> getRolesByName(String filter, int start, int limit) throws DotDataException {
		if(filter==null) {
			return new ArrayList<>();
		}

		filter = "%" + filter.toLowerCase() + "%";
		return getRolesByNameFiltered(filter, start, limit);
	}

	@Override
	protected  List<Role> getRolesByNameFiltered(String filter, int start, int limit) throws DotDataException {
		HibernateUtil hu = new HibernateUtil(Role.class);
		hu.setQuery("from " + Role.class.getName() + " where lower(role_name) like ? order by role_name");
		if(filter ==null) {
			filter ="";
		}

		filter = filter.toLowerCase();
		hu.setParam(filter);
		hu.setFirstResult(start);
		hu.setMaxResults(limit);
		List<Role> roles = (List<Role>)hu.list();
		try {
			populateChildrenForRoles(roles);
			for (Role role : roles) {
				HibernateUtil.evict(role);
				translateFQNFromDB(role);
			}
		} catch (Exception e) {
			Logger.error(this, e.getMessage(), e);
			throw new DotDataException(e.getMessage(), e);
		}
		if(roles != null){
			for (Role role : roles) {
				rc.add(role);
			}
		}
		return roles;
	}


	@Override
	protected List<Role> getRolesByKeyFiltered(String filter, int start, int limit) throws DotDataException {
		HibernateUtil hu = new HibernateUtil(Role.class);
		hu.setQuery("from " + Role.class.getName() + " where lower(role_key) like ? order by role_key");
		if(filter ==null)filter ="";
		filter = filter.toLowerCase();
		hu.setParam(filter);
		hu.setFirstResult(start);
		hu.setMaxResults(limit);
		List<Role> roles = (List<Role>)hu.list();
		try {
			populateChildrenForRoles(roles);
			for (Role role : roles) {
				HibernateUtil.evict(role);
				translateFQNFromDB(role);
			}
		} catch (Exception e) {
			Logger.error(this, e.getMessage(), e);
			throw new DotDataException(e.getMessage(), e);
		}
		if(roles != null){
			for (Role role : roles) {
				rc.add(role);
			}
		}
		return roles;
	}

	@Override
	protected Role findRoleByName(final String rolename, final Role parent) throws DotDataException {

		HibernateUtil hu = new HibernateUtil(Role.class);
		if(parent == null) {

			hu.setQuery("from " + Role.class.getName() + " as r where r.name = ? and r.parent = r.id");
		}else {

			hu.setQuery("from " + Role.class.getName() + " as r where r.name = ? and r.parent = ? and r.parent <> r.id");
		}

		hu.setParam(rolename);
		if(parent != null) {

			hu.setParam(parent.getId());
		}

		final List<Role> roles = (List<Role>)hu.list();
		try {

			populateChildrenForRoles(roles);
			for (final Role role : roles) {
				translateFQNFromDB(role);
			}
		} catch (Exception e) {
			Logger.error(this, e.getMessage(), e);
			throw new DotDataException(e.getMessage(), e);
		}

		if(roles != null) {

			for (final Role role : roles) {
				HibernateUtil.evict(role);
				rc.add(role);
			}
		}

		Role role = null;
		if(roles != null && roles.size()>0) {

			role = roles.get(0);

			if(roles.size()>1) {
				Logger.error(this, "Found more then one role with the same name : " + rolename != null ? rolename : "");
			}
		}

		return role;
	}

	@Override
	protected void addRoleToUser(Role role, User user) throws DotDataException {

  		UsersRoles ur = new UsersRoles();
  		ur.setRoleId(role.getId());
  		ur.setUserId(user.getUserId());
  		HibernateUtil.save(ur);
  		rc.remove(user.getUserId());
		flushPermissionShortTermCacheOnCommit();

	}

	@Override
	protected void removeRoleFromUser(Role role, User user)	throws DotDataException {
		DotConnect dc = new DotConnect();
		dc.setSQL("delete from users_cms_roles where user_id = ? and role_id = ?");
		dc.addParam(user.getUserId());
		dc.addParam(role.getId());
		dc.loadResult();
		rc.remove(user.getUserId());
		flushPermissionShortTermCacheOnCommit();
	}

	/**
	 * Queues a post-commit flush of PermissionCache.shortLivedGroup so that
	 * cached doesUserHavePermission() decisions are re-evaluated after a
	 * role<->user mutation. The tag collapses bulk operations (e.g. delete
	 * role that touches N users) to a single flush per transaction.
	 */
	private void flushPermissionShortTermCacheOnCommit() {
		HibernateUtil.addCommitListener(
				"role-mutation-flush-permission-shortterm",
				() -> CacheLocator.getPermissionCache().flushShortTermCache());
	}

	/**
	 * Inserts or updates a role and recomputes the qualified names of the role and its
	 * descendants. When the role is created under a parent, or an existing role moves to a
	 * different parent, the cached role lists of all users are dropped, because those lists
	 * include roles inherited through the tree. After the commit, before the calling thread goes
	 * on, the cached roles, role lists and short-lived permission decisions are dropped again,
	 * since another request may have cached them from the old tree in the meantime.
	 *
	 * @param role the role to store
	 * @return the stored role
	 * @throws DotDataException if the role cannot be read or written
	 */
	@Override
	protected Role save(Role role) throws DotDataException {
//		role.setRoleKey(UUIDGenerator.generateUuid());
		HibernateUtil hu = new HibernateUtil(Role.class);

		Role r = null;
		// a role whose place in the tree changes is inherited by a different set of users
		boolean hierarchyChanged;
		if(InodeUtils.isSet(role.getId())) {
			hu.setQuery("from com.dotmarketing.business.Role where id = ?");
			hu.setParam(role.getId());
			r = (Role)hu.load();
			hierarchyChanged = !Objects.equals(r.getParent(), role.getParent());
			rc.remove(r.getId());
			if(UtilMethods.isSet(r.getParent())) {
				rc.remove(r.getParent());
			}
			try {
				BeanUtils.copyProperties(r, role);
			} catch (IllegalAccessException e) {
				Logger.error(this, "Error populating role to save", e);
				throw new DotDataException("Error populating role to save", e);
			} catch (InvocationTargetException e) {
				Logger.error(this, "Error populating role to save", e);
				throw new DotDataException("Error populating role to save", e);
			}
		} else {

			r = role;
			hierarchyChanged = UtilMethods.isSet(role.getParent()) && !role.getParent().equals(role.getId());
			if(DbConnectionFactory.isMsSql()){
				String roleKey= StringUtils.camelCaseLower(r.getName());
				DotConnect dc = new DotConnect();
				dc.setSQL("select count(*) as total from cms_role where role_key =?");
				dc.addParam(roleKey);
				int total= dc.getInt("total");
				SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd H:mm:ss.S");
				String date= sdf.format(new java.util.Date());
				if(total>0){

					roleKey= UtilMethods.toCamelCase(r.getName())+date;
				}
				r.setRoleKey(roleKey);
				r.setFQN(UUIDGenerator.generateUuid());
			}
			HibernateUtil.save(r);
		}

		//We need to update the role FQN and well as the role children, grand-children, etc as well
		List<Role> rolesToUpdate = new ArrayList<>();
		Queue<String> roleIdsToProcess = new LinkedList<>();
		roleIdsToProcess.add(r.getId());
		while(roleIdsToProcess.size()>0) {
			String parentId = roleIdsToProcess.poll();
			hu = new HibernateUtil(Role.class);
			hu.setQuery("from com.dotmarketing.business.Role where id = ?");
			hu.setParam(parentId);
			Role parentRole = (Role)hu.load();
			rolesToUpdate.add(parentRole);
			List<Role> toPopulate = new ArrayList<>();
			toPopulate.add(parentRole);
			try {
				populateChildrenForRoles(toPopulate);
			} catch (Exception e) {
				throw new DotDataException(e.getMessage(), e);
			}
			if(parentRole.getRoleChildren() != null)
				roleIdsToProcess.addAll(parentRole.getRoleChildren());
		}

		for(Role roleToUpdate : rolesToUpdate) {
			setFQNForDB(roleToUpdate);
			HibernateUtil.save(roleToUpdate);
		}

		translateFQNFromDB(r);

		if(r.getParent() != null){
			rc.remove(r.getParent());
			Role parent = getRoleById(r.getParent());
			rc.remove(parent.getRoleKey());
		}

		List<Role> singleRole = new ArrayList<>();
		singleRole.add(r);
		try {
			populateChildrenForRoles(singleRole);
		} catch (Exception e) {
			Logger.error(this, "Error populating role children", e);
			throw new DotDataException("Error populating role children", e);
		}
		if(r.getParent().equals(r.getId())){
			rc.clearRootRoleCache();
		}
		if(hierarchyChanged){
			// cached role lists include inherited roles, so a move must be seen by every user now;
			// flush again after the commit in case another request rebuilt roles, role lists or
			// permission decisions from the old tree meanwhile; synchronous, so the caller only
			// returns once the new tree is what everyone reads
			rc.clearUserRoleCache();
			HibernateUtil.addCommitListener("role-hierarchy-flush-caches",
					new HibernateUtil.DotSyncRunnable(() -> {
						rc.clearRoleCache();
						rc.clearRootRoleCache();
						rc.clearUserRoleCache();
						CacheLocator.getPermissionCache().flushShortTermCache();
					}));
		}
		rc.add(r);
		HibernateUtil.evict(r);
		AdminLogger.log(RoleFactoryImpl.class, "save", "Role saved Id :"+r.getId());

		return r;
	}
	
	@Override
	protected Role save(Role role, String existingId) throws DotDataException {
        if(!UtilMethods.isSet(role.getId())){
            throw new DotStateException("Cannot save a Role without an Id");
        }
        HibernateUtil.saveWithPrimaryKey(role, existingId);
        rc.add(role);
		HibernateUtil.evict(role);
		
		return role;
    }

	@Override
	protected void delete(Role role) throws DotDataException {

		DotConnect dc = new DotConnect();
		dc.setSQL("delete from users_cms_roles where role_id = ?");
		dc.addParam(role.getId());
		dc.loadResult();
		HibernateUtil hu = new HibernateUtil(Role.class);
		hu.setQuery("from com.dotmarketing.business.Role where id = ?");
		hu.setParam(role.getId());
		Role r = (Role)hu.load();

		HibernateUtil.delete(r);
		if(r.getParent().equals(r.getId())){
			rc.clearRootRoleCache();
		}

		rc.clearRoleCache();

		AdminLogger.log(RoleFactoryImpl.class, "delete", "Role deleted Id :"+r.getId());

	}

	@Override
	protected List<Role> findRootRoles() throws DotDataException {
		List<Role> roles = rc.getRootRoles();
		if(roles == null){
			HibernateUtil hu = new HibernateUtil(Role.class);
			hu.setQuery("from " + Role.class.getName() + " where parent = id and (role_key = '' or role_key is null or role_key <> '" + RoleAPI.USERS_ROOT_ROLE_KEY + "') order by role_name");
			roles = (List<Role>)hu.list();
			try {
				populateChildrenForRoles(roles);
				for (Role role : roles) {
					translateFQNFromDB(role);
				}
			} catch (Exception e) {
				Logger.error(this, e.getMessage(), e);
				throw new DotDataException(e.getMessage(), e);
			}
			if(roles != null){
				for (Role role : roles) {
					HibernateUtil.evict(role);
					rc.add(role);
				}
			}
			rc.addRootRoles(roles);
		}
		return roles;
	}

    /**
     * Returns for a given Role the users associated with that role
     *
     * @param role
     * @param includeInherited Searches for the Inherited users of given role
     * @return
     * @throws DotDataException
     */
    @Override
    protected List<String> findUserIdsForRole ( Role role, boolean includeInherited ) throws DotDataException {

        List<String> result = new ArrayList<>();
        if ( !includeInherited ) {
            return findUserIdsForRole( role );
        }

        /*
         At this point we may have a Role that was implicitly added, meaning it have not a direct
         relation with a user, and for that we should use the db_fqn column to track the parent that
         have the relationship.

         Lets say our role have this id: 'ca09c3b4-99bd-4d93-87f3-7fd93b354131'
         And this is its db_fqn: "47984cad-c263-47b8-91de-006f5679d2a1 --> 498c9afa-453c-4a16-a88a-c4acccdc2637 --> ca09c3b4-99bd-4d93-87f3-7fd93b354131"
         Our role it is at the bottom and it is possible that the root is the only one with a direct relationship
         with a user and the children are implicit roles.
         */
        DotConnect dc = new DotConnect();
        dc.setSQL( "select db_fqn from cms_role where db_fqn LIKE ?" );
        dc.addParam( "%" + role.getId() );
        List<Map<String, Object>> rows = dc.loadObjectResults();

        List<String> roles = new ArrayList<>();
        if ( rows != null ) {
            for ( Map<String, Object> row : rows ) {

                //Parse each role id from this result
                String fqn = row.get( "db_fqn" ).toString();
                if ( fqn != null && !fqn.isEmpty() ) {

                    String[] rolesIds = fqn.split( "-->" );
                    for ( String id : rolesIds ) {
                        if ( !roles.contains( id.trim() ) ) {
                            roles.add( id.trim() );
                        }
                    }
                }
            }
        }
        // Groups of 100 role ids keep each bound array small
        final int maxRecords = 100;
        for ( int from = 0; from < roles.size(); from += maxRecords ) {
            result.addAll( getUserIdsForRoleIds( roles.subList( from, Math.min( from + maxRecords, roles.size() ) ) ) );
        }

        return result;
    }

    /**
     * Returns the ids of the users that hold any of the given roles directly. The role ids are bound
     * as a single array parameter, so the query text never changes.
     *
     * @param roleIds the role ids to look up, never empty
     * @return the distinct user ids holding at least one of the roles
     * @throws DotDataException when the query fails
     */
    private List<String> getUserIdsForRoleIds ( final List<String> roleIds ) throws DotDataException {

        List<String> result = new ArrayList<>();

        DotConnect dc = new DotConnect();
        dc.setSQL( SELECT_USER_IDS_FOR_ROLE_IDS );
        dc.addParam( roleIds.toArray( new String[0] ) );
        List<Map<String, Object>> rows = dc.loadObjectResults();
        if ( rows != null ) {
            for ( Map<String, Object> row : rows ) {
                result.add( row.get( "user_id" ).toString() );
            }
        }

        return result;
    }

	@Override
	protected Map<String, Integer> countUsersByRoleIds(final Collection<String> roleIds) throws DotDataException {

		final Map<String, Integer> counts = new HashMap<>();
		if (roleIds == null || roleIds.isEmpty()) {
			return counts;
		}

		// Chunked like findUserIdsForRole above, to keep IN lists bounded
		final List<String> ids = new ArrayList<>(roleIds);
		final int chunkSize = 100;
		for (int from = 0; from < ids.size(); from += chunkSize) {

			final List<String> chunk = ids.subList(from, Math.min(from + chunkSize, ids.size()));
			final String placeholders = chunk.stream().map(id -> "?")
					.collect(Collectors.joining(","));

			final DotConnect dc = new DotConnect();
			// Mirrors the visibility rules of UserFactoryImpl.getUsersByName (system, anonymous,
			// default and delete-in-progress users excluded) so the count always matches the
			// totals returned by the users listing
			dc.setSQL("select ur.role_id, count(distinct ur.user_id) as user_count"
					+ " from users_cms_roles ur join user_ u on u.userid = ur.user_id"
					+ " where ur.role_id in (" + placeholders + ")"
					+ " and u.userid <> 'system' and u.userid <> 'anonymous'"
					+ " and u.companyid <> ? and u.delete_in_progress = "
					+ DbConnectionFactory.getDBFalse()
					+ " group by ur.role_id");
			chunk.forEach(dc::addParam);
			dc.addParam(User.DEFAULT);

			for (final Map<String, Object> row : dc.loadObjectResults()) {
				counts.put(row.get("role_id").toString(),
						Integer.valueOf(row.get("user_count").toString()));
			}
		}

		return counts;
	}

    @Override
	protected List<String> findUserIdsForRole(Role role) throws DotDataException {
		HibernateUtil hu = new HibernateUtil(Role.class);
		hu.setQuery("from " + UsersRoles.class.getName() + " where role_id = ?");
		hu.setParam(role.getId());
		List<UsersRoles> urs = (List<UsersRoles>)hu.list();
		List<String> ret = null;
		if(urs != null){
			ret = new ArrayList<>();
			for (UsersRoles ur : urs) {
				ret.add(ur.getUserId());
			}
		}
		return ret;
	}

	protected void fillChildrensRecursive(List<String> list, List<String> ids) throws DotDataException {
	    DotConnect dc=new DotConnect();
	    StringBuilder sb=new StringBuilder();
	    sb.append("SELECT id FROM cms_role WHERE parent in (");
	    boolean first=true;
	    for(String id : ids) {
	        if(first) first=false;
	        else sb.append(',');
	        sb.append('\'').append(id).append('\'');
	    }
	    sb.append(") AND parent<>id");
	    dc.setSQL(sb.toString());
	    List<Map<String,String>> childs=dc.loadResults();
	    List<String> newchilds=new ArrayList<>();
	    for(Map<String,String> cc : childs) {
	        final String cid=cc.get("id");
	        if(!list.contains(cid)) {
	            list.add(cid); newchilds.add(cid);
	        }
	    }
	    if(newchilds.size()>0)
	        fillChildrensRecursive(list, newchilds);
	}

	@Override
	protected boolean doesUserHaveRole(User user, Role role) throws DotDataException {
		
		if(user == null || role ==null) {
			Logger.debug(this, "User or Role was Null");
			return false;
		}
		if("system".equals(user.getUserId())){
			return true;
		}
		List<UserRoleCacheHelper> helpers = rc.getRoleIdsForUser(user.getUserId());
		List<String> roleIds = null;
		if(helpers != null){
			for (UserRoleCacheHelper helper : helpers) {
				if(roleIds == null){
					roleIds = new ArrayList<>();
				}
				roleIds.add(helper.getRoleId());
			}
		}
		if(roleIds == null){
			List<Role> roles = new ArrayList<>();
		    roles=loadRolesForUser(user.getUserId(),true);
		    roleIds= new ArrayList<>();
		    for (Role r : roles) {
				roleIds.add(r.getId());
			}
		}
		if(roleIds != null && roleIds.contains(role.getId())){
			return true;
		}else{
			Logger.debug(this,() -> "User ("+user.getUserId()+") does not have the role ("+role.getId()+")");
			Logger.debug(this, "User ("+user.getUserId()+") has roles: "+ roleIds ==null?"null":roleIds.toString());
			return false;
		}
	}

	@Override
	protected List<String> loadLayoutIdsForRole(Role role) throws DotDataException {
		List<String> layouts = rc.getLayoutsForRole(role.getId());
		if(layouts == null){
			layouts = new ArrayList<>();
			HibernateUtil hu = new HibernateUtil(Role.class);
			hu.setQuery("from " + LayoutsRoles.class.getName() + " where role_id = ?");
			hu.setParam(role.getId());
			List<LayoutsRoles> urs = (List<LayoutsRoles>)hu.list();
			if(urs != null){
				for (LayoutsRoles ur : urs) {
					layouts.add(ur.getLayoutId());
				}
			}
			rc.addLayoutsToRole(layouts, role.getId());
		}
		return layouts;
	}

	@Override
	protected void addLayoutToRole(Layout layout, Role role) throws DotDataException {
		LayoutsRoles lr = new LayoutsRoles();
		lr.setLayoutId(layout.getId());
		lr.setRoleId(role.getId());
		HibernateUtil.save(lr);
		rc.removeLayoutsOnRole(role.getId());
	}

	@Override
	protected Optional<LayoutsRoles> findLayoutsRole(final Layout layout, final Role role) {

		HibernateUtil hu = new HibernateUtil(LayoutsRoles.class);

		try {

			hu.setQuery("from " + LayoutsRoles.class.getName() + " where role_id = ? and layout_id = ?");
			hu.setParam(role.getId());
			hu.setParam(layout.getId());
			return Optional.ofNullable ((LayoutsRoles)hu.load());
		} catch (DotHibernateException e) {
			return Optional.empty();
		}
	}

	@Override
	protected void removeLayoutFromRole(Layout layout, Role role) throws DotDataException {
		DotConnect dc = new DotConnect();
		dc.setSQL("delete from layouts_cms_roles where role_id = ? and layout_id = ?");
		dc.addParam(role.getId());
		dc.addParam(layout.getId());
		dc.loadResult();
		rc.removeLayoutsOnRole(role.getId());
	}

    protected Role findRoleByFQN(String FQN) throws DotDataException {
        if(FQN == null){
            throw new DotDataException("FQN is null");
        }
        Role role = null;
        if(!FQN.contains("-->")){
            role = findRoleByName(FQN, null);
        }else{
            final String errorMessage = "Unable to lookup role from given roleId %s";
            Role parent = null;
            String rFQN = "";
            final String[] rids = FQN.split(" --> ");
            String parentId = null;
            for (final String rid : rids) {
                if (parentId == null) {
                    parent = findRoleByName(rid, null);
                    if(null == parent) {
                        Logger.debug(this,()-> String.format(errorMessage, rid));
                        return null;
                    }
                    parentId = parent.getId();
                    rFQN = parent.getId();

                } else {
                    parent = findRoleByName(rid, parent);
                    if(null == parent){
                        Logger.debug(this,()-> String.format(errorMessage, rid));
                        return null;
                    }
                    parentId = parent.getId();
                    rFQN = rFQN + " --> " + parentId;
                }
            }

            final HibernateUtil hu = new HibernateUtil(Role.class);
            hu.setQuery("from " + Role.class.getName() + " where db_fqn like ?");
            hu.setParam(rFQN);
            role = (Role) hu.load();
            translateFQNFromDB(role);
            rc.add(role);
            HibernateUtil.evict(role);
        }
        return role;
    }

    @Override
	protected Role loadRoleByKey(String key) throws DotDataException {
		Role r = null;
		r = rc.get(key);
		if(r == null){
			HibernateUtil hu = new HibernateUtil(Role.class);
			hu.setQuery("from com.dotmarketing.business.Role where role_key = ?");
			hu.setParam(key);
			r = (Role)hu.load();
			try {
				if(r != null && InodeUtils.isSet(r.getId())){
					List<Role> roles = new ArrayList<>();
					roles.add(r);
					populateChildrenForRoles(roles);
					for (Role role : roles) {
						translateFQNFromDB(role);
					}
					r = roles.get(0);
				}else{
					return null;
				}
			} catch (Exception e) {
				Logger.error(this, e.getMessage(), e);
				throw new DotDataException(e.getMessage(), e);
			}
			rc.add(r);
			HibernateUtil.evict(r);
		}
		return r;
	}

	/**
	 * Replaces the children list of every given role with the ids of the roles whose parent it is,
	 * ordered by name. Role ids are bound as one array parameter, in groups of up to 200.
	 *
	 * @param roles the roles to populate; null entries are skipped
	 * @throws Exception when the query fails
	 */
	private void populateChildrenForRoles(final List<Role> roles) throws Exception{

		// replace, never accumulate: an instance that arrives already populated (e.g. within
		// save()) must end up with exactly what the query below derives, or repeated
		// population duplicates every child (#37303). Reset here, not in the helper — the
		// helper accumulates across the 200-role chunks of a single population.
		for (final Role role : roles) {
			if (role != null) {
				role.setRoleChildren(null);
			}
		}

		final Map<String, Role> roleMap = new HashMap<>();
		for (final Role role : roles) {
			roleMap.put(role.getId(), role);
		}

		final List<String> ids = roles.stream().filter(Objects::nonNull).map(Role::getId)
				.collect(Collectors.toList());
		final int chunkSize = 200;
		for (int from = 0; from < ids.size(); from += chunkSize) {
			final List<String> chunk = ids.subList(from, Math.min(from + chunkSize, ids.size()));
			final DotConnect dc = new DotConnect();
			dc.setSQL(SELECT_CHILDREN_FOR_ROLE_IDS);
			dc.addParam(chunk.toArray(new String[0]));
			final List<Map<String,String>> sqlResults = dc.loadResults();
			populateChildrenForRolesHelper(roleMap,sqlResults);
		}
	}

	private void populateChildrenForRolesHelper(Map<String,Role> roleMap, List<Map<String,String>> sqlResults){
		for (Map<String, String> row : sqlResults) {
			List<String> childrenList = roleMap.get(row.get("parentid")) != null?
					roleMap.get(row.get("parentid")).getRoleChildren(): null;
			if(childrenList == null){
				childrenList = new ArrayList<>();
			}
			childrenList.add(row.get("childid"));
			if(roleMap.get(row.get("parentid")) != null)
				roleMap.get(row.get("parentid")).setRoleChildren(childrenList);
		}
	}

	private void setFQNForDB(Role role) throws DotDataException{
		if(role.getParent().equals(role.getId())){
			role.setDBFQN(role.getId());
		}else{
			String fqn = role.getId();
			Role current = role;
			do{
				Role parent = getRoleById(current.getParent(), false);
				fqn = parent.getId() + " --> "+ fqn;
				current = parent;
			} while (!current.getParent().equals(current.getId()));
			role.setDBFQN(fqn);
		}
	}

	private void translateFQNFromDB(Role role) throws DotDataException{
		String fqn = role.getDBFQN();
		if(!fqn.contains("-->")){
			role.setFQN(role.getName());
		}else{
			String[] rids = fqn.split(" --> ");
			boolean first = true;
			for (String rid : rids) {
				if(first){
					if(!rid.equals(role.getId()))
						fqn = getRoleById(rid).getName();
					else
						fqn = role.getName();
				}else{
					if(!rid.equals(role.getId()))
						fqn += " --> " + getRoleById(rid).getName();
					else
						fqn += " --> " + role.getName();
				}
				first = false;
			}
			role.setFQN(fqn);
		}
	}

	@Override
	protected Role addUserRole(User user) throws DotDataException {
		Role parent = loadRoleByKey(RoleAPI.USERS_ROOT_ROLE_KEY);

		DotConnect dc = new DotConnect();
		dc.setSQL("insert into cms_role (id, role_name, description, role_key, db_fqn, parent, edit_permissions, edit_users, edit_layouts, locked, system) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
		String roleUUID = UUIDGenerator.generateUuid();
		dc.addParam(roleUUID);
		dc.addParam(user.getFullName());
		dc.addParam("");
		dc.addParam(user.getUserId());
		dc.addParam(parent.getId() + " --> " + roleUUID);
		dc.addParam(parent.getId());
		dc.addParam(true);
		dc.addParam(false);
		dc.addParam(true);
		dc.addParam(false);
		dc.addParam(true);
		dc.loadResult();

		dc.setSQL("insert into users_cms_roles (id, user_id, role_id) values (?, ?, ?)");
		String uuid = UUIDGenerator.generateUuid();
		dc.addParam(uuid);
		dc.addParam(user.getUserId());
		dc.addParam(roleUUID);
		dc.loadResult();

		rc.remove(user.getUserId());

		return loadRoleByKey(user.getUserId());

	}

}
