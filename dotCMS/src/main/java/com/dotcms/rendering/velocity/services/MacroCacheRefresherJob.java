package com.dotcms.rendering.velocity.services;

import com.dotcms.rendering.velocity.util.TemplateEditableObject;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.fileassets.business.FileAsset;
import com.dotmarketing.portlets.fileassets.business.FileEvent;
import com.dotmarketing.portlets.fileassets.business.FileListener;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.VelocityUtil;
import com.liferay.util.SystemProperties;
import io.vavr.control.Try;
import org.apache.commons.io.IOUtils;
import org.apache.velocity.Template;
import org.apache.velocity.runtime.RuntimeConstants;
import org.apache.velocity.runtime.RuntimeServices;
import org.apache.velocity.runtime.RuntimeSingleton;
import org.apache.velocity.runtime.parser.ParseException;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.List;

/**
 * This job is in charge of refreshing the macro caches, following these strategies:
 *
 * 1) read the macro in the system.properties
 * 2) find (content search) and read any file whose name is dot_velocity_macros.vtl and read those in
 * @author jsanca
 */
public class MacroCacheRefresherJob implements Runnable, FileListener {

    private static final int VELOCITY_MACRO_CACHE_REFRESH_QUERY_CONTENTLETS_LIMIT = Config.getIntProperty("VELOCITY_MACRO_CACHE_REFRESH_QUERY_CONTENTLETS_LIMIT",100000);
    private final static String VELOCITY_MACRO_CACHE_REFRESH_QUERY = Config.getStringProperty("VELOCITY_MACRO_CACHE_REFRESH_QUERY",
            "+contentType:fileAsset  +conHost:%1$s +live:true +fileasset.filename:dot_velocity_macros.vtl");

    @Override
    public void run() {

        Logger.debug(this, "Refreshing system macros");
        refreshSystemMacros();

        Logger.debug(this, "Refreshing dot_velocity_macros.vtl macros");
        refreshDotVelocityMacros();
    }

    /**
     * Refresh the cache of the system macros
     */
    public void refreshSystemMacros() {

        final String [] systemVelocityMacros = Config.getStringArrayProperty(RuntimeConstants.VM_LIBRARY,
                SystemProperties.getArray(RuntimeConstants.VM_LIBRARY));

        if (UtilMethods.isSet(systemVelocityMacros)) {

            final RuntimeServices runtimeServices = RuntimeSingleton.getRuntimeServices();

            for (final String systemVelocityMacro : systemVelocityMacros) {

                Logger.debug(this, ()-> "Refreshing the macro cache: " + systemVelocityMacro);
                runtimeServices.getTemplate(systemVelocityMacro);
            }
        }
    } // refreshSystemMacros.

    /**
     * Refresh all user macros contained in files called: dot_velocity_macros.vtl
     */
    public void refreshDotVelocityMacros() {

        final List<Host> hostList = Try.of(()->APILocator.getHostAPI().findAllFromCache(
                APILocator.systemUser(), false)).getOrNull();
        if (UtilMethods.isSet(hostList)) {

            for (final Host site: hostList) {

                final String query =  String.format(VELOCITY_MACRO_CACHE_REFRESH_QUERY,
                        site.getIdentifier());

                Logger.debug(this.getClass().getName(), ()-> "Query: " + query);

                final List<Contentlet> contentletToProcess = Try.of(() -> APILocator.getContentletAPI().search(
                        query, VELOCITY_MACRO_CACHE_REFRESH_QUERY_CONTENTLETS_LIMIT, 0, null, APILocator.systemUser(), false)).getOrElse(Collections.emptyList());

                for (final Contentlet contentlet: contentletToProcess) {

                    final FileAsset fileAsset = APILocator.getFileAssetAPI().fromContentlet(contentlet);
                    this.refreshFileAsset(fileAsset);
                }
            }
        }
    } // refreshDotVelocityMacros.

    /**
     * Loads the macros a {@code dot_velocity_macros.vtl} file defines. Its macros are global and keep the caller's
     * scope when they run, as before read-only templates existed: the file is loaded as a template under its own name
     * (see {@link TemplateEditableObject#defineMacrosFrom(String)}), and only its own text is treated that way. A string
     * the file evaluates when it runs, with {@code #evaluate} for example, is decided as any evaluated string is.
     * A file that is not valid Velocity is logged with its name and skipped, so the libraries read after it still
     * load.
     *
     * @param fileAsset the {@link FileAsset} holding the macros
     */
    public void refreshFileAsset (final FileAsset fileAsset) {

        try (InputStream in = fileAsset.getInputStream()) {

            final String velocityCode = IOUtils.toString(in, Charset.defaultCharset());
            final RuntimeServices runtime = VelocityUtil.getEngine().getRuntimeServices();
            final Template library = new Template();
            library.setName(fileAsset.getFileName());
            // A template built by hand reads what it parses or includes as ISO-8859-1 unless told otherwise.
            library.setEncoding(runtime.getString(RuntimeConstants.INPUT_ENCODING, RuntimeConstants.ENCODING_DEFAULT));
            library.setData(runtime.parse(new StringReader(velocityCode), fileAsset.getFileName()));
            library.initDocument();
            library.merge(VelocityUtil.getBasicContext(), new StringWriter());
        } catch (ParseException | RuntimeException e) {

            Logger.error(this, "Could not load the macros in " + fileAsset.getFileName() + " ("
                    + fileAsset.getIdentifier() + "): " + e.getMessage(), e);
        } catch (IOException e) {

            final String msg = "On rendering the macro file asset: " + fileAsset.getIdentifier() + ", msg: " + e.getMessage();
            Logger.error(this,  msg);
            Logger.debug(this, msg, e);
        }
    }

    /**
     * When a dot_velocity_macros.vtl is being modified, refresh the macro inside
     * @param fileEvent {@link FileEvent}
     */
    @Override
    public void fileModify(final FileEvent fileEvent) {
        this.refreshFileAsset(fileEvent.getFileAsset());
    }
}
