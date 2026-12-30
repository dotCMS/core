/*
*
* Copyright (c) 2025 dotCMS LLC
* Use of this software is governed by the Business Source License included
* in the LICENSE file found at in the root directory of software.
* SPDX-License-Identifier: BUSL-1.1
*
*/

package com.dotcms.enterprise.publishing.remote.bundler;

import com.dotcms.enterprise.LicenseUtil;
import com.dotcms.enterprise.license.LicenseLevel;
import com.dotcms.publisher.business.PublishQueueElement;
import com.dotcms.publisher.pusher.PushPublisherConfig;
import com.dotcms.publisher.pusher.wrapper.UserWrapper;
import com.dotcms.publishing.*;
import com.dotcms.publishing.output.BundleOutput;
import com.dotcms.rendering.velocity.viewtools.util.UserCopies;
import com.dotmarketing.beans.UserProxy;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.business.UserProxyAPI;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.PushPublishLogger;
import com.liferay.portal.model.User;

import java.io.File;
import java.io.FileFilter;
import java.io.OutputStream;
import java.util.Calendar;
import java.util.List;

/**
 * @author Jonathan Gamba
 *         Date: 5/29/13
 */
public class UserBundler implements IBundler {

    private PushPublisherConfig config;
    private UserAPI userAPI;
    private UserProxyAPI userProxyAPI;

    public final static String USER_PREFIX = "user_";
    public final static String FOLDER_USERS = "users";
    public final static String WRAPPER_DESCRIPTOR_EXTENSION = ".user.xml";

    @Override
    public String getName () {
        return "User Bundler";
    }

    @Override
    public void setConfig ( PublisherConfig pc ) {
        config = (PushPublisherConfig) pc;
        userAPI = APILocator.getUserAPI();
        userProxyAPI = APILocator.getUserProxyAPI();
    }

    @Override
    public void setPublisher(IPublisher publisher) {
    }

    /**
     * Writes one file per queued user, under the bundle's users folder, with the user's data and
     * its own role. Credential fields are left out (see {@link #copyForBundle(User)}).
     *
     * @param bundleOutput the bundle the user files are written to
     * @param status the status of the bundle build, which records a failure
     * @throws DotBundleException if a user cannot be loaded or written
     */
    @Override
    public void generate(final BundleOutput bundleOutput, final BundlerStatus status) throws DotBundleException {

        if ( LicenseUtil.getLevel() < LicenseLevel.PROFESSIONAL.level ) {
            throw new RuntimeException( "need an enterprise pro license to run this bundler" );
        }

        PushPublisherConfig.Operation operation = config.getOperation();

        try {
            List<PublishQueueElement> assets = config.getAssets();
            final PublisherFilter publisherFilter = APILocator.getPublisherAPI().createPublisherFilter(config.getId());
            for ( PublishQueueElement element : assets ) {

                if(!element.getType().equals("user") || publisherFilter.doesExcludeClassesContainsType(element.getType())) {
                    continue;
                }

                //Getting the user id to publish
                String asset = element.getAsset();
                String userId = asset.replace( USER_PREFIX, "" );

                //Load all the related info to this user id
                User user = userAPI.loadUserById( userId );

                Role userRole = APILocator.getRoleAPI().getUserRole(user);

                //Prepare and Bundle the found user, without its credential fields
                UserWrapper wrapper = new UserWrapper( copyForBundle( user ), userRole );
                wrapper.setOperation( operation );

                //Prepare the file where we are going to write all this user information
                String uri = user.getUserId();
                if ( !uri.endsWith( WRAPPER_DESCRIPTOR_EXTENSION ) ) {
                    uri = uri.replace( WRAPPER_DESCRIPTOR_EXTENSION, "" ).trim();
                    uri += WRAPPER_DESCRIPTOR_EXTENSION;
                }
                final String myFileUrl = File.separator + FOLDER_USERS + File.separator + uri;

                try(final OutputStream outputStream = bundleOutput.addFile(myFileUrl)) {

                    BundlerUtil.objectToXML(wrapper, outputStream);
                }

                bundleOutput.setLastModified( myFileUrl, Calendar.getInstance().getTimeInMillis() );

                if ( Config.getBooleanProperty( "PUSH_PUBLISHING_LOG_DEPENDENCIES", false ) ) {
                    PushPublishLogger.log( getClass(), "User bundled for pushing. Operation : " + config.getOperation() + ", User id: " + userId, config.getId() );
                }
            }
        } catch ( Exception e ) {
            status.addFailure();
            throw new DotBundleException( this.getClass().getName() + " : " + "generate()" + e.getMessage() + ": Unable to pull content", e );
        }
    }

    /**
     * Returns the copy of a user that goes into a bundle file: the profile fields of the given
     * user without its password, password-reset token or remember-me token, none of which a
     * receiving instance uses (it gives a new user a password of its own). The given user, often
     * the cached instance, is not changed.
     *
     * @param user the user to bundle
     * @return a new {@link User} with the same profile values and no credential fields
     */
    static User copyForBundle(final User user) {
        return UserCopies.withoutCredentials(user);
    }

    @Override
    public FileFilter getFileFilter () {
        return new UserBundlerFilter();
    }

    public class UserBundlerFilter implements FileFilter {

        @Override
        public boolean accept ( File pathName ) {
            return (pathName.isDirectory() || pathName.getName().endsWith( WRAPPER_DESCRIPTOR_EXTENSION ));
        }

    }

}
