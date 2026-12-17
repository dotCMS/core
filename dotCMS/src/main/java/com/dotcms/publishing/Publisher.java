package com.dotcms.publishing;

import com.dotcms.enterprise.publishing.staticpublishing.LanguageFolder;
import com.dotcms.publisher.business.EndpointDetail;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.pusher.PushUtils;
import com.dotcms.system.event.local.type.pushpublish.EndpointFailureDetail;
import com.dotcms.system.event.local.type.pushpublish.FailureCategory;
import com.dotcms.publishing.output.BundleOutput;
import com.dotcms.publishing.output.DirectoryBundleOutput;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.structure.model.Structure;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.FileUtil;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.RegEX;
import com.dotmarketing.util.RegExMatch;
import com.google.common.collect.Lists;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.apache.commons.collections.map.CompositeMap;

public abstract class Publisher implements IPublisher {

	protected PublisherConfig config;

	// The tar.gz archive this publisher wrote while processing the bundle, if any
	private File compressedBundle;

    protected static final String BUNDLE_ID = "BundleId";
    protected static final String ENDPOINT_NAME = "EndpointName";
	protected static final String LIVE_FOLDER = File.separator + "live";
    protected static final String CURRENT_HOST = "currentHost";
    protected static final String CURRENT_LANGUAGE = "currentLanguage";
    protected static final String HOST_ID                                  = "hostId";
    protected static final String HOST_NAME                                = "hostname";
    protected static final String LANGUAGE_ISO                             = "languageIso";
    protected static final String LANGUAGE_ID                              = "languageId";
    protected static final String LANGUAGE_COUNTRY                         = "languageCountry";
    protected static final String DATE                                     = "date";
    protected static final String DATE_FORMAT_DEFAULT                      = "yyyyMMdd-HHmmss";
    protected static final String DOT_STATIC_DATE = "dot-static-date";

    protected static final int GROUPS_SIZE = 3;

	/**
	 * This method gets called before any publisher processes
	 * the config
	 */
	public PublisherConfig init(PublisherConfig config)throws DotPublishingException {

		this.config = config;

		return config;
	}

	abstract public PublisherConfig process(PublishStatus status) throws DotPublishingException ;


	@Override
    public boolean shouldForcePush(String hostId, long languageId) {
    	return false;
    }


	protected void processDirectory(Folder folder) {

	}


	protected void processStructure(Structure struct) {

	}
	// returns true if an asset/path should be included (DENY, ALLOW)
	protected boolean includeAsset(String path) {
		return true;



	}

	// gets a fake request object with language and user set
	protected HttpServletRequest constructRequest() {

		return null;

	}

	// gets a fake response object
	protected HttpServletResponse constructResponse() {
		return null;
	}


	protected boolean bundleContains(String file){
		return false;
	}




	public Host getHostFromFilePath(File file) throws DotPublishingException{

		try{
			if(!file.getAbsolutePath().contains(config.getId())){
				throw new DotPublishingException("no bundle file found");
			}

			String fileSeparator = File.separator.equals("\\")?"\\\\":File.separator;
            List<String> path = Arrays.asList( file.getAbsolutePath().split( fileSeparator ) );

            String host = path.get(path.indexOf(config.getName())+2);

			return APILocator.getHostAPI().resolveHostName(host, APILocator.getUserAPI().getSystemUser(), true);
		}
		catch(Exception e){
			throw new DotPublishingException("error getting host:" + e.getMessage());
		}

	}

    protected TreeSet<LanguageFolder> getLanguageFolders(File hostFolder)
            throws DotPublishingException {
        final TreeSet<LanguageFolder> languagesFolders = new TreeSet<>();

        final File[] bundleLanguagesFolders = hostFolder.listFiles(FileUtil.getOnlyFolderFileFilter());

        for (final File bundleLanguagesFolder : bundleLanguagesFolders) {
            languagesFolders.add(new LanguageFolder(bundleLanguagesFolder,
                    getLanguageFromFilePath(bundleLanguagesFolder)));
        }
        return languagesFolders;
    }

	private Language getLanguageFromFilePath(File file) throws DotPublishingException{
		try{
			if(!file.getAbsolutePath().contains(config.getId())){
				throw new DotPublishingException("no bundle file found");
			}

			String fileSeparator = File.separator.equals("\\")?"\\\\":File.separator;
			List<String> path = Arrays.asList( file.getAbsolutePath().split( fileSeparator ) );

			String language = path.get(path.indexOf(config.getName())+3);

			return APILocator.getLanguageAPI().getLanguage(language);
		}
		catch(Exception e){
			throw new DotPublishingException("Error getting Language:" + e.getMessage());
		}
	}

	public String getUriFromFilePath(File file) throws DotPublishingException{

		try{

			if(!file.getAbsolutePath().contains(config.getId())){
				throw new DotPublishingException("no bundle file found");
			}

			String fileSeparator = File.separator.equals("\\")?"\\\\":File.separator;
            List<String> path = Arrays.asList( file.getAbsolutePath().split( fileSeparator ) );
            path = path.subList(path.indexOf(config.getName())+4, path.size());
			StringBuilder bob = new StringBuilder();
			for(String x:path){
				bob.append("/" + x);
			}
			return bob.toString();

		}
		catch(Exception e){
			throw new DotPublishingException("error getting uri:" + e.getMessage());
		}

	}
	public String getUrlFromFilePath(File file) throws DotPublishingException{

		return getHostFromFilePath(file).getHostname()  + getUriFromFilePath(file);

	}

    /**
     * This method verifies if a given file should be process it in order to be add it to a site search index or not.
     *
     * <p>When the config carries a start date (an incremental run), files last modified before it
     * are skipped. The comparison is done at one-second precision: bundlers stamp a file with the
     * asset's version timestamp truncated to the whole second, while the start date is the previous
     * run's fire time and keeps its milliseconds, so comparing exact milliseconds would skip an
     * asset changed in the same second as the previous run, after it fired, in every later run.
     * Reprocessing a file stamped earlier in that same second is harmless.</p>
     *
     * @param assetFile the bundle file to check
     * @return {@code true} if the file must be processed
     * @throws IOException
     * @throws DotPublishingException
     */
    protected boolean shouldProcess ( File assetFile ) throws IOException, DotPublishingException {

        if ( assetFile.isDirectory() ) {
            return false;
        } else if ( config.getStartDate() != null && assetFile.lastModified() < startOfSecond( config.getStartDate().getTime() ) ) {
            return false;
        } else if (!doesPathContainLanguageId(assetFile)) {
            return false;
        }

        String filePath = getUriFromFilePath( assetFile );

        filePath = filePath.replace( File.pathSeparatorChar, '/' );
        if ( config.getIncludePatterns() != null && !config.getIncludePatterns().isEmpty() ) {
            for ( String x : config.getIncludePatterns() ) {
                boolean startsWith = x.startsWith( "*" );
                boolean endsWith = x.endsWith( "*" );
                x = x.replace( "*", "" );

                if ( endsWith && filePath.startsWith( x ) ) {
                    return true;
                } else if ( startsWith && filePath.indexOf( x ) >= 0 ) {
                    return true;
                }
            }
            return false;
        }
        if ( config.getExcludePatterns() != null && !config.getExcludePatterns().isEmpty() ) {
            for ( String x : config.getExcludePatterns() ) {
                boolean startsWith = x.startsWith( "*" );
                boolean endsWith = x.endsWith( "*" );
                x = x.replace( "*", "" );

                if ( endsWith && filePath.indexOf( x ) == 0 ) {
                    return false;
                } else if ( startsWith && filePath.contains( x + "." ) ) {
                    return false;
                }

            }
        }

        return true;
    }

    /**
     * Truncates the given epoch milliseconds to the start of its second.
     *
     * @param epochMillis a time in epoch milliseconds
     * @return the same time with the milliseconds dropped
     */
    private static long startOfSecond(final long epochMillis) {
        return epochMillis - Math.floorMod(epochMillis, 1000L);
    }

    private boolean doesPathContainLanguageId(File assetFile) {
        return assetFile.getPath().contains(
                File.separatorChar + Long.toString(config.getLanguage()) + File.separatorChar);
    }

    public Set<String> getProtocols(){
    	return new HashSet<>();
	}

	public PublisherConfig setUpConfig(PublisherConfig config){
		return config;
	}

    /**
     * Compress the bundle root (set up in the config) into a tar.gz file. It will run only if
     * STATIC_PUBLISHING_GENERATE_TAR_GZ property is True. False by default. The archive written is
     * remembered, see {@link #getCompressedBundle()}.
     *
     * @throws IOException the bundle could not be compressed
     */
    protected void compressBundleIfNeeded() throws IOException {
        if (Config.getBooleanProperty("STATIC_PUBLISHING_GENERATE_TAR_GZ", false)) {
            final File bundleToCompress = BundlerUtil.getBundleRoot(config.getName(), false);
            final ArrayList<File> list = Lists.newArrayList(bundleToCompress);
            final File bundle = new File(
                    bundleToCompress + File.separator
                    + ".." + File.separator
                    + config.getId() + ".tar.gz");

            // Compressing the bundle.
            PushUtils.compressFiles(list, bundle, bundleToCompress.getAbsolutePath());
            recordCompressedBundle(bundle);
        }
    }

    /**
     * Remembers the tar.gz archive this publisher wrote while processing the bundle.
     *
     * @param archive the archive that was written
     */
    protected void recordCompressedBundle(final File archive) {
        this.compressedBundle = archive;
    }

    /**
     * Returns the tar.gz archive this publisher wrote while processing the bundle, if any. The
     * static and S3 publishers write {@code <bundleId>.tar.gz} when
     * {@code STATIC_PUBLISHING_GENERATE_TAR_GZ} is on, the same file the push publisher sends to
     * its receivers, so a later publisher of the same run must not take it for its own bundle.
     *
     * @return the archive written, or empty when this publisher wrote none
     */
    public Optional<File> getCompressedBundle() {
        return Optional.ofNullable(compressedBundle);
    }

    /**
     * Reads the configuration properties from the specified static end-point.
     *
     * @param endpoint
     *            - The static {@link PublishingEndPoint}.
     * @return The {@link Properties} object containing the configuration
     *         parameters of the static end-point.
     * @throws DotDataException
     *             An error occurred when retrieving the end-point's properties
     *             or connecting to it.
     */
    protected Properties getEndPointProperties(final PublishingEndPoint endpoint)
            throws DotDataException {
        final String authToken = PublicEncryptionFactory
                .decryptString(endpoint.getAuthKey().toString());

        final Properties props = new Properties();
        try {
            props.load( new StringReader( authToken ) );
        } catch (IOException e) {
            throw new DotDataException(
                    "Can't read properties from Endpoint: " + endpoint.getAddress(), e);
        }

        return props;
    }

    /**
     * Get the context map for the bucket name interpolating
     * @param config {@link PublisherConfig}
     * @return Map
     */
    protected Map<String, Object> getContextMap(final String bucketProp,
            final PublisherConfig config) {

        final Map<String, Object> configMap;

        final Host host = (Host) config.get(CURRENT_HOST);
        final String languageId = (String)config.get(CURRENT_LANGUAGE);
        final Language language = APILocator.getLanguageAPI().getLanguage(languageId);

        if (null != host) {
            configMap  = new HashMap<>();
            configMap.put(HOST_ID,          host.getIdentifier());
            configMap.put(HOST_NAME,        host.getHostname());
            configMap.put(LANGUAGE_ISO,     language.toString());
            configMap.put(LANGUAGE_ID,      language.getId());
            configMap.put(LANGUAGE_COUNTRY, language.getCountry());

            // Timestamp variables: https://github.com/dotCMS/core/issues/10465
            final Date bucketDate = (Date) config.get(DOT_STATIC_DATE);
            if (bucketDate != null) {
                final SimpleDateFormat defaultDateFormat = new SimpleDateFormat(DATE_FORMAT_DEFAULT);
                configMap.put(DATE, defaultDateFormat.format(bucketDate));

                if (bucketProp != null) {
                    final List<RegExMatch> regExMatches = RegEX.find(bucketProp, "(\\{("+DATE+"-([^\\}]+))\\})");
                    for(final RegExMatch regExMatch : regExMatches) {
                        if (regExMatch.getMatch() != null
                                && regExMatch.getGroups().size() == GROUPS_SIZE) {

                            final String customDateVariableName = regExMatch.getGroups().get(1)
                                    .getMatch();
                            final String customDateFormatString = regExMatch.getGroups().get(2)
                                    .getMatch();

                            try {
                                final SimpleDateFormat customDateFormat = new SimpleDateFormat(
                                        customDateFormatString);

                                configMap.put(customDateVariableName,
                                        customDateFormat.format(bucketDate));
                            } catch (IllegalArgumentException e) {
                                Logger.debug(this.getClass(), e, () -> "Could not parse date-pattern '"
                                        + customDateVariableName + "' in bucketId (" + e
                                        .getMessage() + ")");
                            }
                        }
                    }
                }
            }

            return new CompositeMap(config, configMap);
        }

        return config;
    } // getContextMap.

    public BundleOutput createBundleOutput() throws IOException {
        return new DirectoryBundleOutput(config);
    }

    /**
     * Builds a per-endpoint failure detail for static push-publishing events.
     * {@code httpStatusCode} is always {@code null} for static publishers (no HTTP call is made).
     */
    protected EndpointFailureDetail buildStaticFailureDetail(
            final Environment environment,
            final PublishingEndPoint endpoint,
            final EndpointDetail detail,
            final FailureCategory category,
            final Throwable throwable) {
        final PublishAuditStatus.Status auditStatus =
                PublishAuditStatus.getStatusObjectByCode(detail.getStatus());
        return EndpointFailureDetail.builder()
                .endpointId(endpoint.getId())
                .endpointName(endpoint.getServerName() != null ? endpoint.getServerName().toString() : null)
                .address(endpoint.getAddress())
                .environmentId(environment.getId())
                .environmentName(environment.getName())
                .failureCategory(category)
                .auditStatus(auditStatus)
                .httpStatusCode(null)
                .message(detail.getInfo())
                .exceptionClass(throwable != null ? throwable.getClass().getName() : null)
                .build();
    }
}
