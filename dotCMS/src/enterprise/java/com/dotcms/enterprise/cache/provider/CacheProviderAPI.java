/*
*
* Copyright (c) 2025 dotCMS LLC
* Use of this software is governed by the Business Source License included
* in the LICENSE file found at in the root directory of software.
* SPDX-License-Identifier: BUSL-1.1
*
*/

package com.dotcms.enterprise.cache.provider;

import com.dotmarketing.business.cache.provider.CacheLookupTotals;
import com.dotmarketing.business.cache.provider.CacheProviderStats;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Class that will register and handle the different {@link com.dotmarketing.business.cache.provider.CacheProvider} implementations
 * in dotCMS, in order to defined custom CacheProviders is required an Enterprise
 * License, without it only the default CacheProviders can be use ({@link com.dotmarketing.business.cache.provider.guava.GuavaCache}
 * <br/>
 * <br/>
 * With a valid Enterprise License the CacheProviders to use can be specified using properties specifying the chain for a specific cache
 * region <strong>cache.mycacheregionexample.chain</strong> in the <strong>dotmarketing-config.properties</strong> file,
 * with those properties you can specify the list of classes to use as CacheProviders for each region, that list will also define the order of execution of those providers.
 * <p/>
 * In order to define a default chain to use for cache regions that are not specified in the <strong>dotmarketing-config.properties</strong>
 * the property <strong>cache.default.chain</strong> must be used.
 * <p/>
 * <strong>Examples:</strong>
 * <ul>
 * <li>cache.default.chain=com.dotmarketing.business.cache.provider.guava.TestCacheProvider,com.dotmarketing.business.cache.provider.guava.GuavaCache,com.dotmarketing.business.cache.provider.h2.H2CacheLoader</li>
 * <li>cache.velocitymemoryonlycache.chain=com.dotmarketing.business.cache.provider.guava.GuavaCache</li>
 * <li>cache.velocityuservtlcache.chain=com.dotmarketing.business.cache.provider.redis.RedisProvider,com.dotmarketing.business.cache.provider.h2.H2CacheLoader</li>
 * </ul>
 *
 * @author Jonathan Gamba
 *         Date: 8/31/15
 */
public interface CacheProviderAPI {

    public static final String LIVE_CACHE_PREFIX = "livecache";
    public static final String WORKING_CACHE_PREFIX = "workingcache";
    public static final String DEFAULT_CACHE = "default";

    /**
     * Registers this service to the OSGI Context, in order to be use for OSGI plugins
     */
    void registerBundleService ();

    /**
     * Initializes all the registered Cache Providers
     *
     * @throws Exception
     */
    void init () throws Exception;

    /**
     * Tells whether every cache provider in use keeps its entries in a store the whole cluster
     * shares (Redis, for example), so a removal on one node is already seen by the others and no
     * invalidation message needs to be sent. Returns false when no provider is registered.
     *
     * @return true when the cache is shared by the cluster
     */
    boolean isCacheSharedByCluster();

    /**
     * Use {@link #isCacheSharedByCluster()}.
     *
     * @return the same value as {@link #isCacheSharedByCluster()}
     * @deprecated renamed to {@link #isCacheSharedByCluster()}, which says what it checks
     */
    @Deprecated
    default boolean isDistributed() {
        return isCacheSharedByCluster();
    }

    /**
     * Tells whether every cache provider registered for the given region keeps its entries in a
     * store the whole cluster shares, so no invalidation message needs to be sent for it.
     *
     * @param group the cache region
     * @return true when that region's cache is shared by the cluster
     */
    boolean isGroupCacheSharedByCluster(String group);

    /**
     * Use {@link #isGroupCacheSharedByCluster(String)}.
     *
     * @param group the cache region
     * @return the same value as {@link #isGroupCacheSharedByCluster(String)}
     * @deprecated renamed to {@link #isGroupCacheSharedByCluster(String)}
     */
    @Deprecated
    default boolean isGroupDistributed(final String group) {
        return isGroupCacheSharedByCluster(group);
    }

    /**
     * Adds the given content to the given region and for a given key to
     * all the registered Cache Providers
     *
     * @param group
     * @param key
     * @param content
     */
    void put ( String group, String key, final Object content );

    /**
     * Searches and return the content in a given region and with a given key, this
     * method will try to search for the content in all the registered Cache Providers
     * but as soon as a record is found will stop the search and return that record.
     *
     * @param group
     * @param key
     * @return
     */
    Object get ( String group, String key );

    /**
     * Invalidates the given region in all the registered Cache Providers
     * Depending on value for ignoreDistributed flag, it won't invalidates on distributed Cache Providers
     * @param group
     * @param ignoreDistributed
     */
    void remove ( String group, boolean ignoreDistributed );

    /**
     * Invalidates a given key for a given region in all the registered Cache Providers
     * Depending on value for ignoreDistributed flag, it won't invalidates on distributed Cache Providers
     * @param group
     * @param key
     * @param ignoreDistributed
     */
    void remove ( String group, String key, boolean ignoreDistributed );

    /**
     * Invalidates all the regions in all the registered Cache Providers
     * Depending on value for ignoreDistributed flag, it won't invalidates on distributed Cache Providers
     * @param ignoreDistributed
     */
    void removeAll (boolean ignoreDistributed);

    /**
     * Returns all the regions found in all the registered Cache Providers
     *
     * @return
     */
    Set<String> getGroups ();

    /**
     * Returns stat data found in all the registered Cache Providers
     *
     * @return
     */
    List<CacheProviderStats> getStats ();

    /**
     * Returns the lookups counted since start by the providers that count them, read from
     * in-memory counters only: unlike {@link #getStats()} it never computes a region's size.
     *
     * @return the summed totals, or empty when no provider counts lookups
     */
    default Optional<CacheLookupTotals> getLookupTotals () {
        return Optional.empty();
    }

    /**
     * Shutdowns all the registered Cache Providers
     */
    void shutdown ();

}
