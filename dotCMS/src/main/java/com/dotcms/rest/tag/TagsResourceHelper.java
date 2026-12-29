package com.dotcms.rest.tag;

import com.google.common.annotations.VisibleForTesting;
import com.dotcms.exception.ExceptionUtil;
import com.dotcms.rest.ErrorEntity;
import com.dotcms.rest.TagResource;
import com.dotcms.rest.api.MultiPartUtils;
import com.dotcms.rest.api.v2.tags.TagValidationHelper;
import com.dotcms.rest.exception.BadRequestException;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.tag.business.GenericTagException;
import com.dotmarketing.tag.business.TagAPI;
import com.dotmarketing.tag.model.Tag;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.UUIDUtil;
import com.dotmarketing.util.json.JSONException;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import io.vavr.control.Try;
import org.glassfish.jersey.media.multipart.FormDataMultiPart;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.StreamingOutput;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;

/**
 * Provides common-use or utility methods for the {@link com.dotcms.rest.api.v2.tags.TagResource}
 * class and the deprecated {@link TagResource} class.
 *
 * @author Fabrizzio Araya
 * @since Apr 25th, 2022
 */
public class TagsResourceHelper {

    /**
     * Container for tag import results including statistics and errors.
     */
    public static class TagImportResult {
        public final int totalRows;
        public final int successCount;
        public final int duplicateCount;
        public final List<ErrorEntity> errors;

        public TagImportResult(int totalRows, int successCount, int duplicateCount, List<ErrorEntity> errors) {
            this.totalRows = totalRows;
            this.successCount = successCount;
            this.duplicateCount = duplicateCount;
            this.errors = errors;
        }
    }

    /**
     * First characters a spreadsheet reads as the start of an operation. A CSV cell that starts
     * with one of them is written with a leading single quote, so it opens as text.
     */
    private static final String CSV_TEXT_PREFIXED_CHARS = "=+-@\t\r";

    private final TagAPI tagAPI;
    private final HostAPI hostAPI;
    private final FolderAPI folderAPI;
    private final MultiPartUtils multiPartUtils = new MultiPartUtils();

    /**
     * constructor
     * @param tagAPI
     * @param hostAPI
     */
    public TagsResourceHelper(final TagAPI tagAPI, final HostAPI hostAPI, final FolderAPI folderAPI) {
        this.tagAPI = tagAPI;
        this.hostAPI = hostAPI;
        this.folderAPI = folderAPI;
    }

    /**
     * Verifies that the provided Site or Folder ID points to an existing Site or Folder. If no
     * value is provided, the currently selected Site in the HTTP Request will be returned instead.
     *
     * @param siteOrFolderId The Site or Folder ID to verify.
     * @param request        The current instance of the {@link HttpServletRequest}.
     * @param user           The {@link User} performing this action.
     *
     * @return The Site ID to use.
     *
     * @throws BadRequestException If the provided Site or Folder ID is not valid.
     */
    public String getSiteId (final String siteOrFolderId, final HttpServletRequest request, final User user) {
        String siteId = siteOrFolderId;
        if (UtilMethods.isSet(siteOrFolderId)) {
            final boolean frontEndRequest = user != null && user.isFrontendUser();
            Host siteOrFolder = Try.of(()->hostAPI.find(siteOrFolderId, user, frontEndRequest)).getOrNull();

            if ((!UtilMethods.isSet(siteOrFolder) || !UtilMethods.isSet(siteOrFolder.getInode()))
                    && UtilMethods.isSet(siteOrFolderId)) {
                siteOrFolder = Try.of(()->folderAPI
                        .find(siteOrFolderId, user, frontEndRequest).getHost()).getOrNull();
                if (siteOrFolder != null) {
                    siteId = siteOrFolder.getIdentifier();
                }
            }

            if(null == siteOrFolder || UtilMethods.isNotSet(siteOrFolder.getIdentifier())){
               throw new BadRequestException(String.format("Site or Folder ID '%s' isn't valid.",siteOrFolderId));
            }
        } else {
            final Host currentHost = WebAPILocator.getHostWebAPI().getCurrentHostNoThrow(request);
            if (null != currentHost) {
                return currentHost.getIdentifier();
            }
        }
        return siteId;
    }

    /**
     * Search tags method
     * @param tagName
     * @param siteId
     * @return
     */
    public List<Tag> searchTagsInternal(final String tagName, final String siteId) {
        List<Tag> tags;
        try {
            tags = tagAPI.getSuggestedTag(tagName, siteId);
        } catch (DotDataException e) {
            throw new BadRequestException(e, e.getMessage());
        }
        return tags;
    }

    public List<Tag> getTagsInternal() {
        try {
            return tagAPI.getAllTags();
        } catch (DotDataException e) {
            throw new BadRequestException(e, e.getMessage());
        }
    }


    /**
     * File Consumer interface
     * @param <T>
     */
    @FunctionalInterface
    interface FileConsumer<T> {

        /**
         * Whatever need to happen with the file and the multipart.Should be handled here
         */
        T apply(File file, Map<String, Object> bodyMultipart)
                throws DotDataException, IOException, DotSecurityException;
    }

    /**
     * Multipart common process function whatever specific needs be done in between has to take
     * place in the fileConsumer
     */
    private <T> T processMultipart(final FormDataMultiPart multipart,
            final FileConsumer<T> consumer)
            throws IOException, DotDataException, JSONException, DotSecurityException {
        final List<File> files = multiPartUtils.getBinariesFromMultipart(multipart);
        try {
            if (!UtilMethods.isSet(files)) {
                throw new DotDataException(
                        "Unable to extract any files from multi-part request.");
            }

            final Map<String, Object> bodyMapFromMultipart = multiPartUtils
                    .getBodyMapFromMultipart(multipart);
            for (final File file : files) {
                try {
                    if (0 == file.length()) {
                        throw new IllegalArgumentException("Zero length file.");
                    }
                    return consumer.apply(file, bodyMapFromMultipart);
                } finally {
                    file.delete();
                }
            }
            return null;
        } finally {
            removeTempFolder(files.get(0).getParentFile());
        }
    }

    /**
     * clean up routine
     * @param parentFolder
     */
    private void removeTempFolder(final File parentFolder) {
        final String parentFolderName = parentFolder.getName();
        if (parentFolder.isDirectory() && parentFolderName.startsWith("tmp_upload")) {
            if (parentFolder.delete()) {
                Logger.info(TagsResourceHelper.class,
                        String.format(" tmp upload directory `%s` removed successfully. ",
                                parentFolder.getAbsolutePath()));
            } else {
                Logger.info(TagsResourceHelper.class,
                        String.format(" Unable to remove tmp upload directory `%s`. ",
                                parentFolder.getAbsolutePath()));
            }
        }
    }

    /**
     * Import tags entry point - processes CSV file and returns detailed results.
     * 
     * @param multipart The multipart form data containing the CSV file
     * @param user The user performing the import
     * @param request The HTTP request context
     * @return TagImportResult with statistics and error details
     * @throws IOException If file reading fails
     * @throws DotDataException If database operations fail
     * @throws JSONException If JSON processing fails
     * @throws DotSecurityException If user lacks required permissions
     */
    public TagImportResult importTags(final FormDataMultiPart multipart, final User user,
            final HttpServletRequest request)
            throws IOException, DotDataException, JSONException, DotSecurityException {
        
        return processMultipart(multipart, (file, bodyMultipart) -> {
            Logger.debug(TagsResourceHelper.class, () -> String.format(
                "Starting tag import for user '%s', file: %s (%.2f KB)", 
                user.getUserId(), file.getName(), file.length() / 1024.0));
            
            final TagImportResult result = importTagsInternal(file, user, request);
            
            Logger.debug(TagsResourceHelper.class, () -> String.format(
                "Tag import processing completed. File: %s, Success: %d, Errors: %d", 
                file.getName(), result.successCount, result.errors.size()));
            
            return result;
        });
    }

    /**
     * Internal import tags implementation with detailed error tracking. Package-private so a
     * test can read a file written by the export through the same loop.
     * 
     * @param inputFile The CSV file to process
     * @param user The user performing the import
     * @param request The HTTP request context
     * @return TagImportResult with statistics and detailed error information
     * @throws IOException If file reading fails
     * @throws DotDataException If database operations fail
     * @throws DotSecurityException If user lacks required permissions
     */
    @VisibleForTesting
    TagImportResult importTagsInternal(final File inputFile, final User user, final HttpServletRequest request)
            throws IOException, DotDataException, DotSecurityException {
        int lineNumber = 0;
        int successCount = 0;
        int duplicateCount = 0;
        final List<ErrorEntity> errors = new ArrayList<>();
        
        final byte[] bytes = Files.readAllBytes(inputFile.toPath());
        try (final BufferedReader reader = new BufferedReader(
                new StringReader(new String(bytes)))) {
            String str;
            while ((str = reader.readLine()) != null) {
                lineNumber++;
                final String[] tokens = str.split(",");
                if (tokens.length != 2 || tokens[0].isEmpty()) {
                    errors.add(new ErrorEntity(
                        "tag.import.format.invalid",
                        String.format("Line %d: Invalid CSV format - expected 'tag_name,host_id'", lineNumber),
                        String.format("line_%d", lineNumber)
                    ));
                    Logger.error(TagsResourceHelper.class, String.format("Tag in line %d cannot " +
                            "be imported because the tag_name or the host_id is empty. Trying " +
                            "with the next Tag...", lineNumber));
                    continue;
                }
                
                String tagName = tokens[0];
                String siteId = tokens[1];
                
                // Skip header line (consistent with content import - header is line 1)
                if (isHeaderLine(tagName, siteId)) {
                    continue;
                }
                
                tagName = removeQuotes(tagName);
                siteId = removeQuotes(siteId);
                
                // Validate tag name using TagValidationHelper
                try {
                    TagValidationHelper.validateTagName(tagName, String.format("line_%d", lineNumber));
                } catch (BadRequestException e) {
                    // Extract errors from the exception entity
                    if (e.getResponse() != null && e.getResponse().getEntity() instanceof List) {
                        errors.addAll((List<ErrorEntity>) e.getResponse().getEntity());
                    }
                    continue;
                }
                // Create the tag (check for duplicates first)
                try {
                    final String validateSite = getValidateSite(siteId, user, request);
                    final String tagStorageHostId = resolveTagStorageHost(validateSite);
                    final Tag existing = tagAPI.getTagByNameAndHost(
                            tagName.toLowerCase(), tagStorageHostId);
                    if (existing != null && UtilMethods.isSet(existing.getTagId())) {
                        duplicateCount++;
                        continue;
                    }
                    final Tag tag = tagAPI
                            .getTagAndCreate(tagName, StringPool.BLANK, validateSite);
                    if (null != tag) {
                        successCount++;
                    }
                } catch (final GenericTagException e) {
                    errors.add(new ErrorEntity(
                        "tag.import.creation.failed",
                        String.format("Line %d: %s", lineNumber, ExceptionUtil.getErrorMessage(e)),
                        String.format("line_%d", lineNumber)
                    ));
                    Logger.error(TagsResourceHelper.class, String.format(
                            "Tag '%s' under Site ID '%s' cannot be imported: %s . Trying with the next Tag...",
                            tagName, siteId, ExceptionUtil.getErrorMessage(e)));
                }
            }
        }
        
        Logger.debug(TagsResourceHelper.class,
            String.format("Tag import finished. Total: %d, Success: %d, Duplicates: %d, Errors: %d",
                lineNumber, successCount, duplicateCount, errors.size()));

        return new TagImportResult(lineNumber, successCount, duplicateCount, errors);
    }

    /**
     * tell me if we're looking at the title line on thr cvs file
     * @param tagName
     * @param siteId
     * @return
     */
    private boolean isHeaderLine(String tagName, String siteId) {
        return tagName.toLowerCase().contains("tag name") && siteId.toLowerCase()
                .contains("host id");
    }

    /**
     * Resolves the tag storage host for a given site ID. Tags created for a site
     * are stored under the site's configured tagStorage host (which may differ from
     * the site itself). This method resolves that target host so duplicate detection
     * checks the correct location.
     *
     * @param siteId The validated site ID to resolve tag storage for
     * @return The host ID where tags are actually stored
     */
    public String resolveTagStorageHost(final String siteId) {
        if (!UtilMethods.isSet(siteId) || Host.SYSTEM_HOST.equals(siteId)) {
            return Host.SYSTEM_HOST;
        }
        final Host host = Try.of(
                () -> hostAPI.find(siteId, APILocator.systemUser(), false)).getOrNull();
        if (host != null && UtilMethods.isSet(host.getIdentifier())) {
            return host.getTagStorage();
        }
        return Host.SYSTEM_HOST;
    }

    /**
     * This does return a valid siteID if the passed param does not belong to any valid site,
     * System-host gets returned instead
     */
    public String getValidateSite(final String siteId, final User user,
            final HttpServletRequest request) {
        String validSite;
        final Host host = Try.of(() -> hostAPI.find(siteId, user, true)).getOrNull();
        if (host == null || UtilMethods.isNotSet(host.getIdentifier())) {
            validSite = fallbackSiteId(request);
            Logger.warn(TagResource.class, () -> String
                    .format("siteId `%s` isn't valid, DEFAULTING to siteId `%s`.",
                            siteId,
                            validSite));
        } else {
            validSite = host.getIdentifier();
        }
        return validSite;
    }


    /**
     * When no siteId is provided we should fallback to currently selected site and if that fails
     * too fallback to System-Host
     */
    private String fallbackSiteId(final HttpServletRequest request) {
        final Host host = WebAPILocator.getHostWebAPI().getCurrentHostNoThrow(request);
        return host != null ? host.getIdentifier() : Host.SYSTEM_HOST;
    }

    /**
     * Resolves site parameter accepting UUID, site name, or SYSTEM_HOST literal.
     * If no site is provided, uses current site from request context.
     * 
     * @param site The site parameter (can be UUID, name, or "SYSTEM_HOST")
     * @param user The user performing the request
     * @param request The HTTP request
     * @return The resolved site ID
     * @throws BadRequestException if site parameter is invalid
     */
    public String resolveSiteParameter(final String site, final User user, final HttpServletRequest request) 
            throws BadRequestException {
        
        // No site specified - use current context
        if (!UtilMethods.isSet(site)) {
            final Host currentHost = WebAPILocator.getHostWebAPI().getCurrentHostNoThrow(request);
            return currentHost != null ? currentHost.getIdentifier() : Host.SYSTEM_HOST;
        }
        
        // Handle SYSTEM_HOST literal
        if (Host.SYSTEM_HOST.equalsIgnoreCase(site)) {
            return Host.SYSTEM_HOST;
        }
        
        // Try as UUID
        if (UUIDUtil.isUUID(site)) {
            try {
                final Host host = hostAPI.find(site, user, false);
                if (host != null && UtilMethods.isSet(host.getIdentifier())) {
                    return host.getIdentifier();
                }
            } catch (Exception e) {
                // Fall through to error
            }
            throw new BadRequestException("Site with ID '" + site + "' does not exist");
        }
        
        // Try as site name
        try {
            final Host host = hostAPI.findByName(site, user, false);
            if (host != null && UtilMethods.isSet(host.getIdentifier())) {
                return host.getIdentifier();
            }
        } catch (Exception e) {
            // Fall through to error
        }
        
        throw new BadRequestException("Site '" + site + "' not found");
    }

    /**
     * Takes a regular Tag and transform it into a RestTag representation
     */
    public static Map<String, RestTag> toRestTagMap(final Tag... tags) {
        return toRestTagMap(Arrays.asList(tags));
    }

    /**
     * Takes a regular Tag and transform it into a RestTag representation
     */
    public static Map<String, RestTag> toRestTagMap(final List<Tag> tags) {
        final TagTransform transform = new TagTransform();
        return tags.stream()
                .collect(Collectors.toMap(Tag::getTagName, transform::appToRest,
                        (restTag, restTag2) -> restTag));
    }

    /**
     * Takes a single Tag and transforms it into a RestTag representation
     */
    public static RestTag toRestTag(final Tag tag) {
        final TagTransform transform = new TagTransform();
        return transform.appToRest(tag);
    }

    /**
     * Exports tags in the specified format (CSV or JSON).
     * Uses the same filtering logic as the list endpoint.
     *
     * @param request  The HTTP request
     * @param response The HTTP response (unused in streaming approach)
     * @param format   The export format (csv or json)
     * @param global   Include global/system tags
     * @param siteId   Filter by specific host/site
     * @param filter   Tag name filter (LIKE search)
     * @param user     The user performing the export
     * @return Response object with streaming output
     *
     * @throws DotDataException     An error occurred when retrieving Tag data
     * @throws DotSecurityException The user does not have required permissions
     */
    public Response exportTags(
        final HttpServletRequest request,
        final HttpServletResponse response,
        final String format,
        final Boolean global,
        final String siteId,
        final String filter,
        final User user
    ) throws DotDataException, DotSecurityException {
        
        // Use the same site resolution as list endpoint
        final String resolvedSiteId = resolveSiteParameter(siteId, user, request);
        
        // Get all filtered tags (no pagination for export)
        final String tagFilter = UtilMethods.isSet(filter) ? filter : "";
        final List<Tag> tags = tagAPI.getFilteredTags(
            tagFilter,
            resolvedSiteId,
            global,
            "tagname",  // default sort
            0,          // start from beginning
            -1          // get all results
        );
        
        Logger.info(TagsResourceHelper.class, 
            String.format("User '%s' exporting %d tags in %s format", user.getUserId(), tags.size(), format));
        
        // Create streaming output
        StreamingOutput stream = output -> {
            try {
                if ("json".equalsIgnoreCase(format)) {
                    writeTagsAsJson(output, tags, user);
                } else {
                    writeTagsAsCsv(output, tags);
                }
            } catch (Exception e) {
                throw new IOException("Error writing tags to stream", e);
            }
        };
        
        // Determine content type and filename
        String mimeType = "json".equalsIgnoreCase(format) ? 
            MediaType.APPLICATION_JSON : "text/csv";
        String filename = String.format("tags-export-%s.%s",
            UtilMethods.dateToHTMLDate(new Date(), "yyyy-MM-dd"), format);
        
        return Response.ok(stream, mimeType)
            .header("Content-Disposition", 
                String.format("attachment; filename=\"%s\"", filename))
            .build();
    }

    /**
     * Writes tags as CSV to output stream: a header row, then one row per tag with its name and
     * its Host ID, each quoted and written through {@link #toCsvCell(String)}.
     *
     * @param output The output stream
     * @param tags   The list of tags to export
     *
     * @throws IOException An error occurred during CSV generation
     */
    static void writeTagsAsCsv(
        final java.io.OutputStream output,
        final List<Tag> tags
    ) throws IOException {
        
        try (final PrintWriter writer = new PrintWriter(output)) {
            // Write CSV header
            writer.println("\"Tag Name\",\"Host ID\"");
            
            // Write tag data
            for (final Tag tag : tags) {
                writer.printf("\"%s\",\"%s\"%n",
                    toCsvCell(tag.getTagName()),
                    toCsvCell(tag.getHostId())
                );
            }
            writer.flush();
        }
    }

    /**
     * Writes tags as JSON to output stream.
     *
     * @param output The output stream
     * @param tags   The list of tags to export
     * @param user   The user performing the export (for host name resolution)
     *
     * @throws IOException       An error occurred during JSON generation
     * @throws DotDataException  An error occurred retrieving host information
     */
    private void writeTagsAsJson(
        final java.io.OutputStream output,
        final List<Tag> tags,
        final User user
    ) throws IOException, DotDataException {
        
        // Build JSON structure with tag details
        final List<Map<String, Object>> tagList = new ArrayList<>();
        for (final Tag tag : tags) {
            final Map<String, Object> tagData = new HashMap<>();
            tagData.put("tagName", tag.getTagName());
            tagData.put("hostId", tag.getHostId());
            
            // Try to add host name for better context
            Try.of(() -> hostAPI.find(tag.getHostId(), user, false))
                .onSuccess(host -> {
                    if (host != null) {
                        tagData.put("hostName", host.getHostname());
                    }
                });
            
            tagList.add(tagData);
        }
        
        // Write JSON using DotObjectMapperProvider
        final Map<String, Object> result = Map.of("tags", tagList);
        final ObjectMapper mapper = DotObjectMapperProvider.getInstance().getDefaultObjectMapper();
        mapper.writeValue(output, result);
    }

    /**
     * Downloads a CSV template for tag imports.
     *
     * @param response The HTTP response (unused in streaming approach)
     * @return Response object with template content
     */
    public Response downloadImportTemplate(final HttpServletResponse response) {
        
        StreamingOutput stream = output -> {
            try (final PrintWriter writer = new PrintWriter(output)) {
                writer.println("# dotCMS Tag Import Template");
                writer.println("# Required columns: Tag Name, Host ID");
                writer.println("Tag Name,Host ID");
                writer.println("\"Example Tag\",\"SYSTEM_HOST\"");
                writer.println("\"Site Specific Tag\",\"48190c8c-42c4-46af-8d1a-0cd5db894797\"");
                writer.flush();
            }
        };
        
        return Response.ok(stream, "text/csv")
            .header("Content-Disposition", 
                "attachment; filename=\"tag-import-template.csv\"")
            .build();
    }

    /**
     * Returns the text of one quoted CSV cell for the given value. Each double quote is doubled,
     * and a value whose first character is one a spreadsheet reads as the start of an operation
     * ({@code =}, {@code +}, {@code -}, {@code @}, a tab or a carriage return) is prefixed with a
     * single quote, so the cell opens as text. The import removes every single and double quote
     * from a cell, so a value that starts with one of those characters and holds no quote imports
     * back unchanged. A value holding a quote, or a line break, comes back changed on import.
     *
     * @param value The cell value, may be {@code null}
     * @return The cell text, or an empty string when the value is {@code null}
     */
    static String toCsvCell(final String value) {
        if (value == null) {
            return "";
        }
        final String quoted = value.replace("\"", "\"\"");
        return !value.isEmpty() && CSV_TEXT_PREFIXED_CHARS.indexOf(value.charAt(0)) >= 0
                ? "'" + quoted
                : quoted;
    }

    /**
     * Removes every single and double quote from a value read from an imported CSV line.
     *
     * @param value A cell value read from the import file
     * @return The value without quote characters
     */
    static String removeQuotes(final String value) {
        return value.replaceAll("['\"]", "");
    }

}
