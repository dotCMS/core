/*
 * Copyright 2002-2004 The Apache Software Foundation.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.apache.velocity.tools.view.context;

import java.util.Map;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.servlet.ServletContext;

import org.apache.velocity.VelocityContext;
import org.apache.velocity.app.VelocityEngine;
import org.apache.velocity.context.Context;
import com.dotcms.rendering.velocity.viewtools.VelocityCredentials;
import com.dotcms.rendering.velocity.viewtools.VelocityRequestWrapper;
import com.dotcms.rendering.velocity.viewtools.VelocityResponseWrapper;

/**
 * <p>Velocity context implementation specific to the Servlet environment.</p>
 *
 * <p>It provides the following special features:</p>
 * <ul>
 *   <li>puts the request, response, session, and servlet context objects
 *       into the Velocity context for direct access, and keeps them 
 *       read-only</li>
 *   <li>supports a read-only toolbox of view tools</li>
 *   <li>auto-searches servlet request attributes, session attributes and
 *       servlet context attribues for objects</li>
 * </ul>
 *
 * <p>The {@link #internalGet(String key)} method implements the following search order
 * for objects:</p>
 * <ol>
 *   <li>toolbox</li>
 *   <li>servlet request, servlet response, servlet session, servlet context</li>
 *   <li>local hashtable of objects (traditional use)</li>
 *   <li>servlet request attribues, servlet session attribute, servlet context
 *     attributes</li>
 * </ol> 
 *
 * <p>The purpose of this class is to make it easy for web designer to work 
 * with Java servlet based web applications. They do not need to be concerned 
 * with the concepts of request, session or application attributes and the 
 * lifetime of objects in these scopes.</p>
 *  
 * <p>Note that the put() method always puts objects into the local hashtable.
 * </p>
 *
 * @author <a href="mailto:geirm@optonline.net">Geir Magnusson Jr.</a>
 * @author <a href="mailto:sidler@teamup.com">Gabe Sidler</a>
 *
 * @version $Id: ChainedContext.java 154102 2005-02-17 00:40:31Z nbubna $ 
 */
public class ChainedContext extends VelocityContext implements ViewContext
{

    /* the current toolbox, request, response, and session */
    private Map toolbox;
    private HttpServletRequest request;
    private HttpServletResponse response;
    private HttpSession session;

    /* what template code gets as $request, $response and $session (see VelocityRequestWrapper#forTemplates) */
    private HttpServletRequest templateRequest;
    private HttpServletResponse templateResponse;
    private HttpSession templateSession;


    /* the velocity engine being used */
    private VelocityEngine velocity;


    /**
     * @deprecated
     */
    public ChainedContext(Context ctx,
                          HttpServletRequest request,
                          HttpServletResponse response,
                          ServletContext application)
    {
        this(ctx, null, request, response);
    }


    public ChainedContext(VelocityEngine velocity,
                          HttpServletRequest request,
                          HttpServletResponse response)
    {
        this(null, velocity, request, response );
    }
    public ChainedContext(VelocityEngine velocity,
                    HttpServletRequest request,
                    HttpServletResponse response,ServletContext application)
    {
        this(null, velocity, request, response );
    }
    public ChainedContext(Context ctx,
                          VelocityEngine velocity,
                          HttpServletRequest request,
                          HttpServletResponse response)
    {
        super(null, ctx);

        this.velocity = velocity;
        this.request = VelocityRequestWrapper.wrapVelocityRequest(request);
        this.response = response;
        this.templateRequest = VelocityRequestWrapper.forTemplates(this.request);
        this.templateResponse = VelocityResponseWrapper.forTemplates(response);
        refreshSession();

    }


    /**
     * Takes the request's current session, as Java code and as template code see it.
     */
    private void refreshSession()
    {
        this.session = this.request.getSession(false);
        this.templateSession = null == this.session ? null : this.templateRequest.getSession(false);
    }


    /**
     * @deprecated Use setToolbox(Map) instead.
     */
    public void setToolbox(ToolboxContext box)
    {
        setToolbox(box.getToolbox());
    }


    /**
     * <p>Sets the toolbox of view tools.</p>
     *
     * @param box toolbox of view tools
     */
    public void setToolbox(Map box)
    {
        this.toolbox = box;
        /* just in case the servlet toolbox manager
         * had to create a new session to hold session tools
         * let's make sure this context's session ref is current */
        refreshSession();
    }


    /**
     * <p>Removes a view tool from this context's toolbox.</p>
     *
     * @param key the key of the tool to remove
     * @return the removed tool, or null if there was none
     */
    public Object removeTool(String key)
    {
        return toolbox == null ? null : toolbox.remove(key);
    }


    /**
     * <p>Puts a view tool in this context's toolbox, for example to restore one taken out with
     * {@link #removeTool(String)}. Does nothing when this context has no toolbox.</p>
     *
     * @param key the key of the tool
     * @param tool the tool
     */
    public void putTool(String key, Object tool)
    {
        if (toolbox != null)
        {
            toolbox.put(key, tool);
        }
    }


    /**
     * <p>Looks up and returns the object with the specified key.</p>
     * <p>See the class documentation for more details.</p>
     *
     * @param key the key of the object requested
     * @return the requested object or null if not found
     */
    public Object internalGet( String key )
    {
        Object o = null;

        /* search the toolbox */
        if (toolbox != null)
        {
            o = toolbox.get(key);
            if (o != null)
            {
                return o;
            }
        }

        /* make the four scopes of the Apocalypse Read only; template code gets the
         * request, response and session that do not give out the session id or tokens */
        if (key.equals(REQUEST))
        {
            return templateRequest;
        }
        else if(key.equals(RESPONSE))
        {
            return templateResponse;
        }
        else if (key.equals(SESSION))
        {
            return templateSession;
        }


        /* try the local hashtable */
        o = super.internalGet(key);
        if (o != null)
        {
            return o;
        }

        /* if not found, wander down the scopes; a request, response, session or context
         * found there is handed over in the form template code gets */
        return VelocityCredentials.isHiddenSessionAttribute(key) ? null
                : VelocityCredentials.forTemplates(getAttribute(key));
    }


    /**
     * <p>Searches for the named attribute in request, session (if valid), 
     * and application scope(s) in order and returns the value associated 
     * or null.</p>
     *
     * @since VelocityTools 1.1
     */
    public Object getAttribute(String key)
    {
        Object o = request.getAttribute(key);
        if (o == null)
        {
            if (session != null)
            {
                try
                {
                    o = session.getAttribute(key);
                }
                catch (IllegalStateException ise)
                {
                    // Handle invalidated session state
                    o = null;
                }
            }


        }
        return o;
    }


    /**
     * <p>Returns this context as template code gets it under {@code $context}: only the
     * {@link Context} methods, working on this context, so that template code can put and get
     * values or pass it to {@code $render.eval} but cannot reach the full request, response or
     * engine through {@link #getRequest()} and the other {@link ViewContext} methods.</p>
     *
     * @return the context for template code
     */
    public Context templateContext()
    {
        return new TemplateContext(this);
    }


    /**
     * The {@link Context} methods of a {@link ChainedContext}, and nothing else.
     */
    private static final class TemplateContext implements Context
    {
        private final ChainedContext context;

        private TemplateContext(final ChainedContext context)
        {
            this.context = context;
        }

        @Override
        public Object put(final String key, final Object value)
        {
            return context.put(key, value);
        }

        @Override
        public Object get(final String key)
        {
            return context.get(key);
        }

        @Override
        public boolean containsKey(final Object key)
        {
            return context.containsKey(key);
        }

        @Override
        public Object[] getKeys()
        {
            return context.getKeys();
        }

        @Override
        public Object remove(final Object key)
        {
            return context.remove(key);
        }
    }


    /**
     * <p>Returns the current servlet request.</p>
     */
    public HttpServletRequest getRequest()
    {
        return request;
    }

    /**
     * <p>Returns the current servlet response.</p>
     */
    public HttpServletResponse getResponse()
    {
        return response;
    }

    /**
     * <p>Returns the servlet context.</p>
     */
    public ServletContext getServletContext()
    {
        return null;
    }

    /**
     * <p>Returns a reference to the Velocity context (this object).</p>
     */
    public Context getVelocityContext()
    {
        return this;
    }

    /**
     * <p>Returns a reference to the VelocityEngine.</p>
     */
    public VelocityEngine getVelocityEngine()
    {
        return velocity;
    }

}
