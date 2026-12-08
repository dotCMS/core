package com.dotcms.rendering.velocity.viewtools;

import com.dotcms.rendering.velocity.util.TemplateEditableObject;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.VelocityUtil;
import com.dotmarketing.util.WebKeys;

import java.io.StringWriter;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.velocity.Template;
import org.apache.velocity.app.VelocityEngine;
import org.apache.velocity.context.Context;
import org.apache.velocity.exception.ParseErrorException;
import org.apache.velocity.exception.ResourceNotFoundException;
import org.apache.velocity.tools.view.context.ViewContext;
import org.apache.velocity.tools.view.tools.ViewTool;

/**
 * @author Jason Tesser
 * @since 1.6.5
 *
 */
public class VelocityWebUtil implements ViewTool {


    private Context ctx;


    // private HttpServletRequest request;
    public void init(Object obj) {
        ViewContext context = (ViewContext) obj;
        this.ctx = context.getVelocityContext();


    }

    /**
     * Merges a Velocity resource, such as a field's value that a content item's generated template reads, and returns
     * the text. A resource built from a stored object cannot change any content, site, container or template object,
     * nor a workflow's state, even inside a workflow action's editing scope; a file such as a {@code .vtl} keeps the
     * caller's scope (see {@link TemplateEditableObject#openForResource(String)}).
     *
     * @param templatePath the resource's path
     * @return the merged text; outside edit mode, what was merged before a parse error
     * @throws ResourceNotFoundException if there is no resource at the path
     * @throws ParseErrorException in edit mode, if the resource is not valid Velocity
     * @throws Exception if the merge fails
     */
    public String mergeTemplate(String templatePath) throws ResourceNotFoundException, ParseErrorException, Exception {

        VelocityEngine ve = VelocityUtil.getEngine();
        Template template = null;
        StringWriter sw = new StringWriter();


        final String threadName = Thread.currentThread().getName();
        try {
            Thread.currentThread().setName(threadName + " >" + templatePath);
            // Opened before loading too: a stored object's loader may evaluate its Velocity, such as a page's
            // template body
            try (TemplateEditableObject ignored = TemplateEditableObject.openForResource(templatePath)) {
                template = ve.getTemplate(templatePath);
                template.merge(ctx, sw);
            }
            return sw.toString();
        } catch (ParseErrorException e) {
            if (null != ctx) {

                /*
                 * In Edit mode we are allow to fail and be noisy, but on Preview and Live mode we
                 * just want to continue with the render of the page.
                 */
                PageMode mode = (PageMode) ctx.get(WebKeys.PAGE_MODE_SESSION);

                if (null == mode || mode != PageMode.EDIT_MODE) {
                    Logger.error(this.getClass(), "Error parsing elements", e);
                    return sw.toString();
                }
            }

            throw e;
        } finally {
            Thread.currentThread().setName(threadName);
        }


    }


    /**
     * Merges a Velocity resource straight into the response. As with {@link #mergeTemplate(String)}, a resource built
     * from a stored object cannot change any content, site, container or template object, nor a workflow's state.
     *
     * @param templatePath the resource's path
     * @param response the response to write the merged text to
     * @throws ResourceNotFoundException if there is no resource at the path
     * @throws ParseErrorException if the resource is not valid Velocity
     * @throws Exception if the merge fails
     */
    public void mergeTemplate(String templatePath, HttpServletResponse response)
            throws ResourceNotFoundException, ParseErrorException, Exception {
        VelocityEngine ve = VelocityUtil.getEngine();
        Template template = null;
        final String threadName = Thread.currentThread().getName();
        try {
            Thread.currentThread().setName(threadName + " >" + templatePath);


            try (TemplateEditableObject ignored = TemplateEditableObject.openForResource(templatePath)) {
                template = ve.getTemplate(templatePath);
                template.merge(ctx, response.getWriter());
            }
        } finally {
            Thread.currentThread().setName(threadName);
        }
    }



    /**
     * Tells whether a Velocity resource exists, by loading it. Loading a stored object's resource runs with nothing
     * editable, since its loader may evaluate the object's Velocity, such as a page's template body.
     *
     * @param templatePath the resource's path
     * @return {@code false} if there is no resource at the path
     */
    public boolean doesVelocityResourceExist(String templatePath) {
        VelocityEngine ve = VelocityUtil.getEngine();
        try (TemplateEditableObject ignored = TemplateEditableObject.openForResource(templatePath)) {
            ve.getTemplate(templatePath);
        } catch (ResourceNotFoundException e) {
            return false;
        } catch (Exception e) {
            Logger.debug(VelocityWebUtil.class, e.getMessage(), e);
        }
        return true;
    }

    public boolean isVelocityFile(String path) {
        if (!UtilMethods.isSet(path)) {
            return false;
        }
        path = path.toLowerCase();
        return (path.endsWith(".vtl") || path.endsWith(".vm") || path.endsWith(".html") || path.endsWith(".htm"));
    }
}
