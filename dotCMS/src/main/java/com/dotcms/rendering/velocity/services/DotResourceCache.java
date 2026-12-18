/**
 * 
 */
package com.dotcms.rendering.velocity.services;

import com.dotcms.rendering.velocity.util.TemplateEditableObject;
import com.dotcms.rendering.velocity.util.TemplateEditableObject.DefinedScope;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.google.common.collect.ImmutableSet;
import com.dotmarketing.business.Cachable;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.DotCacheAdministrator;
import com.dotmarketing.util.Logger;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.velocity.runtime.RuntimeConstants;
import org.apache.velocity.runtime.RuntimeServices;
import org.apache.velocity.runtime.resource.Resource;
import org.apache.velocity.runtime.resource.ResourceCache;

/**
 * @author Jason Tesser
 * @author Andres Olarte
 * @since 1.6.5 The DotResourceCache was created to allow velocities cache to be distributed across
 *        nodes in a cluster. It also allows the dotCMS to set velocity to always cache and pull
 *        from cache Our services methods which generate the velocity files will handle the filling
 *        and removing of The cache. If something is not in cache though the DotResourceLoader will
 *        be called.
 */
public class DotResourceCache implements ResourceCache, Cachable {


    private DotCacheAdministrator cache;

    private String primaryGroup = "VelocityCache";
    private String macroCacheGroup = "VelocityMacroCache";
    // region's name for the cache
    private String[] groupNames = {primaryGroup, macroCacheGroup};
    private static final String MACRO_PREFIX = "MACRO_PREFIX";
    private final Set<String> ignoreGlobalVM;
    public final static String[] MACRO404 = new String[] {"MACRO404"};


    public DotResourceCache() {
        cache = CacheLocator.getCacheAdministrator();
        String files = System.getProperty(RuntimeConstants.VM_LIBRARY);
        Set<String> holder = new HashSet<>();
        for (String file : files.split(",")) {
            if (file != null) {
                // System.out.println("FILE: " +file);
                holder.add(file.trim());
            }
        }
        ignoreGlobalVM = ImmutableSet.copyOf(holder);
    }

    public String[] getMacro(String name) {


        String[] rw = (String[]) cache.getNoThrow(MACRO_PREFIX + name, macroCacheGroup);
        
        return rw;

    }
    public void putMacro404(final String name) {
        cache.put(MACRO_PREFIX +name, MACRO404, macroCacheGroup);
        
        
    }
    /**
     * Stores a macro's text, as {@code #macro} defined it, so a server that has not defined it can restore it.
     *
     * @param name the macro's name
     * @param content the macro's {@code #macro ... #end} text
     * @param scope how the macro runs when called, decided where it was defined (see
     *              {@link TemplateEditableObject#scopeOfDefinition(String)})
     */
    public void putMacro(final String name, final String content, final DefinedScope scope) {
        if (name == null || content == null) {
            Logger.warn(this.getClass(), "Cannot add a null macro to cache:" + name + " / " + content);
            return;
        }
        final String[] rw = {name, content, scope.cacheValue()};
        cache.put(MACRO_PREFIX + name, rw, macroCacheGroup);
    }

    /**
     * Stores a macro's text with no record of where it was defined, so it is restored read-only.
     *
     * @param name the macro's name
     * @param content the macro's {@code #macro ... #end} text
     * @deprecated use {@link #putMacro(String, String, DefinedScope)}, which keeps how the macro runs
     */
    @Deprecated
    public void putMacro(final String name, final String content) {
        putMacro(name, content, DefinedScope.READ_ONLY);
    }

    /**
     * Tells how a cached macro runs when called. An entry with no recorded decision, as servers before this one
     * stored them, is read-only, since nothing tells where it was defined.
     *
     * @param macro an entry {@link #getMacro(String)} returned
     * @return the decision recorded with the entry
     */
    public static DefinedScope scopeOf(final String[] macro) {
        return DefinedScope.fromCacheValue(macro.length < 3 ? null : macro[2]);
    }

    /*
     * (non-Javadoc)
     * 
     * @see org.apache.velocity.runtime.resource.ResourceCache#get(java.lang.Object)
     */
    @Override
    public Resource get(final Object resourceKey) {

        final VelocityResourceKey key = new VelocityResourceKey(resourceKey);

        if(key.type == VelocityType.CONTAINER) {
            Map<String, Resource> map= (Map<String, Resource>) cache.getNoThrow(key.cacheKey, primaryGroup);
            if(map==null) {
                return null;
            }else {
                return map.get(key.path);
            }
        }
        else {
            return (Resource) cache.getNoThrow(key.cacheKey, primaryGroup);
        }

    }

    @Override
    public void initialize(RuntimeServices rs) {
        cache = CacheLocator.getCacheAdministrator();
    }

    public void addMiss(Object resourceKey) {
        final VelocityResourceKey key = new VelocityResourceKey(resourceKey);
        Logger.debug(this.getClass(), () -> "velocityMiss:" + key);
    }

    public boolean isMiss(Object resourceKey) {
        return false;
    }

    @Override
    public Resource put(final Object resourceKey, final Resource resource) {
        final VelocityResourceKey key = new VelocityResourceKey(resourceKey);
        if (resource != null && ignoreGlobalVM.contains(resource.getName())) {
            return resource;
        }

        if(key.type == VelocityType.CONTAINER) {
            Map<String, Resource> map= (Map<String, Resource>) cache.getNoThrow(key.cacheKey, primaryGroup);
            if(null==map) {
                map=new ConcurrentHashMap<>();
            }
            map.put(key.path, resource);
            cache.put(key.cacheKey, map, primaryGroup);
            Logger.debug(this,()->String.format("Velocity-cache put key (path) : '%s'",key.path));
        }else {
        
            // Add the key to the cache
            cache.put(key.cacheKey, resource, primaryGroup);
            Logger.debug(this,()->String.format("Velocity-cache put key (cacheKey) : '%s'",key.cacheKey));
        }
        return resource;

    }

    @Override
    public Resource remove(final Object resourceKey) {
        
        final VelocityResourceKey key = (resourceKey instanceof VelocityResourceKey) ? (VelocityResourceKey)resourceKey :  new VelocityResourceKey(resourceKey);

        try {
            cache.remove(key.cacheKey, primaryGroup);
        } catch (Exception e) {
            Logger.debug(this, e.getMessage(), e);
        }
        return null;
    }

    public void clearCache() {
        for (String group : groupNames) {
            cache.flushGroup(group);
        }

        DotConcurrentFactory.getInstance().getSubmitter().submit(new MacroCacheRefresherJob());
    }



    public String[] getGroups() {
        return groupNames;
    }

    public String getPrimaryGroup() {
        return primaryGroup;
    }



}
