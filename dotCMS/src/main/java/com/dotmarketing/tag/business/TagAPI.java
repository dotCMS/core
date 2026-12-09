package com.dotmarketing.tag.business;

import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.tag.model.Tag;
import com.dotmarketing.tag.model.TagInode;
import com.liferay.portal.model.User;

import java.util.List;
import java.util.Set;

/**
 * Provides access to all the operations related to the handling of Tags in dotCMS.
 * <p>Tags are a method of labeling content with one or more terms so that content can be found and extracted
 * dynamically for display on a page. Tags may be single words, or phrases of multiple words separated by spaces.</p>
 *
 * @author root
 * @since Mar 22, 2012
 */
public interface TagAPI {

	/**
	 * Get a list of top the tags for a given contentlet
	 * @param siteId
	 * @return list of tags
	 */
	Set<String> findTopTags(final String siteId) throws DotDataException;
	/**
	 * Get a list of all the tags created
	 * @return list of all tags created
	 */
	public java.util.List<Tag> getAllTags () throws DotDataException;

	/**
	 * Gets a Tag by name
	 * @param name name of the tag to get
	 * @return tag
	 */
	public java.util.List<Tag> getTagsByName ( String name ) throws DotDataException;

	/**
	 * Gets a Tag by a tagId retrieved from a TagInode.
	 *
	 * @param tagId the tag id to get
	 * @return tag
	 */
	public Tag getTagByTagId ( String tagId ) throws DotDataException;

	/**
	 * Get the tags seaching by Tag Name and Host identifier 
	 * @param name Tag name
	 * @param hostId Host identifier
	 * @return Tag
	 * @throws DotDataException
	 */
	public Tag getTagByNameAndHost ( String name, String hostId ) throws DotDataException;

	/**
	 * Get the list of tags related to a user by the user Id
	 * @param userId User id
	 * @return List<Tag>
	 * @throws DotDataException
	 * @throws DotSecurityException
	 */
	public java.util.List<Tag> getTagsForUserByUserId ( String userId ) throws DotDataException, DotSecurityException;

	/**
	 * Get the list of tags by the users TagInode inode
	 * @param userInode Users TagInode inode
	 * @return List<Tag>
	 * @throws DotDataException
	 */
	public java.util.List<Tag> getTagsForUserByUserInode ( String userInode ) throws DotDataException;

	/**
	 * Gets all tags filtered by tag name and/or host name paginated
	 * @param tagName tag name
	 * @param hostFilter host name
	 * @param globalTagsFilter 
	 * @param sort Tag field to order
	 * @param start first entry to get
	 * @param count max amount of entries to show
	 * @return List<Tag>
	 */
	public java.util.List<Tag> getFilteredTags(String tagName, String hostFilter, boolean globalTagsFilter, String sort, int start, int count);

	/**
	 * Gets the tags whose name contains the given text, one page at a time. This is
	 * {@link #getFilteredTags(String, String, boolean, String, int, int)} with a choice about
	 * persona tags, which that method always leaves out.
	 *
	 * @param tagName          text the tag name must contain; empty for any name
	 * @param hostFilter       ID of the site whose tags are wanted; empty for every site
	 * @param globalTagsFilter whether to add the global tags (those on the System Host)
	 * @param includePersonas  whether to keep the tags that belong to a Persona
	 * @param sort             tag field to sort by, with a leading {@code -} for descending order
	 * @param start            index of the first tag to return
	 * @param count            the most tags to return, or {@code -1} for all of them
	 * @return the matching tags
	 */
	java.util.List<Tag> getFilteredTags(String tagName, String hostFilter, boolean globalTagsFilter,
			boolean includePersonas, String sort, int start, int count);

	/**
	 * Gets the count of tags filtered by tag name and/or host name
	 * @param tagName tag name filter
	 * @param hostFilter host name or ID filter
	 * @param globalTagsFilter include global tags
	 * @return count of filtered tags
	 * @throws DotDataException
	 */
	public long getFilteredTagsCount(String tagName, String hostFilter, boolean globalTagsFilter) throws DotDataException;

	/**
	 * Counts the tags that {@link #getFilteredTags(String, String, boolean, boolean, String, int, int)}
	 * would return across all pages.
	 *
	 * @param tagName          text the tag name must contain; empty for any name
	 * @param hostFilter       ID of the site whose tags are wanted; empty for every site
	 * @param globalTagsFilter whether to add the global tags (those on the System Host)
	 * @param includePersonas  whether to count the tags that belong to a Persona
	 * @return the number of matching tags
	 * @throws DotDataException if the tags cannot be read
	 */
	long getFilteredTagsCount(String tagName, String hostFilter, boolean globalTagsFilter,
			boolean includePersonas) throws DotDataException;

	/**
	 * Gets a Tag by name, validates the existance of the tag, if it doesn't exists then is created
	 * @param name name of the tag to get
	 * @param userId owner of the tag
	 * @param hostId host identifier
	 * @return Tag
	 * @throws Exception
	 */
	public Tag getTagAndCreate ( String name, String userId, String hostId ) throws DotDataException, DotSecurityException;

	/**
	 * Gets a Tag by name, validates the existance of the tag, if it doesn't exists then is created
	 *
	 * @param name    name of the tag to get
	 * @param hostId  host identifier
	 * @param persona True if is a persona key tag
	 * @return Tag
	 * @throws Exception
	 */
	public Tag getTagAndCreate ( String name, String hostId, boolean persona ) throws DotDataException, DotSecurityException;

	/**
	 * Gets a Tag by name, validates the existance of the tag, if it doesn't exists then is created
	 *
	 * @param name               name of the tag to get
	 * @param userId             owner of the tag
	 * @param siteId             Site identifier
	 * @param persona            True if is a persona key tag
	 * @param searchInSystemHost True if we want to search in the system host before to decide if a tag with the given
	 *                           name exist or not
	 * @return Tag
	 * @throws Exception
	 */
	public Tag getTagAndCreate(String name, String userId, String siteId, boolean persona, boolean searchInSystemHost) throws DotDataException, DotSecurityException;

	/**
	 * Gets a Tag by name, validates the existance of the tag, if it doesn't exists then is created
	 * @param name name of the tag to get
	 * @param hostId host identifier
	 * @return Tag
	 * @throws Exception
	 */
	public Tag getTagAndCreate ( String name, String hostId ) throws DotDataException, DotSecurityException;

	/**
	 * Creates a new tag
	 * @param tagName name of the new tag
	 * @param userId owner of the new tag
	 * @param hostId host identifier
	 * @return Tag
	 * @throws Exception
	 */
	public Tag saveTag ( String tagName, String userId, String hostId ) throws DotDataException;

	/**
	 * Creates a new tag
	 * @param tagName name of the new tag
	 * @param userId owner of the new tag
	 * @param hostId host identifier
	 * @param persona indicate if a persona tag
	 * @return Tag
	 * @throws Exception
	 */
	public Tag saveTag ( String tagName, String userId, String hostId, boolean persona ) throws DotDataException;

	/**
	 * Tags an object, validates the existence of a tag(s), creates it if it doesn't exists
	 * and then tags the User
	 *
	 * @param tagName tag(s) to create
	 * @param userId  owner of the tag
	 * @param inode   User to tag
	 * @return a list of all tags assigned to an object
	 * @throws Exception
	 * @deprecated it doesn't handle host id. Call getTagsInText then addUserTagInode on each
	 */
	public List addUserTag(String tagName, String userId, String inode) throws DotDataException, DotSecurityException;

	/**
	 * Tags an object, validates the existence of a tag(s), creates it if it doesn't exists
	 * and then tags the Contentlet
	 *
	 * @param tagName      tag(s) to create
	 * @param userId       owner of the tag
	 * @param inode        Contenlet to tag
	 * @param fieldVarName var name of the tag field related to the given Contentlet inode
	 * @return a list of all tags assigned to an object
	 * @throws Exception
	 * @deprecated it doesn't handle host id. Call getTagsInText then addContentletTagInode on each
	 */
	public List addContentleTag(String tagName, String userId, String inode, String fieldVarName) throws DotDataException, DotSecurityException;

	/**
	 * Updates an existing tag.
	 * @param tagId tag to update
	 * @param tagName owner of the tag
	 * @throws DotDataException
	 */
	public void updateTag ( String tagId, String tagName ) throws DotDataException;

	/**
	 * Updates an existing tag.
	 * @param tagId tag to update
	 * @param tagName owner of the tag
	 * @param updateTagReference
	 * @param hostId the storage host id
	 * @throws Exception
	 */
	public void updateTag ( String tagId, String tagName, boolean updateTagReference, String hostId ) throws DotDataException;

	/**
	 * Updates an existing tag, resolving {@code siteId} through the site's tagStorage before
	 * persisting — consistent with {@link #saveTag} behaviour. Callers pass a conceptual siteId;
	 * the physical storage host is resolved internally.
	 *
	 * @param tagId   tag to update
	 * @param tagName new tag name
	 * @param siteId  conceptual site identifier
	 */
	public void updateTag(String tagId, String tagName, String siteId) throws DotDataException, DotSecurityException;

	/**
	 * Resolves a conceptual siteId to the physical host where tags are stored, applying the same
	 * tagStorage chain logic as {@link #saveTag}. If {@code siteId} already equals
	 * {@code currentHostId} the value is returned as-is to prevent a double-hop on no-op edits.
	 *
	 * @param siteId        conceptual site identifier supplied by the caller
	 * @param currentHostId physical host where the tag currently lives
	 * @return the physical storage host identifier
	 */
	public String resolveTagStorage(String siteId, String currentHostId) throws DotDataException, DotSecurityException;

	/**
	 * Updates the persona attribute of a given tag
	 *
	 * @param tagId
	 * @param enableAsPersona
	 * @throws DotDataException
	 */
	public void enableDisablePersonaTag ( String tagId, boolean enableAsPersona ) throws DotDataException;

	/**
	 * Deletes a tag
	 * @param tag tag to be deleted
	 * @throws DotDataException
	 */
	public void deleteTag ( Tag tag ) throws DotDataException;


    /**
     * Deletes a tag
     * @param tagId tagId of the tag to be deleted
	 * @throws DotDataException
	 */
	public void deleteTag ( String tagId ) throws DotDataException;

	/**
	 * Deletes multiple tags in a single batch operation
	 * @param tagIds tag IDs of the tags to be deleted
	 * @throws DotDataException
	 */
	public void deleteTags ( String... tagIds ) throws DotDataException;

	/**
	 * Checks if a user has permission to delete a tag based on contentlet associations.
	 * <p>If the tag has no contentlet associations (orphan tag), deletion is allowed.
	 * If the tag is associated with contentlets, the user must have EDIT permission on ALL of them.
	 * Admin and system users always have permission to delete.</p>
	 *
	 * @param user  the user to check permissions for
	 * @param tagId tagId of the tag to check
	 * @return true if deletion is allowed, false if denied
	 * @throws DotDataException if there's a data access error
	 */
	public boolean canDeleteTag(User user, String tagId) throws DotDataException;

	/**
	 * Deletes a tag after verifying the user has EDIT permission on all associated contentlets.
	 * <p>If the tag has no contentlet associations (orphan tag), deletion is allowed.
	 * If the tag is associated with contentlets, the user must have EDIT permission on ALL of them.
	 * Admin and system users always have permission to delete.</p>
	 *
	 * @param user  the user requesting the deletion (used for permission checks)
	 * @param tagId tagId of the tag to be deleted
	 * @return true if the tag was deleted successfully, false if permission was denied
	 * @throws DotDataException if there's a data access error
	 */
	public boolean deleteTag(User user, String tagId) throws DotDataException;

	/**
	 * Renames a tag
	 * @param tagName new tag name
	 * @param oldTagName current tag name
	 * @param userId owner of the tag
	 */
	public void editTag(String tagName,String oldTagName, String userId) throws DotDataException;

	/**
	 * Creates the TagInode relationship between a given tag name and a given User inode.
	 * <br><strong>Note: If a tag with the given tag name does not exist a Tag with that name will be created.</strong>
	 *
	 * @param tagName      Tag name of the tag to relate with the Contentlet inode
	 * @param inode        inode of the object tagged
	 * @param hostId       Host id where the tag name must be found
	 * @return TagInode
	 * @throws DotDataException
	 */
	public TagInode addUserTagInode(String tagName, String inode, String hostId) throws DotDataException, DotSecurityException;

	/**
	 * Creates the TagInode relationship between a given tag name and a given Contentlet inode.
	 * <br><strong>Note: If a tag with the given tag name does not exist a Tag with that name will be created.</strong>
	 *
	 * @param tagName      Tag name of the tag to relate with the Contentlet inode
	 * @param inode        inode of the object tagged
	 * @param hostId       Host id where the tag name must be found
	 * @param fieldVarName var name of the tag field related to the given Contentlet inode
	 * @return TagInode
	 * @throws DotDataException
	 */
	public TagInode addContentletTagInode(String tagName, String inode, String hostId, String fieldVarName) throws DotDataException, DotSecurityException;

	/**
	 * Creates the TagInode relationship between a given tag and a given User inode
	 *
	 * @param tag
	 * @param inode inode of the object tagged
	 * @return TagInode
	 * @throws DotDataException
	 */
	public TagInode addUserTagInode(Tag tag, String inode) throws DotDataException;

	/**
	 * Creates the TagInode relationship between a given tag and a given Contentlet inode
	 * @param tag Tag to relate with the Contentlet inode
	 * @param inode inode of the object tagged
	 * @param fieldVarName var name of the tag field related to the given Contentlet inode
	 * @return TagInode
	 * @throws DotDataException
	 */
	public TagInode addContentletTagInode(Tag tag, String inode, String fieldVarName) throws DotDataException;

    /**
	 * Gets all tagInode associated to an object
     * @param inode inode of the object tagged
	 * @return list of all the TagInode where the tags are associated to the object
	 * @throws DotDataException
	 */
	public List<TagInode> getTagInodesByInode ( String inode ) throws DotDataException;

	/**
	 * Gets all tags associated to given inode and field var name
	 * @param inode inode of the object tagged
	 * @param fieldVarName velocity var name of a field
	 * @return a list with all the tags associated with the given inode and field var name
	 * @throws DotDataException
	 */
	List<Tag> getTagsByInodeAndFieldVarName(String inode, String fieldVarName) throws DotDataException;
	
	/**
	 * Gets all tags associated to an object
	 * @param inode object inode
	 * @return List<Tag>
	 * @throws DotDataException
	 */
	public List<Tag> getTagsByInode ( String inode ) throws DotDataException;

    /**
	 * Gets all tags associated to an object
	 * @param tagId tagId of the object tagged
	 * @return list of all the TagInode where the tags are associated to the object
	 * @throws DotDataException
	 */
	public List<TagInode> getTagInodesByTagId ( String tagId ) throws DotDataException;

	/**
	 * Gets a tagInode by name and inode
	 * @param tagId id of the tag
	 * @param inode inode of the object tagged
	 * @param fieldVarName var name of the tag field related to the inode if the inode belongs to a Contentlet otherwise
	 *                     send null
	 * @return the tagInode
	 * @throws DotDataException
	 */
	public TagInode getTagInode ( String tagId, String inode, String fieldVarName ) throws DotDataException;

	/**
	 * Deletes a TagInode
	 * @param tagInode TagInode to delete
	 * @throws DotDataException
	 */
	public void deleteTagInode ( TagInode tagInode ) throws DotDataException;

	/**
	 * Deletes TagInodes references by inode
	 *
	 * @param inode inode reference to delete
	 * @throws DotDataException
	 */
	public void deleteTagInodesByInode(String inode) throws DotDataException;

	/**
	 * Checks if a user can remove all the Tags of a given inode, following the same rules as
	 * {@link #canEditTagInodes(User, String)}: EDIT permission on a contentlet inode, the user tag
	 * rules on an inode that is a user id, and admin or system user for any other inode.
	 *
	 * @param user  the user to check permissions for
	 * @param inode inode whose Tags would be removed
	 * @return true if the user can remove the Tags, false otherwise
	 * @throws DotDataException if there's a data access error
	 */
	public boolean canDeleteTagInodesByInode(User user, String inode) throws DotDataException;

	/**
	 * Removes all the Tags of a given inode after checking the user can do it, using the same
	 * rules as {@link #canDeleteTagInodesByInode(User, String)}.
	 *
	 * @param user  the user requesting the removal (used for permission checks)
	 * @param inode inode whose Tags will be removed
	 * @return true if the Tags were removed, false if the user doesn't have permission
	 * @throws DotDataException if there's a data access error
	 */
	public boolean deleteTagInodesByInode(User user, String inode) throws DotDataException;

	/**
	 * Checks if a user can see or change the Tags that belong to a given user's profile. Allowed
	 * for the user themselves, admin and system users, and users with access to one of the Users
	 * portlets when {@code userId} belongs to an existing user.
	 *
	 * @param user   the {@link User} making the request
	 * @param userId id of the user whose Tags are read or changed
	 * @return true if the user can see or change those Tags, false otherwise
	 * @throws DotDataException if the user's portlet access can't be resolved
	 */
	public boolean canEditUserTags(User user, String userId) throws DotDataException;

	/**
	 * Checks if a user can add or remove Tags on a given inode. A contentlet inode needs EDIT
	 * permission on the contentlet. An inode that is a user id follows
	 * {@link #canEditUserTags(User, String)}. Any other inode is limited to admin and system users.
	 *
	 * @param user  the {@link User} making the request
	 * @param inode inode whose Tags would change
	 * @return true if the user can change the Tags of the inode, false otherwise
	 * @throws DotDataException if there's a data access error
	 */
	public boolean canEditTagInodes(User user, String inode) throws DotDataException;

	/**
	 * Checks if a user can see the Tags of a given inode. Same rules as
	 * {@link #canEditTagInodes(User, String)}, but a contentlet inode needs READ permission.
	 *
	 * @param user  the {@link User} making the request
	 * @param inode inode whose Tags would be read
	 * @return true if the user can see the Tags of the inode, false otherwise
	 * @throws DotDataException if there's a data access error
	 */
	public boolean canReadTagInodes(User user, String inode) throws DotDataException;

	/**
	 * Deletes TagInodes references by tag id
	 *
	 * @param tagId tag reference to delete
	 * @throws DotDataException
	 */
	public void deleteTagInodesByTagId(String tagId) throws DotDataException;

	/**
	 * Deletes associated to given inode and field var name
	 * @param inode inode of the object tagged
	 * @param fieldVarName velocity var name of a field
	 * @throws DotDataException
	 */
    public void deleteTagInodesByInodeAndFieldVarName(String inode, String fieldVarName) throws DotDataException;

	/**
	 * Deletes a TagInode
	 * @param tag Tag related to the object
	 * @param inode Inode of the object tagged
	 * @param fieldVarName var name of the tag field related to the inode if the inode belongs to a Contentlet otherwise
	 *                     send null
	 * @throws DotDataException
	 */
	public void deleteTagInode ( Tag tag, String inode, String fieldVarName ) throws DotDataException;

	/**
	 * Removes the relationship between a tag and an inode, ALSO <strong>if the tag does not have more relationships the Tag itself will be remove it.</strong>
	 * @param tagId TagId
	 * @param inode inode of the object tagged
	 * @param fieldVarName var name of the tag field related to the inode if the inode belongs to a Contentlet otherwise
	 *                     send null
	 * @throws DotDataException
	 */
	public void removeTagRelationAndTagWhenPossible ( String tagId, String inode, String fieldVarName ) throws DotDataException;

	/**
	 * Deletes an object tag assignment
	 *
	 * @param tagName name of the tag
	 * @param inode   inode of the object tagged
	 * @param fieldVarName var name of the tag field related to the inode if the inode belongs to a Contentlet otherwise
	 *                     send null
	 * @throws DotSecurityException
	 * @throws DotDataException
	 */
	public void deleteTagInode ( String tagName, String inode, String fieldVarName ) throws DotSecurityException, DotDataException;

	/**
	 * Gets a suggested tag(s), by name
	 * @param name name of the tag searched
	 * @param selectedHostId Host identifier
	 * @return list of suggested tags
	 */
	public List<Tag> getSuggestedTag(String name, String selectedHostId) throws DotDataException;

	/**
	 * Update, copy or move tags if the hosst changes its tag storage
	 *
	 * @param hostIdentifier
	 * @param oldTagStorageId
	 * @param newTagStorageId
	 * @throws DotDataException
	 * @throws DotSecurityException
	 */
	public void updateTagReferences(String hostIdentifier, String oldTagStorageId, String newTagStorageId) throws DotDataException, DotSecurityException;

	/**
	 * Extract tag names in the specified text and return the list
	 * of Tag Object found
	 *
	 * @param text   tag name to search
	 * @param hostId Host identifier
	 * @return list of tag found
	 * @throws Exception
	 */
	public List<Tag> getTagsInText ( String text, String hostId ) throws DotSecurityException, DotDataException;

	/**
	 * Extract tag names in the specified text and return the list 
	 * of Tag Object found
	 * 
	 * @param text tag name to search
	 * @param userId User id
	 * @param hostId Host identifier
	 * @return list of tag found
	 * @throws Exception 
	 */
	public List<Tag> getTagsInText ( String text, String userId, String hostId ) throws DotSecurityException, DotDataException;

	public List<Tag> getTagsByHostId(final String hostId) throws DotDataException;

	public void deleteTagsByHostId(final String hostId) throws DotDataException;

}
