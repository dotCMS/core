package com.dotcms.publishing;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.config.DotInitializer;
import com.dotcms.publisher.business.PublishAuditAPI;
import com.dotcms.publisher.business.PublishAuditHistory;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publishing.manifest.CSVManifestBuilder;
import com.dotcms.publishing.manifest.ManifestBuilder;
import com.dotcms.publishing.output.BundleOutput;
import com.dotcms.system.event.local.business.LocalSystemEventsAPI;
import com.dotcms.system.event.local.type.pushpublish.PushPublishEndEvent;
import com.dotcms.system.event.local.type.pushpublish.PushPublishStartEvent;
import com.dotcms.system.event.local.type.staticpublish.StaticPublishEndEvent;
import com.dotcms.system.event.local.type.staticpublish.StaticPublishStartEvent;
import com.dotcms.util.YamlUtil;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PushPublishLogger;
import com.dotmarketing.util.UtilMethods;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.model.User;
import io.vavr.Lazy;
import io.vavr.control.Try;
import org.apache.commons.io.FileUtils;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

import static com.dotcms.content.elasticsearch.constants.ESMappingConstants.MOD_DATE;

/**
 * Implementation class for the {@link PublisherAPI}.
 * <p>Every specific Bundle {@link Publisher} has its own specific list of data Bundlers -- {@link IBundler} -- which
 * determine what and how specific pieces of information are added to a given Bundle. A MANIFEST file is added to all
 * bundles in order to indicate why specific data was included or excluded in them.</p>
 *
 * @author Jason Tesser
 * @since Mar 23rd, 2012
 */
public class PublisherAPIImpl implements PublisherAPI, DotInitializer {

    private final PublishAuditAPI publishAuditAPI = PublishAuditAPI.getInstance();
    private final LocalSystemEventsAPI localSystemEventsAPI = APILocator.getLocalSystemEventsAPI();
    private List<FilterDescriptor> filterList = new CopyOnWriteArrayList<>();
    /** Path where the YAML files are stored */
    private final Lazy<Path> PUBLISHING_FILTERS_FOLDER = Lazy.of(() -> Path.of(APILocator.getFileAssetAPI().getRealAssetsRootPath(), "server" , "publishing-filters" ));
    /**
     * Serializes each CRUD method's write-the-file-then-reload-the-list sequence, so two
     * concurrent admin requests (e.g. a delete and a save) can't each list the directory and race
     * on which resulting {@link #filterList} assignment wins -- the loser's just-written change
     * would otherwise be silently absent from the in-memory cache until the next reload.
     */
    private final ReentrantLock filterCrudLock = new ReentrantLock();
    /**
     * Tracks, one filename per line, every shipped PP Filter (from {@code WEB-INF/publishing-filters})
     * this dotCMS instance has already synced into {@link #PUBLISHING_FILTERS_FOLDER} at least once.
     * Lets a filter shipped in a later release reach an upgraded environment without re-creating a
     * shipped filter a user deliberately deleted.
     */
    private static final String SHIPPED_FILTERS_MARKER = ".shipped-filters";

    @Override
    public PublishStatus publish ( PublisherConfig config) throws DotPublishingException {

        return publish( config, new PublishStatus() );
    }

    /**
     * Builds the bundle for each publisher of the given {@link PublisherConfig} and runs the
     * publisher over it. A publisher reuses a bundle that already exists only when this is a real
     * retry, meaning the bundle was attempted before this call started.
     *
     * @param config the bundle's configuration, including the publishers to run in order
     * @param status the status that collects the outputs and bundler results
     * @return the given {@link PublishStatus}, filled in
     * @throws DotPublishingException if a bundler or a publisher fails
     */
    @CloseDBIfOpened
    @Override
    public PublishStatus publish ( PublisherConfig config, PublishStatus status) throws DotPublishingException {

        PushPublishLogger.log( this.getClass(), "Started Publishing Task", config.getId() );

        //Triggering event listener when the publishing process starts
        localSystemEventsAPI.asyncNotify(new PushPublishStartEvent(config.getAssets()));
        localSystemEventsAPI.asyncNotify(new StaticPublishStartEvent(config.getAssets()));

        try {

            List<IBundler> confBundlers = new ArrayList<>();

            // Read once, before any publisher runs. Every publisher raises numTries in process(), so
            // reading it per publisher would make the second one look like a retry of the first
            // (issue #34434).
            final boolean isRealRetry = publishAuditAPI.isPublishRetry(config.getId());

            // Bundle locations built by an earlier publisher of this run. S3 and static share one
            // directory, so on a retry the second must still run its own bundlers there: the
            // directory has content only because the first one just built it (issue #34434)
            final Set<String> outputsBuiltInThisRun = new HashSet<>();

            // init publishers
            for ( Class<? extends IPublisher> c : config.getPublishers() ) {
                // Process config
                // Cast kept explicit: the loop needs Publisher's bundle-output hook, which is
                // not part of the IPublisher contract. Before the list was parameterized the
                // same assumption was made silently through a raw Class.
                Publisher publisher = (Publisher) c.getDeclaredConstructor().newInstance();
                config = publisher.init(config);

                if (config.isIncremental() && config.getEndDate() == null
                        && config.getStartDate() == null) {
                    // if its incremental and start/end dates aren't se we take it from latest bundle
                    if (BundlerUtil.bundleExists(config)) {
                        PublisherConfig pc = BundlerUtil.readBundleXml(config);
                        if (pc.getEndDate() != null) {
                            config.setStartDate(pc.getEndDate());
                            config.setEndDate(new Date());
                        } else {
                            config.setStartDate(null);
                            config.setEndDate(new Date());
                        }
                    } else {
                        config.setStartDate(null);
                        config.setEndDate(new Date());
                    }
                }

                try (BundleOutput output = publisher.createBundleOutput();
                        ManifestBuilder manifestBuilder = new CSVManifestBuilder()){

                    manifestBuilder.addMetadata(CSVManifestBuilder.BUNDLE_ID_METADATA_NAME,
                            config.getId());

                    if (UtilMethods.isSet(config.getOperation())) {
                        manifestBuilder.addMetadata(CSVManifestBuilder.OPERATION_METADATA_NAME,
                                config.getOperation().name());
                    }

                    final String outputLocation = bundleLocation(output.getFile());
                    if (!output.bundleFileExists() || !isRealRetry
                            || outputsBuiltInThisRun.contains(outputLocation)) {
                        outputsBuiltInThisRun.add(outputLocation);
                        output.create();
                        config.setManifestBuilder(manifestBuilder);
                        status.addOutput(output);

                        PublishAuditStatus currentStatus = publishAuditAPI
                                .getPublishAuditStatus(config.getId());
                        PublishAuditHistory currentStatusHistory = null;
                        if (currentStatus != null) {
                            currentStatusHistory = currentStatus.getStatusPojo();
                            if (currentStatusHistory != null) {
                                // The queue job sets the start before it reads the bundle's queue
                                // rows; a confirmed send removes only the rows dated up to it
                                currentStatusHistory.setBundleStart(
                                        config.getStartDate() != null && !config.isIncremental()
                                                ? config.getStartDate() : new Date());
                            }
                        }

                        for (Class<IBundler> clazz : publisher.getBundlers()) {
                            IBundler bundler = clazz.newInstance();
                            confBundlers.add(bundler);
                            bundler.setConfig(config);
                            bundler.setPublisher(publisher);
                            BundlerStatus bs = new BundlerStatus(bundler.getClass().getName());
                            status.addToBs(bs);
                            //Generate the bundler
                            Logger.debug(this, () -> "Start of Bundler: " + clazz.getSimpleName());
                            bundler.generate(output, bs);
                            Logger.debug(this, () -> "End of Bundler: " + clazz.getSimpleName());
                        }

                        if (currentStatusHistory != null) {
                            currentStatusHistory.setBundleEnd(new Date());
                            publishAuditAPI
                                    .updatePublishAuditStatus(config.getId(),
                                            PublishAuditStatus.Status.BUNDLING,
                                            currentStatusHistory);
                        }

                        if (config.getManifestFile().isPresent()) {
                            addManifestIntoBundleOutput(output, manifestBuilder,
                                    config.getManifestFile().get());
                        } else {
                            addBundleXMLIntoBundle(config, output);
                        }
                    } else {
                        Logger.info(this, "Retrying bundle: " + config.getId()
                                + ", we don't need to run bundlers again");
                    }
                }

                publisher.process(status);

                // Static and S3 can compress their bundle into <bundleId>.tar.gz, the same file push
                // sends to its receivers. Counting it as built in this run makes push build its own
                // archive on a retry instead of sending the static one (issue #34434)
                publisher.getCompressedBundle().ifPresent(
                        archive -> outputsBuiltInThisRun.add(bundleLocation(archive)));

                config.setBundlers(confBundlers);

                //Triggering event listener when the publishing process ends
                localSystemEventsAPI.asyncNotify(new PushPublishEndEvent(config.getAssets()));
                localSystemEventsAPI.asyncNotify(new StaticPublishEndEvent(config.getAssets()));

                PushPublishLogger.log(this.getClass(), "Completed Publishing Task", config.getId());
            }
        } catch (final Exception e) {
            final String errorMsg =
                    String.format("Error generating bundle ID '%s': %s", config.getId(), e.getMessage());
            Logger.error( PublisherAPIImpl.class, errorMsg, e );
            throw new DotPublishingException(errorMsg, e);
        }

        return status;
    }

    /**
     * Returns the absolute, normalized path of a bundle location, so two paths that name the same
     * file compare equal (the static archive is written through {@code <bundleId>-static/..}).
     *
     * @param location the bundle file or directory, may be null
     * @return the normalized path, or an empty string when there is no location
     */
    private static String bundleLocation(final File location) {
        return location == null ? "" : location.toPath().toAbsolutePath().normalize().toString();
    }

    private void addBundleXMLIntoBundle(final PublisherConfig config, final BundleOutput output) {
        if (config.isStatic()) {
            //If static we just want to save the things that we need,
            // at this point only the id, static and operation.
            final PublisherConfig pcClone = new PublisherConfig();
            pcClone.setId(config.getId());
            pcClone.setStatic(true);
            pcClone.setOperation(config.getOperation());

            BundlerUtil.writeBundleXML(pcClone, output);
        } else {
            BundlerUtil.writeBundleXML(config, output);
        }
    }

    private void addManifestIntoBundleOutput(final BundleOutput output,
            final ManifestBuilder manifestBuilder,
            final File manifestFile) {
        try {
            manifestBuilder.close();
            output.copyFile(manifestFile, File.separator + ManifestBuilder.MANIFEST_NAME);
        } catch (final IOException e) {
            Logger.error(PublisherAPIImpl.class, "Error trying to copy the manifest file: " +
                    e.getMessage());
        }
    }

    /**
     * Initializes the data structures containing the Push Publishing Filter Descriptors. This method will access the
     * location that Filter Descriptors live in, loads them and validates them so that they can be accessed by dotCMS
     * or any User with the appropriate permissions.
     */
    @Override
    public void init() {
        try {

            final File basePath = PUBLISHING_FILTERS_FOLDER.get().toFile();
            if (!basePath.exists()) {
                Logger.info(this, ()->"Push Publishing Filters directory does not exist. Creating it under: " + PUBLISHING_FILTERS_FOLDER.get());
                final boolean mkDirOk = basePath.mkdirs();
                if(!mkDirOk){
                    Logger.error(PublisherAPIImpl.class,String.format("Failure creating basePath dir [%s]", basePath));
                }
            }
            // Copy in any PP Filter shipped with dotCMS that this instance has not synced before --
            // covers both the first-ever startup and a filter added in a later release reaching an
            // environment that already has this directory. Startup-only: admin CRUD on a user
            // filter calls reloadFilterListQuietly() instead, since it can't have changed what
            // dotCMS ships, and re-running this on every save/delete would needlessly widen the
            // marker's read-compute-write race window.
            this.copyNewlyShippedFilters(basePath);

            this.reloadFilterList(basePath);
        } catch (final IOException e) {
            Logger.error(this, String.format("PP Filters could not be initialized: %s", e.getMessage()), e);
        }
    }

    /**
     * Re-reads every Filter Descriptor from {@code basePath} into {@link #filterList}, without
     * re-syncing shipped filters. Called after an admin adds, edits, or removes a Filter
     * Descriptor, and as part of {@link #init()} on startup.
     *
     * @param basePath The assets-backed directory Filter Descriptors are loaded from.
     * @throws IOException If the directory cannot be listed.
     */
    private void reloadFilterList(final File basePath) throws IOException {
        Logger.info(this, ()->"Push Publishing Filters Directory: " + PUBLISHING_FILTERS_FOLDER);
        // Read each YAML file under the directory (except our own marker file) and re-load the
        // Filter list
        try(
                final Stream<Path> list = Files.list(basePath.toPath())
                        .filter(path -> !SHIPPED_FILTERS_MARKER.equals(path.getFileName().toString()));){
            final List<FilterDescriptor> descriptors = this.loadFiltersFromFolder(list);
            Collections.sort(descriptors);
            this.filterList = descriptors;
        }
    }

    /**
     * Calls {@link #reloadFilterList(File)}, logging rather than propagating a failure -- matches
     * the error handling {@link #init()} has always applied to the same reload logic.
     */
    private void reloadFilterListQuietly() {
        try {
            this.reloadFilterList(PUBLISHING_FILTERS_FOLDER.get().toFile());
        } catch (final IOException e) {
            Logger.error(this, String.format("PP Filters could not be reloaded: %s", e.getMessage()), e);
        }
    }

    /**
     * Copies every PP Filter shipped with dotCMS (under {@code WEB-INF/publishing-filters}) into
     * {@code basePath} the first time it is seen, tracking already-seen shipped filenames in the
     * {@value #SHIPPED_FILTERS_MARKER} marker file. This means:
     * <ul>
     *     <li>A filter shipped for the first time (e.g. added in a later dotCMS release) is copied
     *     in even on an environment whose filters directory already existed before the upgrade.</li>
     *     <li>A shipped filter a user deliberately deleted <b>after</b> the marker first recorded
     *     it is not silently recreated.</li>
     *     <li>A shipped filter the user edited in place is never overwritten, since it already
     *     exists on disk.</li>
     * </ul>
     * <b>Known one-time limitation:</b> on the very first run on an environment that predates this
     * marker (no {@value #SHIPPED_FILTERS_MARKER} file yet), there is no record of which missing
     * filters were deleted on purpose versus simply never copied -- so a filter a user had
     * deliberately removed before upgrading to this version is copied back in exactly once. From
     * that point on, the marker exists and later deliberate deletions are respected. If the marker
     * exists but cannot be read (corrupted, permissions), this method fails closed and skips the
     * sync entirely for that startup rather than risk silently resurrecting a deliberate deletion;
     * it is retried on the next startup.
     *
     * @param basePath The assets-backed directory Filter Descriptors are loaded from.
     */
    @VisibleForTesting
    void copyNewlyShippedFilters(final File basePath) {
        final Path rootPath = basePath.toPath();
        final Path markerPath = rootPath.resolve(SHIPPED_FILTERS_MARKER);

        final Try<List<String>> markerRead = Try.of(() -> Files.readAllLines(markerPath));
        if (markerRead.isFailure() && Files.exists(markerPath)) {
            // Fail closed: a marker that exists but can't be read must not be treated the same as
            // "no marker yet" -- that would silently resurrect any shipped filter the user
            // deliberately deleted. Skip the whole sync; it's retried on the next startup.
            Logger.error(this, String.format(
                    "Could not read the shipped PP Filters marker '%s', skipping sync this startup: %s",
                    markerPath, markerRead.getCause().getMessage()), markerRead.getCause());
            return;
        }
        final Set<String> alreadyShipped = new HashSet<>(markerRead.getOrElse(Collections.emptyList()));

        final String systemFiltersPathString =
                Config.CONTEXT.getRealPath(File.separator + "WEB-INF" + File.separator + "publishing-filters" + File.separator);
        final File systemFilters = new File(systemFiltersPathString);
        try (
                final Stream<Path> list = Try.of(() -> Files.list(systemFilters.toPath())).getOrElse(Stream.of())
        ) {
            list.forEach(shippedFilter -> {
                final String fileName = shippedFilter.getFileName().toString();
                final Path target = rootPath.resolve(fileName);
                if (alreadyShipped.contains(fileName) || Files.exists(target)) {
                    // Nothing to copy -- either already synced before, or already on disk.
                    alreadyShipped.add(fileName);
                    return;
                }
                try {
                    Files.copy(shippedFilter, target);
                    Logger.info(this, () -> "Copied new shipped PP Filter: " + fileName);
                    alreadyShipped.add(fileName);
                } catch (final FileAlreadyExistsException e) {
                    // Benign race on clustered deployments sharing one assets volume: another
                    // node copied this filter between our existence check and this attempt. The
                    // file is there either way, so this is not an error.
                    Logger.debug(this, () -> "PP filter '" + fileName
                            + "' was copied by another node concurrently");
                    alreadyShipped.add(fileName);
                } catch (final IOException e) {
                    // Do NOT mark as shipped on failure, so a transient I/O error is retried on
                    // the next init() call instead of permanently stranding the filter.
                    Logger.error(this, String.format(
                            "An error occurred when copying PP filter '%s': %s", fileName, e.getMessage()), e);
                }
            });
        }

        Try.run(() -> Files.write(markerPath, alreadyShipped))
                .onFailure(e -> Logger.error(this, String.format(
                        "An error occurred when writing the shipped PP Filters marker '%s': %s",
                        markerPath, e.getMessage()), e));
    }

    @Override
    public void loadFilter(final Path path) {
        final FilterDescriptor filterDescriptor = this.createFilterFromFile(path);
        if (null != filterDescriptor) {
            APILocator.getPublisherAPI().addFilterDescriptor(filterDescriptor);
        }
    }

    @Override
    public void addFilterDescriptor(final FilterDescriptor filterDescriptor) {
        this.filterList.remove(filterDescriptor);
        this.filterList.add(filterDescriptor);
        Collections.sort(filterList);
    }

    @Override
    public List<FilterDescriptor> getFiltersDescriptorsByRole(final User user) throws DotDataException {
        List<FilterDescriptor> filters;
        if (user.isAdmin()) {
            return this.filterList;
        } else {
            final List<Role> roles = APILocator.getRoleAPI().loadRolesForUser(user.getUserId(), true);
            Logger.debug(this, () -> "User Roles: " + roles.toString());
            filters = new ArrayList<>();
            for (final FilterDescriptor filterDescriptorMap : this.filterList) {
                final String filterRoles = filterDescriptorMap.getRoles();
                Logger.debug(PublisherAPI.class, () -> "File: " + filterDescriptorMap.getKey() + ", Roles: " + filterRoles);
                for (final Role role : roles) {
                    if (UtilMethods.isSet(role.getRoleKey()) && filterRoles.contains(role.getRoleKey())) {
                        filters.add(filterDescriptorMap);
                    }
                }
            }
        }
        return filters;
    }

    @Override
    public boolean existsFilterDescriptor(final String filterKey) {
        return this.filterList.stream().anyMatch(filter -> filter.getKey().equalsIgnoreCase(filterKey));
    }

    @Override
    public FilterDescriptor getFilterDescriptorByKey(final String filterKey) {
        final FilterDescriptor defaultFilter = getDefaultFilter();
        return !UtilMethods.isSet(filterKey) ? defaultFilter :
                this.filterList.stream().filter(filter -> filterKey.equalsIgnoreCase(filter.getKey())).findFirst().orElse(defaultFilter);
    }

    /**
     * Builds the runtime filter for a bundle from the Push Publishing filter YAML the bundle was
     * created with. The relationship depth comes from {@code relationshipsDepth} when the filter
     * sets it, and otherwise from {@code relationshipsSecondLevel} (2 when true, 1 when false),
     * so filters written before {@code relationshipsDepth} existed behave exactly as before.
     *
     * @param bundleId The ID of the bundle being generated.
     * @return The {@link PublisherFilter} to apply while collecting the bundle's dependencies.
     * @throws DotDataException     If the bundle cannot be read.
     * @throws DotSecurityException If an exclude query cannot be run.
     */
    @SuppressWarnings("unchecked")
    @CloseDBIfOpened
    @Override
    public PublisherFilter createPublisherFilter(final String bundleId) throws DotDataException, DotSecurityException {

        final String filterKey = APILocator.getBundleAPI().getBundleById(bundleId).getFilterKey();
        final FilterDescriptor filterDescriptor = this.getFilterDescriptorByKey(filterKey);
        final Map<String, Object> filters = filterDescriptor.getFilters();
        final boolean relationshipsSecondLevel =
                (Boolean) filters.getOrDefault(FilterDescriptor.RELATIONSHIPS_SECOND_LEVEL_KEY, false);
        // An explicit relationshipsDepth wins; otherwise keep the depth implied by relationshipsSecondLevel
        final int relationshipsDepth = filters.containsKey(FilterDescriptor.RELATIONSHIPS_DEPTH_KEY)
                ? ((Number) filters.get(FilterDescriptor.RELATIONSHIPS_DEPTH_KEY)).intValue()
                : (relationshipsSecondLevel ? 2 : 1);
        final PublisherFilterImpl publisherFilter = new PublisherFilterImpl(filterKey,
                (Boolean) filters.getOrDefault(FilterDescriptor.DEPENDENCIES_KEY, true),
                (Boolean) filters.getOrDefault(FilterDescriptor.RELATIONSHIPS_KEY, true),
                relationshipsSecondLevel, relationshipsDepth);

        if(filterDescriptor.getFilters().containsKey(FilterDescriptor.EXCLUDE_CLASSES_KEY)){
            List.class.cast(filterDescriptor.getFilters().get(FilterDescriptor.EXCLUDE_CLASSES_KEY)).forEach(type -> publisherFilter.addTypeToExcludeClassesSet(type.toString()));
        }

        if(filterDescriptor.getFilters().containsKey(FilterDescriptor.EXCLUDE_DEPENDENCY_CLASSES_KEY)){
            List.class.cast(filterDescriptor.getFilters().get(FilterDescriptor.EXCLUDE_DEPENDENCY_CLASSES_KEY)).forEach(type -> publisherFilter.addTypeToExcludeDependencyClassesSet(type.toString()));
        }

        if(filterDescriptor.getFilters().containsKey(FilterDescriptor.EXCLUDE_QUERY_KEY)){
            final String query = filterDescriptor.getFilters().get(FilterDescriptor.EXCLUDE_QUERY_KEY).toString();
            APILocator.getContentletAPI().search(query, 0, 0, MOD_DATE, APILocator.systemUser(), false)
                    .forEach(contentlet -> publisherFilter.addContentletIdToExcludeQueryAssetIdSet(contentlet.getIdentifier()));
        }

        if(filterDescriptor.getFilters().containsKey(FilterDescriptor.EXCLUDE_DEPENDENCY_QUERY_KEY)){
            final String query = filterDescriptor.getFilters().get(FilterDescriptor.EXCLUDE_DEPENDENCY_QUERY_KEY).toString();
            APILocator.getContentletAPI().search(query, 0, 0, MOD_DATE, APILocator.systemUser(), false)
                    .forEach(contentlet -> publisherFilter.addContentletIdToExcludeDependencyQueryAssetIdSet(contentlet.getIdentifier()));
        }

        return publisherFilter;
    }

    @Override
    public void clearFilterDescriptorList() {
        this.filterList.clear();
    }

    @Override
    public boolean deleteFilterDescriptor(final String filterKey) {
        if (!this.existsFilterDescriptor(filterKey)) {
            Logger.warn(this, ()-> String.format("Filter '%s' does not exist", filterKey));
            return Boolean.FALSE;
        }
        final String parentFolder = PUBLISHING_FILTERS_FOLDER.get().toString();
        final File filterPathFile = Path.of(parentFolder, filterKey).toFile();
        filterCrudLock.lock();
        try {
            if (filterPathFile.getCanonicalPath().startsWith(parentFolder) &&  FileUtils.deleteQuietly(filterPathFile)) {
                this.reloadFilterListQuietly();
                return Boolean.TRUE;
            }
        }catch (IOException e){
            Logger.error(PublisherAPIImpl.class, String.format("Exception trying to get canonical path from file [%s]",filterPathFile), e);
        } finally {
            filterCrudLock.unlock();
        }
        return Boolean.FALSE;
    }

    @Override
    public void upsertFilterDescriptor(FilterDescriptor filterDescriptor) {
        final File filterPathFile = Path.of(PUBLISHING_FILTERS_FOLDER.get().toString(), filterDescriptor.getKey()).toFile();
        filterCrudLock.lock();
        try {
            YamlUtil.write(filterPathFile, filterDescriptor);
            this.reloadFilterListQuietly();
        } finally {
            filterCrudLock.unlock();
        }
    }

    @Override
    public void saveFilterDescriptors(final List<File> filterFiles) {
        filterCrudLock.lock();
        try {
            for (final File file : filterFiles) {
                final File filterPathFile = Path.of(PUBLISHING_FILTERS_FOLDER.get().toString(), file.getName()).toFile();
                try {
                    FileUtils.copyFile(file, filterPathFile);
                } catch (final IOException e) {
                    Logger.warn(this, String.format("An error occurred when saving Filter Descriptor '%s': %s",
                            filterPathFile.getAbsolutePath(), e.getMessage()));
                }
            }
            this.reloadFilterListQuietly();
        } finally {
            filterCrudLock.unlock();
        }
    }

    /**
     * Returns the default Filter Descriptor. If there isn't any, returns {@code null}.
     *
     * @return The default Filter Descriptor.
     */
    private FilterDescriptor getDefaultFilter(){
        return this.filterList.stream().filter(FilterDescriptor::isDefaultFilter).findFirst().orElse(null);
    }

    /**
     * Loads the Push Publishing Filter Descriptors living in the specified folder. Keep in mind that such files must
     * be YAML files.
     *
     * @param list The folder containing the Filters, represented as a {@link Stream<Path>} object.
     *
     * @return The list of {@link FilterDescriptor} objects in the specified folder.
     */
    private List<FilterDescriptor> loadFiltersFromFolder(final Stream<Path> list) {
        final List<FilterDescriptor> descriptors = new CopyOnWriteArrayList<>();
        list.forEach(path -> {
            final FilterDescriptor filterDescriptor = this.createFilterFromFile(path);
            if (null != filterDescriptor) {
                descriptors.add(filterDescriptor);
            }
        });
        return descriptors;
    }

    /**
     * Creates a Filter Descriptor object based on the specified file. This method performs two tasks:
     * <ol>
     *     <li>A {@link FilterDescriptor} object is created based on data from the specified YAML file.</li>
     *     <li>The filter information is validated and the respective errors are reported, if any.</li>
     * </ol>
     *
     * @param path The Descriptor Filter -- the YAML file -- as a {@link Path}.
     *
     * @return If the Descriptor Filter data is valid, an instance of ht e{@link FilterDescriptor} is returned.
     * Otherwise, a {@code null} is returned.
     */
    private FilterDescriptor createFilterFromFile(final Path path) {
        final String fileName = path.getFileName().toString();
        Logger.debug(this, () -> "Loading Push Publish Filter: " + fileName);
        try {
            final FilterDescriptor filterDescriptor = YamlUtil.parse(path, FilterDescriptor.class);
            filterDescriptor.setKey(fileName);
            Logger.debug(this, () -> filterDescriptor.toString());
            filterDescriptor.validate();
            return filterDescriptor;
        } catch (final Exception e) {
            Logger.warnAndDebug(this.getClass(), String.format("PP Filter '%s' could not be loaded: %s", path,
                    e.getMessage()), e);
            return null;
        }
    }

}