package com.dotmarketing.tag.ajax;

import com.dotcms.repackage.uk.ltd.getahead.dwr.WebContextFactory;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.tag.model.Tag;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;

import javax.servlet.http.HttpServletRequest;
import java.util.List;

/**
 * DWR access to tags for the legacy calendar tag filter: tag suggestions and the full tag list.
 */
public class TagAjax {

	/**
	 * Gets a suggested tag(s), by name and host
	 *
	 * @param tagName                Fragment of the name we are looking for
	 * @param selectedHostOrFolderId Host where to search for the tags (Including SYSTEM_HOST)
	 * @return list of suggested tags
	 */
	public List<Tag> getSuggestedTag(String tagName, String selectedHostOrFolderId) throws DotDataException {

		HttpServletRequest req = WebContextFactory.get().getHttpServletRequest();

		try {
			User currentUser = com.liferay.portal.util.PortalUtil.getUser(req);
			Host host = APILocator.getHostAPI().find(selectedHostOrFolderId, currentUser, false);
			if ( (!UtilMethods.isSet(host) || !UtilMethods.isSet(host.getInode())) && UtilMethods.isSet(selectedHostOrFolderId) ) {
				selectedHostOrFolderId = APILocator.getFolderAPI().find(selectedHostOrFolderId, currentUser, false).getHostId();
			}
		} catch ( Exception e ) {
			Logger.error(TagAjax.class, e.getMessage(), e);
		}

		try {
			return APILocator.getTagAPI().getSuggestedTag(tagName, selectedHostOrFolderId);
		} catch (Exception e) {
			//Logging the error because DWR tends to swallow the exceptions
			Logger.error(TagAjax.class, "Error retrieving tags", e);
			throw e;
		}
	}

	/**
	 * Get a list of all the tags created
	 * @return list of all tags created
	 */
	public List<Tag> getAllTags () throws DotDataException {
		try {
			return APILocator.getTagAPI().getAllTags();
		} catch (DotDataException e) {
			//Logging the error because DWR tends to swallow the exceptions
			Logger.error(this, "Error retrieving tags", e);
			throw e;
		}
	}
}
