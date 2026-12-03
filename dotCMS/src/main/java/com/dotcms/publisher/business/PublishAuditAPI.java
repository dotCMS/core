package com.dotcms.publisher.business;

import com.dotcms.publisher.business.PublishAuditStatus.Status;
import com.dotmarketing.exception.DotDataException;
import java.util.Date;
import java.util.List;


/**
 * This class implements CRUD for the publish audit table
 * from the actionlets
 * @author Oswaldo
 *
 */
public abstract class PublishAuditAPI {

	
	private static PublishAuditAPI pubAPI = null;
	public static PublishAuditAPI getInstance(){
		if(pubAPI == null){
			pubAPI = PublishAuditAPIImpl.getInstance();
		}
		return pubAPI;	
	}
	
	//Insert
	/**
	 * Insert a publish audit status 
	 * @param pa
	 * @throws DotPublisherException
	 */
	public abstract void insertPublishAuditStatus(PublishAuditStatus pa) throws DotPublisherException;
	
	/**
	 * Update publish audit status
	 * @param bundleId
	 * @param newStatus
	 * @param history
	 * @throws DotPublisherException
	 */
	//Update
	public abstract void updatePublishAuditStatus(String bundleId, Status newStatus, PublishAuditHistory history) throws DotPublisherException;

    /**
     * Update publish audit status
     *
     * @param bundleId
     * @param newStatus
     * @param history
     * @param updateDates True if want to override the create_date and status_updated with the current date
     * @throws DotPublisherException
     */
    //Update
	public abstract void updatePublishAuditStatus(String bundleId, Status newStatus, PublishAuditHistory history, Boolean updateDates ) throws DotPublisherException;
	
	/**
	 * Remove publish audit row from publish_audit table
	 * @param bundleId
	 * @throws DotPublisherException
	 */
	//Delete
	public abstract void deletePublishAuditStatus(String bundleId) throws DotPublisherException;

	/**
	 * Remove a list of publish bundles.
	 * @param bundleIds {@link List}
	 * @return List of bundle id deleted
	 * @throws DotPublisherException
	 */
	//Delete
	public abstract List<String>  deletePublishAuditStatus(List<String> bundleIds) throws DotPublisherException;
	
	/**
	 * Get a publish status given the bundle identifier
	 * @param bundleId
	 * @return
	 * @throws DotPublisherException
	 */
	//Select
	public abstract PublishAuditStatus getPublishAuditStatus(String bundleId) throws DotPublisherException;

	/**
	 * Reads a bundle's audit row and locks it until the caller's transaction ends, so a caller that
	 * changes part of the row and saves it whole does not overwrite a change another writer saved in
	 * between. It must be called inside a transaction, and that transaction should not wait on
	 * remote calls while it holds the lock.
	 *
	 * @param bundleId the bundle whose audit row is read
	 * @return the audit row, or {@code null} if the bundle has none
	 * @throws DotPublisherException the row could not be read, or there is no transaction to hold the lock
	 */
	public abstract PublishAuditStatus getPublishAuditStatusForUpdate(String bundleId) throws DotPublisherException;

	public abstract List<PublishAuditStatus>  getPublishAuditStatuses(List<String> bundleId)
			throws DotPublisherException;


	/**
	 * Return the {@link PublishAuditStatus} for a bundle
	 *
	 * @param bundleId Bundle Id
	 * @param assetsLimit Max number of assets to return
	 * @return
	 * @throws DotPublisherException
	 */
	public abstract PublishAuditStatus getPublishAuditStatus(String bundleId, int assetsLimit) throws DotPublisherException;

	/**
	 * Get all publish status
	 * @param bundleId
	 * @return
	 * @throws DotPublisherException
	 */
	//Select
	public abstract List<PublishAuditStatus> getAllPublishAuditStatus() throws DotPublisherException;
	
	
	/**
	 * Get the date of the last bundle sent
	 * @param bundleId
	 * @return
	 * @throws DotPublisherException
	 */
	//Select
	public abstract Date getLastPublishAuditStatusDate() throws DotPublisherException;
	
	/**
	 * Get all publish status paginated
	 * @param offset
	 * @param limit
	 * @return
	 * @throws DotPublisherException
	 */
	public abstract List<PublishAuditStatus> getAllPublishAuditStatus(Integer limit, Integer offset) throws DotPublisherException;

	public abstract List<PublishAuditStatus> getAllPublishAuditStatus(int limit, int offset, int limitAssets) throws DotPublisherException;

	/**
	 * Get {@link PublishAuditStatus} paginated and filtered
	 * @param limit limit of rows for retrieved page
	 * @param offset offset of rows for retrieved page
	 * @param limitAssets max limit of assets to retrieve for each {@link PublishAuditStatus}
	 * @param filter filter to apply to the query or null if no filter
	 * @return List of {@link PublishAuditStatus}
	 * @throws DotPublisherException if any error occurs
	 */
	public abstract List<PublishAuditStatus> getPublishAuditStatus(
			int limit, int offset, int limitAssets, String filter) throws DotPublisherException;

	/**
	 * count all publish status
	 * @param offset
	 * @param limit
	 * @return
	 * @throws DotPublisherException
	 */
	public abstract Integer countAllPublishAuditStatus() throws DotPublisherException;

	/**
	 * Count filtered {@link PublishAuditStatus}
	 * @param filter filter to apply to the query or null if no filter
	 * @return number of rows that match the filter
	 * @throws DotPublisherException if any error occurs
	 */
	public abstract Integer countPublishAuditStatus(
			String filter) throws DotPublisherException;

	/**
	 * Gets all audit status not yet ended
	 * @return
	 * @throws DotPublisherException
	 */
	public abstract List<PublishAuditStatus> getPendingPublishAuditStatus() throws DotPublisherException;

    /**
     * Updates the audit table with the bundle info and status
     *
     * @param endpointId
     * @param groupId
     * @param bundleFolder
     * @return
     * @throws DotPublisherException
     */
    public abstract PublishAuditStatus updateAuditTable ( String endpointId, String groupId, String bundleFolder ) throws DotPublisherException;

    /**
     * Updates the audit table with the bundle info and status
     *
     * @param endpointId
     * @param groupId
     * @param bundleFolder
     * @param updateDates  True if want to override the create_date and status_updated with the current date
     * @return
     * @throws DotPublisherException
     */
    public abstract PublishAuditStatus updateAuditTable ( String endpointId, String groupId, String bundleFolder, Boolean updateDates ) throws DotPublisherException;

    /**
     * Find out if the publisher is retrying to process the bundle.
     *
     * @return true if the bundle has PublishAuditStatus with a number of tries > 0, false
     * otherwise.
     */
    public abstract boolean isPublishRetry(final String bundleId);

	/**
	 * Returns a list of bundle ids according the diff status
	 *
	 * @param statusList List of Status
	 * @return list of bundle ids
	 */
	public abstract List<String> getBundleIdByStatus(final List<Status> statusList, final int limit, final int offset)
			throws DotDataException;

	/**
	 * Returns a list of bundle ids according the diff status that the user id is the owner
	 *
	 * @param statusList List of Status
	 * @param userId owner of the bundles
	 * @return
	 * @throws DotDataException
	 */
	public abstract List<String> getBundleIdByStatusFilterByOwner(final List<Status> statusList, final int limit, final int offset, final String userId)
			throws DotDataException;

	/**
	 * Get {@link PublishAuditStatus} paginated with combined text and status filtering.
	 * The text filter searches both bundle_id and bundle name (via JOIN with publishing_bundle table).
	 *
	 * @param limit       limit of rows for retrieved page
	 * @param offset      offset of rows for retrieved page
	 * @param limitAssets max limit of assets to retrieve for each {@link PublishAuditStatus}
	 * @param filter      case-insensitive partial match filter on bundle_id and bundle name, or null for no text filter
	 * @param statusList  list of statuses to filter by, or empty/null for all statuses
	 * @return List of {@link PublishAuditStatus}
	 * @throws DotPublisherException if any error occurs
	 */
	public abstract List<PublishAuditStatus> getPublishAuditStatus(
			int limit, int offset, int limitAssets, String filter, List<Status> statusList) throws DotPublisherException;

	/**
	 * Count {@link PublishAuditStatus} matching combined text and status filters.
	 * The text filter searches both bundle_id and bundle name (via JOIN with publishing_bundle table).
	 *
	 * @param filter     case-insensitive partial match filter on bundle_id and bundle name, or null for no text filter
	 * @param statusList list of statuses to filter by, or empty/null for all statuses
	 * @return number of rows that match the filters
	 * @throws DotPublisherException if any error occurs
	 */
	public abstract Integer countPublishAuditStatus(
			String filter, List<Status> statusList) throws DotPublisherException;

}