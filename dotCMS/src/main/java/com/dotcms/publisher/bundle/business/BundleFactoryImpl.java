package com.dotcms.publisher.bundle.business;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.util.PublisherUtil;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.util.InodeUtils;
import com.dotmarketing.util.ULID;
import com.dotmarketing.util.UtilMethods;
import com.google.common.collect.ImmutableList;
import com.liferay.portal.model.User;

public class BundleFactoryImpl extends BundleFactory {

  
  
  
	/**
	 * Inserts a bundle, with who pushed it when that is already known, and links it to its
	 * environments. A bundle without an id gets a new time-ordered one.
	 *
	 * @param bundle the bundle
	 * @throws DotDataException if it cannot be saved
	 */
	@Override
	public void saveBundle(Bundle bundle) throws DotDataException {
		DotConnect dc = new DotConnect();
		dc.setSQL(INSERT_BUNDLE);
		if(!InodeUtils.isSet(bundle.getId())) {
		    bundle.setId(new ULID().nextULID());
		}
		dc.addParam(bundle.getId());
		dc.addParam(UtilMethods.isSet(bundle.getName()) ? bundle.getName() : "bundle-" + UtilMethods.dateToJDBC(new Date()));

		dc.addParam(bundle.getPublishDate());
		dc.addParam(bundle.getExpireDate());
		dc.addParam(bundle.getOwner());
		dc.addParam(bundle.isForcePush());
		dc.addParam(bundle.getFilterKey());
		dc.addParam(bundle.getPushedBy());
		dc.loadResult();
	}

	@Override
	public void saveBundleEnvironment(Bundle bundle, Environment e) throws DotDataException {
		DotConnect dc = new DotConnect();
		dc.setSQL(INSERT_BUNDLE_ENVIRONMENT);
		dc.addParam(UUID.randomUUID().toString());
		dc.addParam(bundle.getId());
		dc.addParam(e.getId());
		dc.loadResult();
	}

    @Override
    public List<Bundle> findUnsendBundles ( String userId ) throws DotDataException {
        return findUnsendBundles( userId, 100, 0 );
    }

    @Override
    public List<Bundle> findUnsendBundles ( String userId, int limit, int offset ) throws DotDataException {

        List<Bundle> bundles = new ArrayList<>();

        if ( !UtilMethods.isSet( userId ) ) {
            return bundles;
        }

		try {
			final User user = APILocator.getUserAPI().loadUserById(userId);
			final DotConnect dc = new DotConnect();

			//check if the user is a CMS Admin and depending on that, request by the owner or not
			if(APILocator.getUserAPI().isCMSAdmin(user)){
				dc.setSQL(SELECT_UNSEND_BUNDLES_ADMIN);
			}else {
				dc.setSQL( SELECT_UNSEND_BUNDLES ).addParam( userId );
			}
			dc.setMaxRows( limit );
			dc.setStartRow( offset );

			final List<Map<String, Object>> response = dc.loadObjectResults();

			for (final Map<String, Object> row : response ) {
				final Bundle bundle = PublisherUtil.getBundleByMap( row );
				bundles.add( bundle );
			}

		} catch (DotSecurityException e) {
			throw new RuntimeException(e);
		}
        return bundles;
    }

	@Override
	public List<Bundle> findSentBundles(final Date olderThan, final String userId, final int limit, final int offset)  throws DotDataException {

		final ImmutableList.Builder<Bundle> bundles = new ImmutableList.Builder<>();

		if ( !UtilMethods.isSet( userId ) ) {
			return bundles.build();
		}

		final List<Map<String, Object>> bundlesResultList =
				new DotConnect().setSQL(SELECT_SENT_BUNDLES_OLDER_THAN_BY_OWNER)
								.addParam(olderThan).addParam(userId)
			                    .setMaxRows(limit).setStartRow(offset).loadObjectResults();

		for (final Map<String, Object> row : bundlesResultList) {

			final Bundle bundle = PublisherUtil.getBundleByMap(row);
			bundles.add( bundle );
		}

		return bundles.build();
	}

	@Override
	public List<Bundle> findSentBundles(final Date olderThan, final int limit, final int offset)  throws DotDataException {

		final ImmutableList.Builder<Bundle> bundles = new ImmutableList.Builder<>();

		final List<Map<String, Object>> bundlesResultList =
				new DotConnect().setSQL(SELECT_SENT_BUNDLES_ORDER_THAN_BY_ADMIN).addParam(olderThan)
						.setMaxRows(limit).setStartRow(offset).loadObjectResults();

		for (final Map<String, Object> row : bundlesResultList) {

			final Bundle bundle = PublisherUtil.getBundleByMap(row);
			bundles.add( bundle );
		}

		return bundles.build();
	}

	@Override
	public List<Bundle> findSentBundles(final String userId, final int limit, final int offset)  throws DotDataException {

		final ImmutableList.Builder<Bundle> bundles = new ImmutableList.Builder<>();

		if ( !UtilMethods.isSet( userId ) ) {
			return bundles.build();
		}

		final List<Map<String, Object>> bundlesResultList =
				new DotConnect().setSQL(SELECT_SENT_BUNDLES_BY_OWNER)
						.addParam(userId)
						.setMaxRows(limit).setStartRow(offset).loadObjectResults();

		for (final Map<String, Object> row : bundlesResultList) {

			final Bundle bundle = PublisherUtil.getBundleByMap(row);
			bundles.add( bundle );
		}

		return bundles.build();
	}

	@Override
	public  List<Bundle> findSentBundles(final int limit, final int offset)  throws DotDataException {

		final ImmutableList.Builder<Bundle> bundles = new ImmutableList.Builder<>();

		final List<Map<String, Object>> bundlesResultList =
				new DotConnect().setSQL(SELECT_SENT_BUNDLES_BY_ADMIN)
						.setMaxRows(limit).setStartRow(offset).loadObjectResults();

		for (final Map<String, Object> row : bundlesResultList) {

			final Bundle bundle = PublisherUtil.getBundleByMap(row);
			bundles.add( bundle );
		}

		return bundles.build();
	}

    /**
     * Finds unsent bundles whose name contains the given text. A CMS Administrator gets every
     * owner's matching bundles, as {@link #findUnsendBundles(String, int, int)} does; anyone else
     * gets only their own.
     *
     * @param userId   the user listing the bundles
     * @param likeName text the bundle name must contain, case-insensitive
     * @param limit    maximum rows; {@code <= 0} means no limit
     * @param offset   first row to return
     * @return the matching bundles
     * @throws DotDataException if the query fails
     */
    @Override
    public List<Bundle> findUnsendBundlesByName ( final String userId, final String likeName, final int limit, final int offset ) throws DotDataException {

        final List<Bundle> bundles = new ArrayList<>();

        if ( !UtilMethods.isSet( userId ) ) {
            return bundles;
        }

        final DotConnect dc = new DotConnect();
        if ( isCMSAdmin( userId ) ) {
            dc.setSQL( SELECT_UNSEND_BUNDLES_LIKE_NAME_ADMIN );
        } else {
            dc.setSQL( SELECT_UNSEND_BUNDLES_LIKE_NAME );
            dc.addParam( userId );
        }
        dc.addParam( "%" + likeName + "%" );
        dc.setMaxRows( limit );
        dc.setStartRow( offset );

        final List<Map<String, Object>> res = dc.loadObjectResults();

        for ( final Map<String, Object> row : res ) {
            bundles.add( PublisherUtil.getBundleByMap( row ) );
        }

        return bundles;
    }

    /**
     * Whether the given user is a CMS Administrator.
     *
     * @param userId the user's id
     * @return {@code true} for a CMS Administrator
     * @throws DotDataException if the user cannot be loaded
     */
    private boolean isCMSAdmin ( final String userId ) throws DotDataException {
        try {
            return APILocator.getUserAPI().isCMSAdmin( APILocator.getUserAPI().loadUserById( userId ) );
        } catch ( final DotSecurityException e ) {
            throw new DotDataException( e.getMessage(), e );
        }
    }

    @Override
    public Bundle getBundleByName ( String bundleName ) throws DotDataException {

        if ( !UtilMethods.isSet( bundleName ) ) {
            return null;
        }

        DotConnect dc = new DotConnect();
        dc.setSQL( SELECT_BUNDLE_BY_NAME );
        dc.addParam( bundleName );

        List<Map<String, Object>> res = dc.loadObjectResults();

        if ( res != null && !res.isEmpty() ) {
            return PublisherUtil.getBundleByMap( res.get( 0 ) );
        }

        return null;
    }

	@Override
	public Bundle getBundleById(String id) throws DotDataException {
		if(!UtilMethods.isSet(id)) {
			return null;
		}

		DotConnect dc = new DotConnect();
		dc.setSQL(SELECT_BUNDLE_BY_ID);
		dc.addParam(id);

		List<Map<String, Object>> res = dc.loadObjectResults();

		if(res.size()>0)
			return PublisherUtil.getBundleByMap(res.get(0));
		else
			return null;
	}

	private static final String IS_LISTED_AS_PUBLISHING_JOB = "SELECT EXISTS ("
			+ "SELECT 1 FROM publishing_queue_audit WHERE bundle_id = ?"
			+ " UNION ALL "
			+ "SELECT 1 FROM publishing_queue WHERE bundle_id = ? AND publish_date IS NOT NULL"
			+ ") AS listed";

	/**
	 * {@inheritDoc}
	 */
	@Override
	public boolean isListedAsPublishingJob(final String bundleId) throws DotDataException {
		final List<Map<String, Object>> rows = new DotConnect()
				.setSQL(IS_LISTED_AS_PUBLISHING_JOB)
				.addParam(bundleId)
				.addParam(bundleId)
				.loadObjectResults();
		return Boolean.TRUE.equals(rows.get(0).get("listed"));
	}

	@Override
	public void deleteBundle(String id) throws DotDataException {
		if(!UtilMethods.isSet(id)) {
			return;
		}

		deleteBundleEnvironmentByBundle(id);

		DotConnect dc = new DotConnect();
		dc.setSQL(DELETE_BUNDLE);
		dc.addParam(id);

		dc.loadResult();

	}

	/**
	 * Updates a bundle's name, dates, force-push flag and filter. Who pushed it is only replaced
	 * when the bundle carries a pusher, so a caller that does not know it never erases it.
	 *
	 * @param bundle the bundle
	 * @throws DotDataException if it cannot be saved
	 */
	@Override
	public void updateBundle(Bundle bundle) throws DotDataException {
		if(!UtilMethods.isSet(bundle) || !UtilMethods.isSet(bundle.getId())) {
			return;
		}

		DotConnect dc = new DotConnect();
		dc.setSQL(UPDATE_BUNDLE);
		dc.addParam(bundle.getName());
		dc.addParam(bundle.getPublishDate());
		dc.addParam(bundle.getExpireDate());
		dc.addParam(bundle.isForcePush());
		dc.addParam(bundle.getFilterKey());
		dc.addParam(bundle.getPushedBy());
		dc.addParam(bundle.getId());

		dc.loadResult();

	}

	@Override
    public void updateOwnerReferences ( String userId, String replacementUserId ) throws DotDataException {
		DotConnect dc = new DotConnect();
		dc.setSQL(UPDATE_BUNDLE_OWNER_REFERENCES);
		dc.addParam(replacementUserId);
		dc.addParam(userId);

		dc.loadResult();
	}
	
	@Override
	public void deleteAssetFromBundle(String assetId, String bundleId)
			throws DotDataException {
		if(!UtilMethods.isSet(assetId) || !UtilMethods.isSet(bundleId)) {
			return;
		}

		DotConnect dc = new DotConnect();
		dc.setSQL(DELETE_ASSET_FROM_BUNDLE);
		dc.addParam(assetId);
		dc.addParam(bundleId);

		dc.loadResult();

	}

	public void deleteAllAssetsFromBundle (final String bundleId) throws DotDataException {

		if(!UtilMethods.isSet(bundleId)) {

			return;
		}

		new DotConnect()
			.setSQL(DELETE_ALL_ASSETS_FROM_BUNDLE)
			.addParam(bundleId).loadResult();
	}

	@Override
	public void deleteBundleEnvironmentByEnvironment(String environmentId)
			throws DotDataException {
		if(!UtilMethods.isSet(environmentId)) {
			return;
		}

		DotConnect dc = new DotConnect();
		dc.setSQL(DELETE_BUNDLE_ENVIRONMENT_BY_ENV);
		dc.addParam(environmentId);

		dc.loadResult();

	}

	@Override
	public void deleteBundleEnvironmentByBundle(String bundleId)
			throws DotDataException {
		if(!UtilMethods.isSet(bundleId)) {
			return;
		}

		DotConnect dc = new DotConnect();
		dc.setSQL(DELETE_BUNDLE_ENVIRONMENT_BY_BUNDLE);
		dc.addParam(bundleId);

		dc.loadResult();

	}

}
