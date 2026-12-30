package com.dotcms.publisher.bundle.business;

import java.io.File;
import java.util.Date;
import java.util.List;

import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.liferay.portal.model.User;

public interface BundleAPI {

	/**
	 * persists the given Bundle object to the underlying data layer.
	 *
	 * @param	bundle	the bundle to be persisted
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */

	public void saveBundle(Bundle bundle)  throws DotDataException;

	/**
	 * persists the given Bundle object, and sets the given Environment List as the destination environments
	 * of the bundle.
	 *
	 * The environments included in the given List must already exist, they will not be created.
	 *
	 * @param	bundle	the bundle to be persisted
	 * @param	environments	the list of destination environments
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */

	public void saveBundle(Bundle bundle, List<Environment> environments)  throws DotDataException;

	/**
	 * persists the given Environment as a destination of the given Bundle.
	 *
	 * Both the environment and the bundle must exist, they will not be created.
	 *
	 * @param	bundle	the bundle whose destination the given environment will be added to
	 * @param	environments	the environment to be saved as destination of the given bundle
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */

	public void saveBundleEnvironment(Bundle b, Environment e) throws DotDataException;

	/**
	 * persists the given Environment List as a destination of the given Bundle
	 *
	 * Both the environments in the List and the bundle must exist, they will not be created.
	 *
	 * @param	bundle	the bundle whose destination the given environments will be added to
	 * @param	environments	the environments to be saves as destinations of the given bundle
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */

	public void saveBundleEnvironments(Bundle b, List<Environment> envs) throws DotDataException;

	/**
	 * returns a List of bundles that haven't been sent to any Environment
	 *
	 *
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */

	public List<Bundle> getUnsendBundles(String userId) throws DotDataException;

    /**
     * Returns a list on un-send (haven't been sent to any Environment) bundles filtered by owner
     *
     * @param userId
     * @param limit  -1 for no limit
     * @param offset
     * @return
     * @throws DotDataException
     */
    public List<Bundle> getUnsendBundles ( String userId, int limit, int offset ) throws DotDataException;

    /**
     * Returns a list on un-send bundles (haven't been sent to any Environment) filtered by owner and name.
     * <br/>This method will return a list of bundles that contains the given words (like (%likeName%))
     *
     * @param userId
     * @param likeName
     * @param limit    -1 for no limit
     * @param offset
     * @return
     * @throws DotDataException
     */
    public List<Bundle> getUnsendBundlesByName ( String userId, String likeName, int limit, int offset ) throws DotDataException;

	/**
	 * returns the Bundle object with the given name, if any
	 *
	 *
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */
	public Bundle getBundleByName(String name) throws DotDataException;

	/**
	 * returns the Bundle object with the given id, if any
	 *
	 *
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */
	public Bundle getBundleById(String id) throws DotDataException;

	/**
	 * deletes the Bundle with the given id
	 *
	 *
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */
	public void deleteBundle(String id) throws DotDataException;

	/**
	 * Deletes a bundle with given id, plus all dependencies such as asset in the queue, audit, etc.
	 *
	 * Assets will be removed by cron job
	 * @param id {@link String}
	 * @param user {@link com.liferay.portal.model.User} user to use to check permissions
	 * @throws DotDataException
	 */
	public void deleteBundleAndDependencies(String id, User user) throws DotDataException;

	/**
	 * Deletes all sent bundles older than order than olderThan argument
	 *
	 * @param olderThan {@link Date} will remove all sent bundles older than it
	 * @param user      {@link User} User to check the deleting permissions
	 * @return BundleDeleteResult, Set of bundle ids deleted
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */
	BundleDeleteResult deleteBundleAndDependenciesOlderThan(Date olderThan, User user) throws DotDataException;

	/**
	 * Deletes all bundles, if the user is admin will delete all bundles, otherwise only the bundles allowed to the user.
	 * @param user {@link User}
	 * @param statuses {@link com.dotcms.publisher.business.PublishAuditStatus.Status} array of statuses
	 * @return BundleDeleteResult, Set of bundle identifiers deleted
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */
	BundleDeleteResult  deleteAllBundles(User user, PublishAuditStatus.Status ...statuses) throws DotDataException;

	/**
	 * updates the Bundle with the given id
	 *
	 *
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */
	public void updateBundle(Bundle bundle) throws DotDataException;

	/**
	 * updates the Bundles owned by userId with the owner given by replacementUserId
	 *
	 *
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */
    public void updateOwnerReferences( String userId, String replacementUserId ) throws DotDataException;

	/**
	 * deletes the Asset with the given assetId from the Bundle with the given bundleId
	 *
	 *
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 */
	public void deleteAssetFromBundle(String assetId, String bundleId) throws DotDataException;

	/**
	 * deletes the Asset with the given assetId from the Bundle with the given bundleId and also
	 * the {@link PublishAuditStatus} if it's the last asset of the bundle. It performs no check on
	 * who makes the change.
	 *
	 *
	 * @throws	DotDataException	thrown when an error in the underlying data layer occurs
	 * @deprecated use {@link #deleteAssetFromBundleAndAuditStatus(String, String, User)}, which
	 * checks that the user may change the bundle
	 */
	@Deprecated
	public void deleteAssetFromBundleAndAuditStatus(String assetId, String bundleId) throws DotDataException;

	/**
	 * Removes an asset from a bundle on behalf of a user, and deletes the bundle's
	 * {@link PublishAuditStatus} when that was the bundle's last asset.
	 * <p>Only a CMS Administrator or the owner of the bundle may change its contents
	 * (see {@link #checkCanModifyBundle(Bundle, User)}).</p>
	 *
	 * @param assetId  identifier of the asset to remove
	 * @param bundleId identifier of the bundle
	 * @param user     {@link User} making the change
	 * @throws DotDataException     when the bundle does not exist or the data layer fails
	 * @throws DotSecurityException when the user may not change the bundle
	 */
	void deleteAssetFromBundleAndAuditStatus(String assetId, String bundleId, User user)
			throws DotDataException, DotSecurityException;

	/**
	 * Checks that a user may change a bundle: its contents, or the bundle itself. A CMS
	 * Administrator may change any bundle; any other user only the bundles they own.
	 *
	 * @param bundle the bundle to change
	 * @param user   {@link User} making the change
	 * @throws DotDataException     when the user's roles cannot be read
	 * @throws DotSecurityException when the user is missing, or is neither a CMS Administrator nor
	 *                              the owner of the bundle
	 */
	void checkCanModifyBundle(Bundle bundle, User user) throws DotDataException, DotSecurityException;

	/**
	 * Checks that a user may read a bundle. A bundle listed as a publishing job (it has an audit
	 * record or a dated queue row) is shown in the Publishing Queue to everyone with access to
	 * it, so anyone may; any other bundle has not been sent yet and belongs to its owner, so only
	 * its owner or a CMS Administrator may (see {@link #checkCanModifyBundle(Bundle, User)}).
	 *
	 * @param bundle the bundle to read or act on
	 * @param user   {@link User} making the request
	 * @throws DotDataException     when the bundle's job records or the user's roles cannot be read
	 * @throws DotSecurityException when the bundle is not listed as a publishing job and the user
	 *                              is neither its owner nor a CMS Administrator
	 */
	void checkCanAccessBundle(Bundle bundle, User user) throws DotDataException, DotSecurityException;

	/**
	 * Checks that a user may upload a bundle archive stored under the given id. An upload replaces
	 * the archive and the audit record of the bundle with that id, so when a bundle with that id
	 * exists here, listed as a publishing job or not, only its owner or a CMS Administrator may
	 * (see {@link #checkCanModifyBundle(Bundle, User)}). A bundle that has no bundle record but
	 * has an audit record, as an earlier upload leaves, may only be replaced by the user the
	 * record names as its uploader, which is why that user can upload the same archive again to
	 * retry, or by a CMS Administrator. An id with neither is always accepted, which is how a
	 * bundle generated on another server is received. Call it before anything of the upload is
	 * written.
	 *
	 * @param bundleId the id the uploaded archive would be stored under
	 * @param user     {@link User} uploading
	 * @throws DotDataException     when the bundle, its audit record or the user's roles cannot
	 *                              be read
	 * @throws DotSecurityException when the id belongs to a bundle the user neither owns, nor
	 *                              uploaded, nor may change as a CMS Administrator
	 */
	void checkCanUploadBundle(String bundleId, User user) throws DotDataException, DotSecurityException;

    /**
     * This takes a bundle and generates the tar.gzipped output file.  The resulting file will be placed under
     * the ConfigUtils.getBundlePath() + "/" + bundleId + ".tar.gz"
     */
    public File generateTarGzipBundleFile(Bundle bundle);

}
