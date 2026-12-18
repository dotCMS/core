package org.apache.felix.framework;

import com.dotcms.api.system.event.Payload;
import com.dotcms.api.system.event.SystemEventType;
import com.dotcms.api.system.event.message.MessageSeverity;
import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.api.system.event.message.builder.SystemMessageBuilder;
import com.dotcms.concurrent.Debouncer;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotcms.concurrent.lock.ClusterLockManager;
import com.dotcms.dotpubsub.DotPubSubEvent;
import com.dotcms.dotpubsub.DotPubSubProvider;
import com.dotcms.dotpubsub.DotPubSubProviderLocator;
import com.dotcms.rest.ErrorEntity;
import com.dotcms.util.ReturnableDelegate;
import com.dotcms.util.VoidDelegate;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.osgi.HostActivator;
import com.dotmarketing.portlets.workflows.business.WorkflowAPIOsgiService;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.DateUtil;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.ResourceCollectorUtil;
import com.dotmarketing.util.StringUtils;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.WebKeys;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.util.FileUtil;
import com.liferay.util.MathUtil;
import io.vavr.Tuple;
import io.vavr.Tuple2;
import io.vavr.control.Try;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.io.filefilter.SuffixFileFilter;
import org.apache.felix.framework.util.FelixConstants;
import org.apache.felix.framework.util.manifestparser.ManifestParser;
import org.apache.felix.framework.util.manifestparser.ParsedHeaderClause;
import org.apache.felix.main.AutoProcessor;
import org.apache.felix.main.Main;
import org.apache.velocity.tools.view.PrimitiveToolboxManager;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.Version;
import org.osgi.framework.launch.Framework;

import javax.servlet.ServletException;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

/**
 * Created by Jonathan Gamba
 * Date: 9/17/12
 */
public class OSGIUtil {

    // by default the upload folder checker is 10 seconds
    private static final int OSGI_CHECK_UPLOAD_FOLDER_FREQUENCY_DEFAULT_VAL = 10;
    private static final String OSGI_EXTRA_CONFIG_FILE_PATH_KEY = "OSGI_EXTRA_CONFIG_FILE_PATH_KEY";
    private static final String OSGI_RESTART_LOCK_KEY = "osgi_restart_lock";
    private static final String OSGI_CHECK_UPLOAD_FOLDER_FREQUENCY = "OSGI_CHECK_UPLOAD_FOLDER_FREQUENCY";
    private static final String WEB_INF_FOLDER = "/WEB-INF";
    private static final String DOT_CDN_BUNDLE = "com.dotcms.dotCDN";
    private static final String FELIX_BASE_DIR = "felix.base.dir";
    private static final String FELIX_UPLOAD_DIR = "felix.upload.dir";
    private static final String FELIX_FILEINSTALL_DIR = "felix.fileinstall.dir";
    private static final String FELIX_UNDEPLOYED_DIR = "felix.undeployed.dir";
    private static final String FELIX_LOG_LEVEL = "felix.log.level";
    private static final String FELIX_FRAMEWORK_STORAGE = org.osgi.framework.Constants.FRAMEWORK_STORAGE;
    private static final String AUTO_DEPLOY_DIR_PROPERTY =  AutoProcessor.AUTO_DEPLOY_DIR_PROPERTY;
    private static final String PROPERTY_OSGI_PACKAGES_EXTRA = "org.osgi.framework.system.packages.extra";
    // PUBSUB
    private static final String TOPIC_NAME = OsgiRestartTopic.OSGI_RESTART_TOPIC;
    /**
     * Felix directory list
     */
    private static final String[] FELIX_DIRECTORIES = new String[] {
            FELIX_BASE_DIR,
            FELIX_UPLOAD_DIR,
            FELIX_FILEINSTALL_DIR,
            FELIX_UNDEPLOYED_DIR,
            AUTO_DEPLOY_DIR_PROPERTY,
            FELIX_FRAMEWORK_STORAGE
    };

    private static class OSGIUtilHolder {
        private static final OSGIUtil instance = new OSGIUtil();
    }

    public static OSGIUtil getInstance() {
        return OSGIUtilHolder.instance;
    }

    private final Debouncer debouncer = new Debouncer();
    // PUBSUB
    private final DotPubSubProvider pubsub;
    //// When the strategy to discover jars on the upload folder is not by folder watcher (watchers do not work on docker)
    /// we have a job that runs every 10 seconds (it is configurable) and checks if there is any jars in the upload folder
    /// if they are; runs a process to reload (copy the jars to load folder and so on)
    /// Does not make sense to spend the I/O every 10 seconds reading the folder, so these counters helps to balance
    // hits to that folder. So as soon as the job starts the first read will be in 10 seconds, the next will be in 20 seconds, 30 sec, 40 sec
    // etc, until 100 seconds; here will be reset to 10 seconds again. It helps to balance a bit the I/O time.
    // if some of the reads to the upload folder founds a jar, the counts are reset to the initial values again and the cycle begins one more time.
    private final AtomicInteger uploadFolderReadsCount = new AtomicInteger(0);
    private final AtomicInteger currentJobRestartIterationsCount = new AtomicInteger(0);
    // Indicates the job were already started, so next restart of the OSGI framework won't create a new one job.
    private final AtomicBoolean isStartedOsgiRestartSchedule = new AtomicBoolean(false);
    private final long delay = Config.getLongProperty("OSGI_UPLOAD_DEBOUNCE_DELAY_MILLIS", 5000);
    private Framework felixFramework;
    private String felixExtraPackagesFile;
    private WorkflowAPIOsgiService workflowOsgiService;

    // Snapshot of the packages the running framework was actually started with (system.packages.extra).
    private volatile Set<String> liveExportedPackages = new LinkedHashSet<>();

    //List of jar prefixes of the jars to be included in the osgi-extra.conf file
    public final List<String> portletIDsStopped = Collections.synchronizedList(new ArrayList<>());
    public final List<String> actionletsStopped = Collections.synchronizedList(new ArrayList<>());

    private OSGIUtil() {
        this.pubsub = DotPubSubProviderLocator.provider.get();
        final OsgiRestartTopic osgiRestartTopic = new OsgiRestartTopic();
        Logger.debug(this.getClass(), "Starting hook with PubSub on OSGI");

        this.pubsub.start();
        this.pubsub.subscribe(osgiRestartTopic);
    }

    public WorkflowAPIOsgiService getWorkflowOsgiService() {
        return workflowOsgiService;
    }

    public void setWorkflowOsgiService(final WorkflowAPIOsgiService workflowOsgiService) {
        this.workflowOsgiService = workflowOsgiService;
    }

    public List<String> getPortletIDsStopped() {
        return portletIDsStopped;
    }

    /**
     * Loads the default properties
     *
     * @return Properties
     */
    private Properties defaultProperties() {

        Properties felixProps = new Properties();
        final String felixDirectory = getFelixBaseDirFromConfig();

        Logger.info(this, () -> "Felix base dir: " + felixDirectory);

        final String felixAutoDeployDirectory = Config.getStringProperty(AUTO_DEPLOY_DIR_PROPERTY,  felixDirectory + File.separator + "bundle") ;
        final String felixUploadDirectory     = Config.getStringProperty(FELIX_UPLOAD_DIR, felixDirectory + File.separator + "upload") ;
        final String felixLoadDirectory =       Config.getStringProperty(FELIX_FILEINSTALL_DIR,     felixDirectory + File.separator + "load") ;
        final String felixUndeployDirectory =   Config.getStringProperty(FELIX_UNDEPLOYED_DIR,      felixDirectory + File.separator + "undeployed") ;
        final String felixCacheDirectory =      Config.getStringProperty(FELIX_FRAMEWORK_STORAGE,   felixDirectory + File.separator + "felix-cache") ;

        felixProps.put(FELIX_BASE_DIR, felixDirectory);
        felixProps.put(AUTO_DEPLOY_DIR_PROPERTY, felixAutoDeployDirectory);
        felixProps.put(FELIX_FRAMEWORK_STORAGE, felixCacheDirectory);
        felixProps.put(FELIX_UPLOAD_DIR, felixUploadDirectory);
        felixProps.put(FELIX_FILEINSTALL_DIR, felixLoadDirectory);
        felixProps.put(FELIX_UNDEPLOYED_DIR, felixUndeployDirectory);

        felixProps.put("felix.auto.deploy.action", "install,start");
        felixProps.put("felix.fileinstall.start.level", "1");
        felixProps.put("felix.fileinstall.log.level", "3");
        felixProps.put("org.osgi.framework.startlevel.beginning", "2");
        felixProps.put("org.osgi.framework.storage.clean", "onFirstInit");
        // felix.log.level: 1=ERROR, 2=WARNING, 3=INFO, 4=DEBUG.
        felixProps.put(FELIX_LOG_LEVEL, Config.getStringProperty(FELIX_LOG_LEVEL, "3"));
        felixProps.put("felix.fileinstall.disableNio2", "true");
        felixProps.put("gosh.args", "--noi");

        // Create host activator;
        HostActivator hostActivator = HostActivator.instance();
        felixProps.put(FelixConstants.SYSTEMBUNDLE_ACTIVATORS_PROP, List.of(hostActivator));

        return felixProps;
    }

    /**
     * Overrides the content of the <strong>osgi-extra.conf</strong> file
     *
     * @throws ServletException
     * @throws IOException
     */
    public void writeOsgiExtras (final String extraPackages, final boolean testDryRun)  {

        if(UtilMethods.isEmpty(extraPackages)) {
            return ;
        }

        final boolean reset = "RESET".equals(extraPackages);

        // Validate before locking: the dry-run is a pure validation with no side effects, so it stays
        // outside the cluster lock (keeps the lock hold short and preserves the OsgiException the REST
        // layer maps to a 400).
        if (!reset && Config.getBooleanProperty("OSGI_TEST_DRY_RUN", true) && testDryRun) {
            this.testDryRun(extraPackages);
        }

        // Serialize osgi-extra.conf mutations cluster-wide under the SAME lock the upload pipeline uses
        // (checkUploadFolder), so a manual edit / RESET on one node cannot clobber an in-progress upload
        // merge on another node (lost update). Keeping the shared file consistent with live state is
        // exactly what this fix is about — this closes the gap for the other writer of the file (#36434).
        final ClusterLockManager<String> lockManager =
                DotConcurrentFactory.getInstance().getClusterLockManager(OSGI_RESTART_LOCK_KEY);
        try {
            lockManager.tryClusterLock((VoidDelegate) () -> {
                if (reset) {
                    new File(OSGIUtil.getInstance().getOsgiExtraConfigPath()).delete();
                } else {
                    // Dry-run already performed above; do not repeat it inside the lock.
                    this.persistOsgiExtras(extraPackages, false);
                }
            });
        } catch (final Throwable t) {
            // Preserve the original unchecked exception type (e.g. DotRuntimeException) so the REST
            // layer maps it to the same response as before.
            if (t instanceof RuntimeException) {
                throw (RuntimeException) t;
            }
            throw new DotRuntimeException(getExceptionMessage(t), t);
        }

        //restart OSGI after delay (manual extra-packages edit path keeps the debounce)
        debouncer.debounce("restartOsgi", this::restartOsgi, delay, TimeUnit.MILLISECONDS);
    }

    /**
     * Validates (optional dry-run) and atomically writes the given packages to the
     * <strong>osgi-extra.conf</strong> file. Does NOT trigger a restart — callers decide how the
     * change is applied (the upload pipeline restarts asynchronously right after; the manual REST
     * edit path debounces).
     */
    private void persistOsgiExtras(final String extraPackages, final boolean testDryRun) {

        if (Config.getBooleanProperty("OSGI_TEST_DRY_RUN", true) && testDryRun) {
            this.testDryRun(extraPackages);
        }

        //Override the file with the values we just read
        final String osgiExtraFile = OSGIUtil.getInstance().getOsgiExtraConfigPath();
        final String osgiExtraFileTmp = osgiExtraFile + "_" + UUIDGenerator.shorty();

        try(BufferedWriter writer = new BufferedWriter( new FileWriter( osgiExtraFileTmp   ) )){
            writer.write( extraPackages );
            Logger.info( this, "OSGI Extra Packages Saved");
        }
        catch(Exception e) {
            Logger.error( OSGIUtil.class, e.getMessage(), e );
            throw new DotRuntimeException( e.getMessage(), e );
        }
        new File(osgiExtraFileTmp).renameTo(new File(osgiExtraFile));
    }

    public String getOsgiExtraConfigPath () {

        final Supplier<String> supplier = () -> APILocator.getFileAssetAPI().getRealAssetsRootPath()
                + File.separator + "server" + File.separator + "osgi" + File.separator +  "osgi-extra.conf";
        final String dirPath = Config.getStringProperty(OSGI_EXTRA_CONFIG_FILE_PATH_KEY, supplier.get());
        return Paths.get(dirPath).normalize().toString();
    }

    /**
     * Test if the Osgi Packages are ok to be overriden
     * @param osgiPackages
     */
    public void testDryRun (final String osgiPackages) {

        final List<ParsedHeaderClause> exportClauses = invokeParserStandardHeader(osgiPackages);
        for (final ParsedHeaderClause clause : exportClauses) {
            for (final String packageName : clause.m_paths) {
                validatePackageName(osgiPackages, packageName);
            }

            // Check for "version" and "specification-version" attributes
            // and verify they are the same if both are specified.
            final Object versionAttr = clause.m_attrs.get(Constants.VERSION_ATTRIBUTE);
            final Object packageSpecVersion = clause.m_attrs.get(Constants.PACKAGE_SPECIFICATION_VERSION);
            if ((versionAttr != null) && (packageSpecVersion != null)) {
                // Verify they are equal.
                if (!String.class.cast (versionAttr).trim().equals(String.class.cast(packageSpecVersion).trim())) {
                    throw new OsgiException(
                            "Both version and specification-version are specified, but they are not equal.");
                }
            }

            try {
                if (versionAttr != null) {
                    // check version format
                    Version.parseVersion(versionAttr.toString());
                }

                if (packageSpecVersion != null) {
                    // check version format
                    Version.parseVersion(packageSpecVersion.toString());
                }
            } catch (IllegalArgumentException e) {

                Logger.error(this, e.getMessage() + ".\nPackages: " + osgiPackages);
                throw new OsgiException(e.getMessage(), e);
            }
        }
    }

    private void validatePackageName(String osgiPackages, String packageName) {
        if (packageName.equals(".")) {

            Logger.error(this, "Exporing '.' is invalid.");
            throw new OsgiException("Exporing '.' is invalid.");
        }

        if (packageName.isEmpty()) {

            Logger.error(this, "Exported package names cannot be zero length.\nPackages: " + osgiPackages);
            throw new OsgiException(
                    "Exported package names cannot be zero length.");
        }
    }

    private  List<ParsedHeaderClause>  invokeParserStandardHeader (final String osgiPackages) {

        try {
            final Method method = ManifestParser.class.getDeclaredMethod("parseStandardHeader", String.class);
            method.setAccessible(true);
            return (List<ParsedHeaderClause>) method.invoke(null, osgiPackages);
        } catch (Exception e) {
            throw new OsgiException(
                    "Can not access the parseStandardHeader to run the dry run");
        }
    }

    /**
     * Retire the former dotCDN bundle before either installer can start it. Keep a rollback
     * copy outside the plugin manager's list of deployable JARs.
     *
     * @param properties resolved Felix paths for this node
     * @throws IOException if an identified plugin cannot be moved out of deployment
     */
    private void retireDotCdnPlugin(final Properties properties) throws IOException {
        final Path backup = Path.of(properties.getProperty(FELIX_UNDEPLOYED_DIR));
        for (final String key : List.of(FELIX_FILEINSTALL_DIR, FELIX_UPLOAD_DIR, AUTO_DEPLOY_DIR_PROPERTY)) {
            final File directory = new File(properties.getProperty(key));
            final File[] jars = directory.listFiles(file -> file.isFile()
                    && file.getName().toLowerCase(Locale.ROOT).endsWith(".jar"));
            if (jars == null) {
                continue;
            }

            for (final File file : jars) {
                if (!isDotCdnPlugin(file)) {
                    continue;
                }

                Path target = backup.resolve(file.getName() + ".disabled");
                if (Files.exists(target)) {
                    target = backup.resolve(UUIDGenerator.generateUuid() + ".jar.disabled");
                }
                try {
                    Files.move(file.toPath(), target);
                    Logger.info(this, "Moved legacy dotCDN plugin to " + target);
                } catch (final NoSuchFileException e) {
                    // A peer may have moved the same JAR on shared storage.
                    if (!Files.notExists(file.toPath())) {
                        throw e;
                    }
                }
            }
        }
    }

    /** Identify the bundle by its manifest, ignoring optional OSGi directives and the filename. */
    private boolean isDotCdnPlugin(final File file) {
        try (final JarFile jar = new JarFile(file)) {
            final var manifest = jar.getManifest();
            if (manifest == null) {
                return false;
            }

            final String name = manifest.getMainAttributes().getValue(Constants.BUNDLE_SYMBOLICNAME);
            return name != null && DOT_CDN_BUNDLE.equals(name.split(";", 2)[0].trim());
        } catch (final IOException e) {
            // Leave unreadable bundles to Felix's normal error handling.
            Logger.debug(this, () -> "Could not inspect OSGi bundle " + file);
            return false;
        }
    }

    /**
     * Initializes the framework OSGi using the servlet context
     *
     * @return Framework
     */
    public synchronized Framework initializeFramework() {

        if(felixFramework!=null) {
            return felixFramework;
        }

        long start = System.currentTimeMillis();

        // load all properties and set base directory
        final Properties felixProps = loadConfig();

        // fetch the 'felix.base.dir' property and check if exists. On the props file the prop needs to
        for (final String felixDirectory : FELIX_DIRECTORIES) {

            try {
                Files.createDirectories(new File(felixProps.getProperty(felixDirectory)).toPath());
                Logger.info(this.getClass(),
                        () -> "Building Directory:" + felixProps.getProperty(felixDirectory));
            } catch (IOException e) {
                Logger.error(this, "Error Building Directory:" +
                        felixProps.getProperty(felixDirectory) + ": " + e.getMessage(), e);
            }
        }

        felixExtraPackagesFile = this.getOsgiExtraConfigPath();

        // Verify the bundles are in the right place
        verifyBundles(felixProps);

        /*
        // The following is commented out since it is not affecting any OSGI functionality
        // Nevertheless the following code allows the system to include additional Felix and OSGI properties by using a
        // felix.system.properties key (could be a path)

        // Load system properties.
        Main.loadSystemProperties(); // will load any property by using the felix.system.properties value

        // Copy framework properties from the system properties.
        Main.copySystemProperties( propertiesToMap( configProps ) ); // will copy any system property to the config props
        */

        try {

            retireDotCdnPlugin(felixProps);
            final String fileUploadDirectory = felixProps.getProperty(FELIX_UPLOAD_DIR);
            // before init we check for newly uploaded bundles; this may update osgi-extra.conf,
            // so we read the extra packages AFTER the reload to start with the complete set
            // (avoids a boot-time package being written to the file but not exported).
            final boolean testDryRun = false; // we do not want to do test dry run when starting the osgi
            this.fireReload(new File(fileUploadDirectory), testDryRun);

            // Set all OSGI Packages (read after the reload) and set the extra packages property
            final String extraPackages = getExtraOSGIPackages();
            felixProps.setProperty(PROPERTY_OSGI_PACKAGES_EXTRA, extraPackages);
            // Snapshot what this node's framework is actually starting with, so the restart
            // decision is based on live state rather than the shared osgi-extra.conf file.
            this.liveExportedPackages = parseExportedPackages(extraPackages);

            // Create an instance and initialize the framework.
            FrameworkFactory factory = getFrameworkFactory();
            felixFramework = factory.newFramework(felixProps);
            felixFramework.init();

            // Use the system bundle context to process the auto-deploy
            // and auto-install/auto-start properties.
            AutoProcessor.process(felixProps, felixFramework.getBundleContext());

            // Start the framework.
            felixFramework.start();

            this.startWatchingUploadFolder(fileUploadDirectory);

            Logger.info(this, () -> "osgi felix framework started");
        } catch (Exception ex) {
            felixFramework = null;
            Logger.error(this, "Could not create framework: " + ex);
            throw new RuntimeException(ex);
        }

        System.setProperty(WebKeys.OSGI_ENABLED, Boolean.TRUE.toString());
        System.setProperty(WebKeys.DOTCMS_STARTUP_TIME_OSGI,
                String.valueOf(System.currentTimeMillis() - start));

        return felixFramework;
    }

    private void startWatchingUploadFolder(final String uploadFolder) {
        if(this.isStartedOsgiRestartSchedule.getAndSet(true)) {
            return;
        }

        Logger.debug(this, ()->
                "Using Schedule fixed job to discover changes on the OSGI upload folder: " + uploadFolder);
        // use a schedule thread with shad lock
        final ClusterLockManager<String> lockManager = DotConcurrentFactory.getInstance().getClusterLockManager(OSGI_RESTART_LOCK_KEY);
        final String serverId = APILocator.getServerAPI().readServerId();
        final long delay = Config.getLongProperty(OSGI_CHECK_UPLOAD_FOLDER_FREQUENCY, OSGI_CHECK_UPLOAD_FOLDER_FREQUENCY_DEFAULT_VAL); // check each 10 seconds
        final long initialDelay = MathUtil.sumAndModule(serverId.toCharArray(), delay);
        final File uploadFolderFile = new File(uploadFolder);
        Logger.debug(this, ()-> "Starting the schedule fix job, serverId: " + serverId
                + ", delay: " + delay + ", initialDelay: " + initialDelay);
        DotConcurrentFactory.getScheduledThreadPoolExecutor().scheduleWithFixedDelay(
                ()-> this.checkUploadFolder(uploadFolderFile, lockManager),
                initialDelay, delay, TimeUnit.SECONDS);
    }

    public void checkUploadFolder() {
        final ClusterLockManager<String> lockManager = DotConcurrentFactory.getInstance().getClusterLockManager(OSGI_RESTART_LOCK_KEY);
        checkUploadFolder(new File(OSGIUtil.getInstance().getFelixUploadPath()),lockManager);
    }

    public void processExports(final String jarFile) {
        if(!jarFile.equals(StringUtils.sanitizeFileName(jarFile))){
            throw new DotRuntimeException("Invalid bundle name: " + jarFile);
        }
        File jarfile = new File(getFelixDeployPath() + File.separator + jarFile); 
        File newJarfile = new File(getFelixUploadPath() + File.separator + jarFile);     
        
        if(!jarfile.exists() || newJarfile.exists()) {
            throw new DotRuntimeException("Bundle does not exist or is processing: " + jarFile);
        }
        
        jarfile.renameTo(newJarfile);
        
        final ClusterLockManager<String> lockManager = DotConcurrentFactory.getInstance().getClusterLockManager(OSGI_RESTART_LOCK_KEY);
        checkUploadFolder(new File(OSGIUtil.getInstance().getFelixUploadPath()),lockManager);
    }
    
    // this method is called by the schedule to see if jars has been added to the framework
    private void checkUploadFolder(final File uploadFolderFile, final ClusterLockManager<String> lockManager) {

        Logger.debug(this, ()-> "Calling the check upload folder job, uploadFolderFile: " +
                uploadFolderFile + ", currentJobRestartIterationsCount: " + this.currentJobRestartIterationsCount.intValue() +
                ", uploadFolderReadsCount: " + this.uploadFolderReadsCount.intValue());
        // we do not want to read every 10 seconds, so we read at 20, 30, 40, etc

            Logger.debug(this, ()-> "***** Checking the upload folder for jars");
            if (this.anyJarOnUploadFolder(uploadFolderFile)) {

                Logger.debug(this, ()-> "****** Has found jars on upload, folder, acquiring the lock and reloading the OSGI restart *****");

                // Capture the jar names now, before the reload moves them out of the upload folder, so
                // an async restart failure can be correlated back to the upload that triggered it.
                final String[] uploadedJars = uploadFolderFile.list(new SuffixFileFilter(".jar"));
                final String uploadedJarNames = UtilMethods.isSet(uploadedJars)
                        ? String.join(", ", uploadedJars) : "unknown";

                try {

                    Logger.debug(this, () -> "Trying to lock to start the reload");
                    final boolean testDryRun = true;
                    // Under the cluster lock: read plugin(s), (re)write exports, move jars to load,
                    // and decide whether THIS node must restart. The lock is held only for that
                    // decision + move; the restart is submitted off-thread after the lock is released.
                    // Bind to a typed local so the ReturnableDelegate<Boolean> overload of
                    // tryClusterLock is selected without an inline cast.
                    final ReturnableDelegate<Boolean> reloadTask =
                            () -> this.fireReload(uploadFolderFile, testDryRun);
                    final Boolean needsRestart = lockManager.tryClusterLock(reloadTask);
                    Logger.debug(this, () -> "File Reload Done");

                    if (Boolean.TRUE.equals(needsRestart)) {
                        Logger.info(this, () -> "Exported packages changed; scheduling cluster-wide OSGI restart");
                        // Restart off-thread so the caller (e.g. the upload POST) returns immediately.
                        DotConcurrentFactory.getInstance().getSingleSubmitter("OSGIRestart").submit(() -> {
                            // Push the "restarting" event BEFORE the (blocking) restart so the UI shows
                            // the spinner while it is happening. This intentionally differs from the
                            // synchronous restartOsgi() / _restart endpoint paths, which push after the
                            // restart returns: here the restart runs off-thread, so pushing after would
                            // only flip the UI to "restarting" once the work is already done. A restart
                            // FAILURE is not signalled as success — it is surfaced via
                            // OSGI_BUNDLES_UPLOAD_FAILED (pushBundleUploadError) in the catch below, which
                            // resets the UI state.
                            Try.run(() -> APILocator.getSystemEventsAPI()
                                    .push(SystemEventType.OSGI_FRAMEWORK_RESTART, new Payload()))
                                    .onFailure(ev -> Logger.error(OSGIUtil.this, ev.getMessage()));
                            try {
                                this.restartOsgiClusterWide();
                            } catch (final Exception re) {
                                // The POST has already returned 200, so surface the async failure to the
                                // admin (system event + error toast) in addition to logging full context.
                                // This also covers failure modes restartOsgiOnlyLocal does not handle
                                // itself (e.g. a pub/sub publish failure inside restartOsgiClusterWide).
                                // Log the full detail (jar names + exception) to the server log only...
                                Logger.error(this, "Cluster-wide OSGI restart failed after bundle upload ["
                                        + uploadedJarNames + "]: " + getExceptionMessage(re), re);
                                // ...but keep the broadcast generic: pushBundleUploadError notifies every
                                // logged-in backend user (GLOBAL visibility), so jar names and exception
                                // text must not be exposed there (#36434).
                                pushBundleUploadError("Cluster-wide OSGI restart failed after a bundle "
                                        + "upload. Check the dotCMS server logs for details.");
                            }
                        });
                    }
                } catch (Throwable e) {

                    Logger.error(this, "Error try to acquire the lock, uploadFolder: " + uploadFolderFile +
                            ", msg: " + e.getMessage(), e);
                    pushBundleUploadError(
                            "Failed to process OSGI bundles from upload folder: " + getExceptionMessage(e));
                }
            } else {

                Logger.debug(this, ()-> "No jars on upload folder");
                // if not jars we want to wait for the next read of the upload folder
            }
    }

    private boolean anyJarOnUploadFolder(final File uploadFolderFile) {

        Logger.debug(this, ()-> "Check if any jar in the upload folder");
        final String[] pathnames = uploadFolderFile.list(new SuffixFileFilter(".jar"));
        return UtilMethods.isSet(pathnames) && pathnames.length > 0;
    }

    private boolean fireReload(final File uploadFolderFile, final boolean testDryRun) {

        Logger.info(this, ()-> "Starting the osgi reload on folder: " + uploadFolderFile);

        APILocator.getLocalSystemEventsAPI().asyncNotify(
                new OSGIUploadBundleEvent(Instant.now(), uploadFolderFile));

        final String[] pathnames = uploadFolderFile.list(new SuffixFileFilter(".jar"));

        if (UtilMethods.isSet(pathnames)) {

            final Set<String> osgiUserPackages = new TreeSet<>();
            for (final String pathname : pathnames) {

                Logger.debug(this, () -> "OSGI - pathname: " + pathname);
                final File fileJar = new File(uploadFolderFile, pathname);
                Collection<String> packages = Collections.emptyList();
                if (fileJar.exists() && fileJar.canRead()) {

                    packages = ResourceCollectorUtil.getPackages(fileJar);
                }

                osgiUserPackages.addAll(packages);
            }

            return processOsgiPackages(uploadFolderFile, pathnames, osgiUserPackages, testDryRun);
        }

        return false;
    }

    private boolean processOsgiPackages(final File uploadFolderFile,
                                     final String[] pathnames,
                                     final Set<String> osgiUserPackages,
                                     final boolean testDryRun) {
        try {

            // Compare against what THIS node's framework actually exposes right now (captured at
            // startup), NOT the shared osgi-extra.conf file. On a cluster a peer may have already
            // written the package to the file; that must not stop this node from restarting.
            if (this.liveExportedPackages.containsAll(osgiUserPackages)) {
                this.moveNewBundlesToFelixLoadFolder(uploadFolderFile, pathnames);
                return false;
            }

            Logger.info(this, "There are a new changes into the exported packages");
            // Persist the union of the current file and the plugin packages so we never clobber a
            // concurrent peer's additions.
            final LinkedHashSet<String> exportedPackagesSet = this.getExportedPackagesAsSet();
            exportedPackagesSet.addAll(osgiUserPackages);
            this.writeExtraPackagesFiles(exportedPackagesSet, testDryRun);
            // Move the jars to the load folder while still holding the cluster lock, so the restart
            // decision returned to the caller cannot be raced away by another node emptying upload.
            //
            // KNOWN LIMITATION (deferred to Stage 2 — issue #36504): the jars land in the
            // fileinstall-watched `load` folder BEFORE the async restart (see checkUploadFolder)
            // has republished the new exports. Because `load` is shared across the cluster and
            // fileinstall polls it continuously, there is a brief window in which a still-stale
            // framework can auto-start a just-moved bundle before the new package is exported,
            // producing a TRANSIENT, self-healing "osgi.wiring.package=...(version>=0.0.0)" error
            // that clears on the pending restart. This window exists on BOTH this (origin) node and
            // remote nodes; it is NOT the persistent "Mode A" failure this change fixes. The full
            // remedy (node-local `load` + verify-exports-before-start / version-gated apply) is
            // intentionally deferred to Stage 2 (#36504).
            this.moveNewBundlesToFelixLoadFolder(uploadFolderFile, pathnames);
            return true;

        } catch (Exception e) {
            Logger.error(this, e.getMessage(), e);
            pushBundleUploadError("Failed to process OSGI bundle packages for ["
                    + String.join(", ", pathnames) + "]: " + getExceptionMessage(e));
            return false;
        }
    }

    LinkedHashSet<String> getExportedPackagesAsSet() {
        return parseExportedPackages(getExtraOSGIPackages());
    }

    private static LinkedHashSet<String> parseExportedPackages(final String extraPackages) {
        return new LinkedHashSet<>(
                StringUtils.splitOnCommasWithQuotes(extraPackages).stream()
                        .map(org.apache.commons.lang3.StringUtils::normalizeSpace)
                        .collect(Collectors.toSet()));
    }

    // Debounced restart entry used by the manual extra-packages edit / RESET path. Moves any pending
    // upload jars to load (there may be none for a manual edit) and then restarts unconditionally
    private void restartOsgi() {
        Logger.info(this, ()-> "Restarting OSGI");
        final File uploadPath    = new File(this.getFelixUploadPath());
        final String[] pathnames = uploadPath.list(new SuffixFileFilter(".jar"));

        if (UtilMethods.isSet(pathnames)) {
            this.moveNewBundlesToFelixLoadFolder(uploadPath, pathnames);
        }

        this.restartOsgiClusterWide();

        Try.run(()->APILocator.getSystemEventsAPI()
                .push(SystemEventType.OSGI_FRAMEWORK_RESTART,
                        new Payload(UtilMethods.isSet(pathnames) ? pathnames : new String[0])))
                .onFailure(e -> Logger.error(OSGIUtil.this, e.getMessage()));
    }

    /**
     * Restart the current instance and notify the rest of the nodes in the cluster that restart is needed
     */
    public void restartOsgiClusterWide() {
        Logger.info(this, ()-> "Restarting OSGI Cluster Wide");
        this.restartOsgiOnlyLocal();
        Logger.debug(this, ()-> "Sending a PubSub Osgi Restart event");

        final DotPubSubEvent event = new DotPubSubEvent.Builder ()
                .addPayload("sourceNode", APILocator.getServerAPI().readServerId())
                .withTopic(TOPIC_NAME)
                .withType(OsgiRestartTopic.EventType.OGSI_RESTART_REQUEST.name())
                .build();

        this.pubsub.publish(event);
    }

    /**
     * Do the restart only for the current node (locally)
     */
    public void restartOsgiOnlyLocal() {

        Logger.info(this, ()-> "Restarting OSGI Locally");

        //Remove Portlets in the list
        this.portletIDsStopped.forEach(APILocator.getPortletAPI()::deletePortlet);
        Logger.info(this, "Portlets Removed: " + this.portletIDsStopped);

        //Remove Actionlets in the list
        if (null != this.workflowOsgiService) {
            this.actionletsStopped.forEach(this.workflowOsgiService::removeActionlet);
            Logger.info(this, "Actionlets Removed: " + this.actionletsStopped);
        }

        //Cleanup lists
        this.portletIDsStopped.clear();
        this.actionletsStopped.clear();

        try {
            this.stopFramework();
            this.initializeFramework();
        } catch (final RuntimeException e) {
            final String errorMsg = "Failed to restart OSGI framework: " + getExceptionMessage(e)
                    + ". Check the dotCMS server logs for the full stack trace and context.";
            Logger.error(this, errorMsg, e);
            Try.run(() -> SystemMessageEventUtil.getInstance().pushSimpleErrorEvent(
                    new ErrorEntity("osgi-framework-restart-failed", errorMsg)))
                    .onFailure(ex -> Logger.error(this, ex.getMessage()));
            throw e;
        }
    }

    /**
     * Move this bundles from the upload folder to the deploy folder.
     * @param pathnames String array of bundle file names.
     */
    public void moveNewBundlesToFelixLoadFolder(final String[] pathnames) {

        this.moveNewBundlesToFelixLoadFolder(new File(this.getFelixUploadPath()), pathnames);
    }

    private void moveNewBundlesToFelixLoadFolder(final File uploadFolderFile, final String[] pathnames) {

        final File deployDirectory   = new File(this.getFelixDeployPath());
        try {

            if (deployDirectory.exists() && deployDirectory.canWrite()) {

                for (final String pathname : pathnames) {

                    moveBundle(uploadFolderFile, pathnames, deployDirectory, pathname);
                }

                sendOSGIBundlesLoadedMessage(pathnames);
            } else {

                Logger.error(this, "The OSGI deploy directory: " + this.getFelixDeployPath()
                        + " does not exist or is not writable");
            }
        } catch (IOException e) {

            Logger.error(this, e.getMessage(), e);
            pushBundleUploadError("Failed to move OSGI bundle to deploy folder ["
                    + String.join(", ", pathnames) + "]: " + getExceptionMessage(e));
        }
    }

    private void moveBundle(final File uploadFolderFile,
                            final String[] pathnames,
                            final File deployDirectory,
                            final String pathname) throws IOException {

        final File bundle      = new File(uploadFolderFile, pathname);
        final File bundleDestination = new File(deployDirectory, bundle.getName());
        if (ResourceCollectorUtil.isFragmentJar(bundle)) { // now we delete the bundle if it is a fragment since we already have the exported packages covered

            Files.delete(bundle.toPath());
            Logger.debug(this, () -> "Deleted the fragment bundle: " + bundle);
            return;
        }

        Logger.debug(this, () -> "Moving the bundle: " + bundle + " to " + deployDirectory);

        move(pathnames, deployDirectory, bundle, bundleDestination);
    }

    private void move(final String[] pathnames,
                      final File deployDirectory,
                      final File bundle,
                      final File bundleDestination) throws IOException {

        if (FileUtil.move(bundle, bundleDestination)) {

            Try.run(()->APILocator.getSystemEventsAPI()
                    .push(SystemEventType.OSGI_BUNDLES_LOADED, new Payload(pathnames)))
                    .onFailure(e -> Logger.error(OSGIUtil.this, e.getMessage()));

            Logger.debug(this, () -> "Moved the bundle: " + bundle + " to " + deployDirectory);
        } else {
            final String errorMsg = "Could not move the bundle: " + bundle + " to " + deployDirectory;
            Logger.error(this, errorMsg);
            pushBundleUploadError(errorMsg);
        }
    }

    private static void sendOSGIBundlesLoadedMessage(final String[] pathnamesIn) {

        final Tuple2<Boolean, String []> result = containsFragments(pathnamesIn);
        if (result._1()) {

            final String successMessage  =  "The packages in the fragment have been added to the exported packages list.";
            SystemMessageEventUtil.getInstance().pushMessage("OSGI_BUNDLES_LOADED",new SystemMessageBuilder().setMessage(successMessage)
                    .setLife(DateUtil.FIVE_SECOND_MILLIS)
                    .setSeverity(MessageSeverity.SUCCESS).create(), null);
        }

        final String[] pathnames = result._2();
        final String messageKey      = pathnames.length > 1? "new-osgi-plugins-installed":"new-osgi-plugin-installed";
        final String successMessage  = Try.of(()->LanguageUtil.get(APILocator.getCompanyAPI()
                .getDefaultCompany().getLocale(), messageKey)).getOrElse(()-> "New OSGi Plugin(s) have been installed");
        SystemMessageEventUtil.getInstance().pushMessage("OSGI_BUNDLES_LOADED",new SystemMessageBuilder().setMessage(successMessage)
                .setLife(DateUtil.FIVE_SECOND_MILLIS)
                .setSeverity(MessageSeverity.SUCCESS).create(), null);
    }


    /**
     * Pushes an {@link SystemEventType#OSGI_FRAMEWORK_RESTART} system event to notify
     * all connected users that the OSGI framework has been restarted.
     * Called from the REST restart endpoint so other users refresh their bundle table.
     */
    public void sendFrameworkRestartNotification() {

        Try.run(() -> APILocator.getSystemEventsAPI()
                .push(SystemEventType.OSGI_FRAMEWORK_RESTART, new Payload()))
                .onFailure(e -> Logger.error(OSGIUtil.this, e.getMessage()));
    }

    /**
     * Pushes an {@link SystemEventType#OSGI_BUNDLES_LOADED} system event and a success toast
     * to notify users that bundles have been deployed. Used by the deploy REST endpoint
     * to provide notification parity with the upload pipeline.
     *
     * @param jarNames the jar file names that were deployed
     */
    public void sendBundleDeployedNotification(final String[] jarNames) {

        // System event — frontend subscribes to OSGI_BUNDLES_LOADED to refresh the bundle table
        Try.run(() -> APILocator.getSystemEventsAPI()
                .push(SystemEventType.OSGI_BUNDLES_LOADED, new Payload(jarNames)))
                .onFailure(e -> Logger.error(OSGIUtil.this, e.getMessage()));

        // Success toast (MESSAGE event) — user sees confirmation notification
        Try.run(() -> sendOSGIBundlesLoadedMessage(jarNames))
                .onFailure(e -> Logger.error(OSGIUtil.this, e.getMessage()));
    }

    /**
     * Pushes both an {@link SystemEventType#OSGI_BUNDLES_UPLOAD_FAILED} system event and
     * an error toast to notify admin users of a bundle processing failure.
     *
     * @param message the error message describing the failure
     */
    private void pushBundleUploadError(final String message) {

        Try.run(() -> APILocator.getSystemEventsAPI()
                .push(SystemEventType.OSGI_BUNDLES_UPLOAD_FAILED, new Payload(message)))
                .onFailure(e -> Logger.error(OSGIUtil.this, e.getMessage()));

        Try.run(() -> SystemMessageEventUtil.getInstance().pushSimpleErrorEvent(
                new ErrorEntity("osgi-bundle-upload-failed", message)))
                .onFailure(e -> Logger.error(OSGIUtil.this, e.getMessage()));
    }

    private static String getExceptionMessage(final Throwable e) {
        return UtilMethods.isSet(e.getMessage()) ? e.getMessage() : e.getClass().getSimpleName();
    }

    private static Tuple2<Boolean, String[]> containsFragments(final String[] pathnamesIn) {

        boolean hasFragments = false;
        final List<String> pathnames = new ArrayList<>();
        for (final String pathname : pathnamesIn) {

            if (pathname.contains("fragment")) {
                hasFragments = true;
            } else {
                pathnames.add(pathname);
            }
        }

        return Tuple.of(hasFragments, pathnames.toArray(new String []{}));
    }

    /**
     * Stops the OSGi framework
     */
    public void stopFramework() {

        try {


            if (null != felixFramework) {

                BundleContext bundleContext = HostActivator.instance().getBundleContext();
                final BundleContext frameworkBundleContext = felixFramework.getBundleContext();

                if (null != bundleContext && null != frameworkBundleContext) {
                    //Unregistering ToolBox services
                    final ServiceReference toolBoxService = frameworkBundleContext
                            .getServiceReference(PrimitiveToolboxManager.class.getName());
                    if (toolBoxService != null) {
                        bundleContext.ungetService(toolBoxService);
                    }

                    //Unregistering Workflow services
                    final ServiceReference workflowService = frameworkBundleContext
                            .getServiceReference(WorkflowAPIOsgiService.class.getName());
                    if (workflowService != null) {
                        bundleContext.ungetService(workflowService);
                    }
                } else {
                    Logger.warn(this,
                            () -> "Unable to unregistering services while stopping felix");
                }
            }
        } catch (Exception e) {
            Logger.warn(this, "Error unregistering services while stopping felix", e);
        }

        try {
            if (null != felixFramework) {
                // Stop felix
                felixFramework.stop();
                // Wait for framework to stop to exit the VM.
                felixFramework.waitForStop(0);
            }
        } catch (Exception e) {
            Logger.warn(this, "Error while stopping felix!", e);
        }finally {
            felixFramework=null;
        }
    }

    public Boolean isInitialized() {
        return null != felixFramework;
    }

    /**
     * Gets the OSGi framework factory
     *
     * @return FrameworkFactory
     * @throws Exception Any Exception
     */
    private static FrameworkFactory getFrameworkFactory() throws Exception {
        URL url = Main.class.getClassLoader().getResource("META-INF/services/org.osgi.framework.launch.FrameworkFactory");
        if ( url != null ) {
            BufferedReader br = new BufferedReader(new InputStreamReader(url.openStream()));
            try {
                for (String s = br.readLine(); s != null; s = br.readLine()) {
                    s = s.trim();
                    // Try to load first non-empty, non-commented line.
                    if ((s.length() > 0) && (s.charAt( 0 ) != '#')) {
                        Logger.info(OSGIUtil.class, "Loading Factory " + s);
                        return (FrameworkFactory) Class.forName(s).getDeclaredConstructor().newInstance();
                    }
                }
            } finally {
                if (br != null) br.close();
            }
        }

        throw new Exception("Could not find framework factory.");
    }

    /**
     * Loads all the OSGI configured properties
     *
     * @return Properties
     */
    private Properties loadConfig() {
        Properties properties = defaultProperties();
        Iterator<String> it = Config.getKeys();
        while (it.hasNext()) {
            final String key = it.next();
            if(key==null) {
                continue;
            }
            if (key.startsWith("felix.")) {

                final String value = (UtilMethods.isSet(Config.getStringProperty(key, null))) ? Config.getStringProperty(key)
                                : null;
                String felixKey = key.substring(6);
                properties.put(felixKey, value);
                Logger.debug(OSGIUtil.class, () -> "Found property  " + felixKey + "=" + value);

            }
            if (key.startsWith("DOT_FELIX_FELIX")) {
                final String felixKey = key.replace("DOT_FELIX_FELIX", "FELIX").replace("_", ".").toLowerCase();
                String value = (UtilMethods.isSet(Config.getStringProperty(key, null))) ? Config.getStringProperty(key)
                                : null;
                properties.put(felixKey, value);
                Logger.debug(OSGIUtil.class, () -> "Found property  " + felixKey + "=" + value);
            }
            if (key.startsWith("DOT_FELIX_OSGI")) {
                final String felixKey = key.replace("DOT_FELIX_OSGI", "OSGI").replace("_", ".").toLowerCase();
                String value = (UtilMethods.isSet(Config.getStringProperty(key, null))) ? Config.getStringProperty(key)
                                : null;
                properties.put(felixKey, value);
                Logger.debug(OSGIUtil.class, () -> "Found property  " + felixKey + "=" + value);
            }

        }
        return properties;
    }

    /**
     * Returns the packages inside the <strong>osgi-extra.conf</strong> and the
     * osgi-extra-generate.conf files If neither of those files are there, it will generate the
     * osgi-extra-generate.conf based off the classpath for the OSGI configuration property
     * <strong>org.osgi.framework.system.packages.extra</strong>. <br/><br/> The property
     * <strong>org.osgi.framework.system.packages.extra</strong> is use to set the list of packages
     * the dotCMS context in going to expose to the OSGI context.
     *
     * @return String
     * @throws IOException Any IOException
     */
    public String getExtraOSGIPackages() {

        final File extraPackagesFile = new File(felixExtraPackagesFile);

        if (!extraPackagesFile.exists() || extraPackagesFile.length()<2) {
            extraPackagesFile.getParentFile().mkdirs();
            this.createNewExtraPackageFile (extraPackagesFile);
        }

        String packageString = readExtraPackagesFiles(extraPackagesFile).toString().replace("\n", "");
        
        // and merge with the one on the external directory
        Collection<String> packages= StringUtils.splitOnCommasWithQuotes(packageString);

        
        
        return packagesToOrderedString(packages);


    }

    private void createNewExtraPackageFile(final File extraPackagesFile)  {


        try (OutputStream out = Files.newOutputStream(extraPackagesFile.toPath());
                        InputStream in = OSGIUtil.class.getResourceAsStream("/osgi/osgi-extra.conf")) {

            org.apache.commons.io.IOUtils.copy(in, out);
        }catch(Exception e) {
            throw new DotRuntimeException(e);
        }
    }

    private String readExtraPackagesFiles(final File extraPackagesFile) {

        
        final StringWriter writer = new StringWriter();
        try (InputStream inputStream = Files.newInputStream(extraPackagesFile.toPath())) {
            writer.append(IOUtils.toString(inputStream));
        }catch(Exception e) {
            throw new DotRuntimeException(e);
        }

        return writer.toString();
    }

    private String packagesToOrderedString(final Collection<String> packages)  {

        //List<String> treeSet= new ArrayList<>(packages);
        TreeSet<String> treeSet= new TreeSet<>(packages);
        treeSet.removeIf(item -> item == null || "".equals(item.trim()));
        
        return String.join(",\n", treeSet);
        

    }

    private void writeExtraPackagesFiles(final Set<String> packages, final boolean testDryRun) {
        // Persist only; the upload pipeline (checkUploadFolder) submits the restart asynchronously.
        this.persistOsgiExtras(packagesToOrderedString(packages), testDryRun);
    }

    /**
     * Fetches the Felix Path based on the input param property value.
     * If property is not found, then the felix path will be set manually, specified by manual default path param.
     *
     * @param felixDirProperty  Property to be fetched from the bundle context.
     * @param manualDefaultPath Property to set manual path by default, in case the property is not found
     * @return String
     */
    private String getFelixPath(String felixDirProperty, String manualDefaultPath) {
        String felixPath = null;

        try {
            if (this.getConfig().containsKey(felixDirProperty)) {
                felixPath = (String) this.getConfig().get(felixDirProperty);
            }
        } catch (Exception ex) {
            Logger.error(this, String.format(
                    "Unable to find the felix '%s' folder path from OSGI bundle context. Trying to fetch it from Config.CONTEXT as real path from '/WEB-INF/felix/%s'",
                    manualDefaultPath, manualDefaultPath), ex);

            try {
                felixPath = Config.CONTEXT.getRealPath(WEB_INF_FOLDER) + File.separator + "felix"
                        + File.separator + manualDefaultPath;
            } catch (Exception ex2) {
                Logger.error(this, String.format(
                        "Unable to find the felix '%s' folder real path from Config.CONTEXT. Setting it manually to '/WEB-INF/felix/%s'",
                        manualDefaultPath, manualDefaultPath), ex2);
                felixPath = "/WEB-INF/felix/" + manualDefaultPath;
            }
        }

        if (felixPath == null) {
            Logger.error(this, String.format(
                    "Path '%s' was not successfully set. Setting it manually to '/WEB-INF/felix/%s'",
                    manualDefaultPath, manualDefaultPath));
            felixPath = "/WEB-INF/felix/" + manualDefaultPath;
        }
        new File(felixPath).mkdirs();


        return felixPath;
    }


    /**
     * Fetches the Felix Upload path
     *
     * @return String
     */
    public String getFelixUploadPath() {
        return getFelixPath(FELIX_UPLOAD_DIR, "upload");
    }
    /**
     * Fetches the Felix Deploy path
     *
     * @return String
     */
    public String getFelixDeployPath() {
        return getFelixPath(FELIX_FILEINSTALL_DIR, "load");
    }

    /**
     * Fetches the Felix Undeploy path
     *
     * @return String
     */
    public String getFelixUndeployPath() {
        return getFelixPath(FELIX_UNDEPLOYED_DIR, "undeployed");
    }

    /**
     * Verify the bundles are in the right place if the default path has been overwritten
     * If bundle path is different to the default one then move all bundles to the new directory and get rid of the default one
     *
     * @param props The properties
     */
    private void verifyBundles(Properties props) {
        String bundlePath = props.getProperty(AUTO_DEPLOY_DIR_PROPERTY);
        String baseDirectory = getBaseDirectory();

        String defaultFelixPath = baseDirectory + File.separator + "felix";
        String defaultBundlePath = defaultFelixPath + File.separator + "bundle";

        if (UtilMethods.isSet(bundlePath)) {
            if (!bundlePath.trim().equals(defaultBundlePath)) {
                File bundleDirectory = new File(bundlePath);
                File defaultBundleDirectory = new File(defaultBundlePath);

                if (defaultBundleDirectory.exists() && bundleDirectory.exists()) {
                    try {
                        // copy all bundles
                        FileUtils.copyDirectory(defaultBundleDirectory, bundleDirectory);

                        // delete felix default folder since we don't need it
                        File defaultFelixDirectory = new File(defaultFelixPath);
                        if (defaultFelixDirectory.exists()) {
                            FileUtils.deleteDirectory(defaultFelixDirectory);
                        }
                    } catch (IOException ioex) {
                        String errorMessage = String.format("There was a problem moving felix bundles from '%s' to '%s'", defaultBundlePath, bundlePath);
                        Logger.error(this, errorMessage);
                        throw new RuntimeException(errorMessage, ioex);
                    }
                }
            }
        }
    }

    /**
     * Gets the base directory, fetching it from the real path on the servlet context.
     * If not found, it tries to fetch it from configuration context.
     * If still not found, it fetches it from the 'felix.base.dir' property
     * If value is null an exception is thrown.
     *
     * @return String
     */
    public String getBaseDirectory() {

        String baseDirectory = null;

        if (this.isInitialized()) {
            if (this.getConfig().containsKey(FELIX_BASE_DIR)) {
                baseDirectory = (String) this.getConfig().get(FELIX_BASE_DIR);
            }
        }

        if (!UtilMethods.isSet(baseDirectory)) {
            baseDirectory = getFelixBaseDirFromConfig();
        }

        if (!UtilMethods.isSet(baseDirectory)) {
            String errorMessage = "Base directory for the Felix framework is not found. Value is null";
            Logger.error(this, errorMessage);

            throw new RuntimeException(errorMessage);
        }

        return baseDirectory;
    }

    private String getFelixBaseDirFromConfig() {

        String defaultBasePath = Config.CONTEXT.getRealPath(WEB_INF_FOLDER);
        

        return new File(Config
                .getStringProperty(FELIX_BASE_DIR,
                        defaultBasePath + File.separator + "felix"))
                .getAbsolutePath();
    }

    /**
     * Finds a bundle by bundle name
     *
     * @param bundleName Name of the bundle to search for
     */
    public Bundle findBundle(final String bundleName) {

        Bundle foundBundle = null;

        //Get the list of existing bundles
        Bundle[] bundles = this.getBundles();
        for (Bundle bundle : bundles) {
            if (bundleName.equalsIgnoreCase(bundle.getSymbolicName())) {
                foundBundle = bundle;
                break;
            }
        }

        return foundBundle;
    }

    /**
     * Returns an instance of a given service registered through OSGI
     *
     * @param serviceClass Registered service class
     * @param bundleName Bundle name of the Bundle where the service is registered
     * @return Instance of the requested service
     */
    public <T> T getService(final Class<T> serviceClass, final String bundleName) {

        Bundle foundBundle = findBundle(bundleName);
        if (null == foundBundle) {
            throw new IllegalStateException(
                    String.format("[%s] OSGI bundle NOT FOUND.", bundleName));
        }

        BundleContext bundleContext = foundBundle.getBundleContext();
        if (null == bundleContext) {
            throw new IllegalStateException(
                    String.format("OSGI bundle context NOT FOUND for bundle [%s]", bundleName));
        }

        //Getting the requested OSGI service reference
        ServiceReference serviceReference = bundleContext
                .getServiceReference(serviceClass.getName());
        if (null == serviceReference) {
            throw new IllegalStateException(String.format(
                    "[%s] Service Reference NOT FOUND.",
                    serviceClass.getName()));
        }

        T osgiBundleService;
        try {
            //Service reference instance exposed through OSGI
            osgiBundleService = (T) bundleContext.getService(serviceReference);
        } catch (Exception e) {
            throw new IllegalStateException(
                    String.format("Error reading [%s] Service.", serviceClass.getName()), e);
        }

        return osgiBundleService;
    }

    private Framework getFelixFramework() {
        return this.felixFramework;
    }

    public Map<String, Object> getConfig() {
        return ((Felix) getFelixFramework()).getConfig();
    }

    public Bundle[] getBundles() {
        return ((Felix) getFelixFramework()).getBundles();
    }

    public Bundle getBundle(long id) {
        return ((Felix) getFelixFramework()).getBundle(id);
    }

    public Bundle getBundle(String location) {
        return ((Felix) getFelixFramework()).getBundle(location);
    }

    public Bundle getBundle(Class clazz) {
        return ((Felix) getFelixFramework()).getBundle(clazz);
    }

    public Bundle getBundle() {
        return ((Felix) getFelixFramework()).getBundle();
    }

}
