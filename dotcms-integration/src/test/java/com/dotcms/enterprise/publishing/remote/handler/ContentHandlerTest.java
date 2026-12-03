package com.dotcms.enterprise.publishing.remote.handler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

import com.dotcms.LicenseTestUtil;
import com.dotcms.contenttype.model.field.BinaryField;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.FieldBuilder;
import com.dotcms.contenttype.model.field.TagField;
import com.dotcms.contenttype.model.field.TextField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldDataGen;
import com.dotcms.datagen.FilterDescriptorDataGen;
import com.dotcms.datagen.TestDataUtils;
import com.dotcms.publisher.pusher.PushPublisherConfig;
import com.dotcms.publisher.pusher.wrapper.ContentWrapper;
import com.dotcms.publisher.pusher.wrapper.PushContentWrapper;
import com.dotcms.publishing.DotPublishingException;
import com.dotcms.publishing.PublisherConfig;
import com.dotcms.storage.FileMetadataAPI;
import com.dotcms.storage.StoragePersistenceAPI;
import com.dotcms.storage.StoragePersistenceProvider;
import com.dotcms.storage.StorageType;
import com.dotcms.storage.model.BasicMetadataFields;
import com.dotcms.storage.model.Metadata;
import com.dotcms.test.util.FileTestUtil;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.util.xstream.XStreamHandler;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.cache.FieldsCache;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.model.ContentletSearch;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.tag.model.Tag;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.ConfigUtils;
import com.dotmarketing.util.UUIDGenerator;
import org.apache.commons.lang3.tuple.Pair;
import com.thoughtworks.xstream.XStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.io.FileUtils;
import org.junit.BeforeClass;
import org.junit.Test;

public class ContentHandlerTest {

    private static final String INPUT_FILE_PATH = "/bundlers-test/file-asset/contentlet.fileAsset.xml";


    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        LicenseTestUtil.getLicense();
    }

    /**
     * Test-Method: {@Link ContentHandler#newXStreamInstance}
     * Given scenario:  We feed XStream with an xml file filled with properties that no longer exist in the current version of FileAsset
     * Expected Result XStream should be able to recover and ignore the unknown un-mapped properties
     * @throws IOException
     */
    @Test
    public void Test_XStream_Deserializer() throws IOException {
        final XStream xStream = XStreamHandler.newXStreamInstance();

        final File file = FileTestUtil.getFileInResources(INPUT_FILE_PATH);
        ContentWrapper wrapper;
        try(final InputStream input = Files.newInputStream(file.toPath())){
            wrapper = (ContentWrapper) xStream.fromXML(input);
        }
        assertNotNull(wrapper);
        final Contentlet contentlet = wrapper.getContent();
        assertTrue(contentlet.isFileAsset());
    }

    /**
     * Method to test: {@link ContentHandler#relateTagsToContent(Contentlet content, Map<String, List<Tag>> tags)}
     * When: Content is pushed which has tags that live on a host not in the target system.
     * Should: The tags should save to the system host
     */
    @Test
    public void TEST_SAVING_TAGS_ON_NON_EXISTING_HOST() throws Exception{
        // Given
        final String nonExistantHost = "non-existing-host" + UUIDGenerator.shorty();
        final String[] tags = {"tag1_" + UUIDGenerator.shorty(),"tag2_" + UUIDGenerator.shorty()};
        final String nonExistantUser = UUIDGenerator.shorty();

        Contentlet contentlet = TestDataUtils.getDotAssetLikeContentlet();

        List<Tag> tagList = new ArrayList<>();

        Arrays.stream(tags).forEach(tag -> {
            Tag t = new Tag();
            t.setTagName(tag);
            t.setHostId(nonExistantHost);
            t.setModDate(new Date());
            t.setUserId(nonExistantUser);
            tagList.add(t);
        });

        Field field = contentlet.getContentType().fields(TagField.class).get(0);

        Map<String,List<Tag>> fieldTags = Map.of(Objects.requireNonNull(field.variable()), tagList);

        // Should not throw an error
        new ContentHandler(new PublisherConfig()).relateTagsToContent(contentlet,fieldTags);


        assertEquals(APILocator.getTagAPI().getTagsByName(tags[0]).size(), 1);

        Tag savedTag = APILocator.getTagAPI().getTagsByName(tags[0]).get(0);
        assertNotNull(savedTag);
        assertEquals(savedTag.getTagName(), tags[0]);
        assertEquals(Host.SYSTEM_HOST, savedTag.getHostId());

        savedTag = APILocator.getTagAPI().getTagsByName(tags[1]).get(0);
        assertNotNull(savedTag);
        assertEquals(savedTag.getTagName(), tags[1]);
        assertEquals(Host.SYSTEM_HOST, savedTag.getHostId());
    }

    /**
     * Method to test: {@link ContentHandler#findUniqueContentMatch(Contentlet, List, Pair)}
     * When: The receiver's index still holds a document for a unique value whose contentlet is gone from the
     * database -- the "ghost" left behind by an index/database desynchronization -- and a bundle arrives carrying
     * that same unique value.
     * Should: Skip the stale match and hand back the incoming content untouched, so the bundle is imported as new
     * content instead of failing on this -- and on every single retry.
     */
    @Test
    public void TEST_STALE_INDEX_DOCUMENT_DOES_NOT_BLOCK_UNIQUE_FIELD_MATCH() throws Exception {
        final long languageId = APILocator.getLanguageAPI().getDefaultLanguage().getId();
        final String uniqueVarName = "uniqueField" + UUIDGenerator.shorty().replace("-", "");
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName(uniqueVarName).unique(true).next())
                .nextPersisted();
        final String uniqueValue = "ghost-" + UUIDGenerator.shorty();

        // A contentlet that gets indexed the regular way...
        final Contentlet ghost = new ContentletDataGen(contentType)
                .languageId(languageId)
                .setProperty(uniqueVarName, uniqueValue)
                .nextPersisted();

        // ...and is then wiped from the database behind the API's back, leaving its index document orphaned
        new DotConnect().setSQL("delete from contentlet_version_info where identifier = ?")
                .addParam(ghost.getIdentifier()).loadResult();
        new DotConnect().setSQL("delete from contentlet where identifier = ?")
                .addParam(ghost.getIdentifier()).loadResult();
        CacheLocator.getContentletCache().remove(ghost.getInode());
        CacheLocator.getIdentifierCache().removeFromCacheByVersionable(ghost);

        // The ghost must really be there, otherwise this test would pass for the wrong reason
        final List<ContentletSearch> staleMatches = APILocator.getContentletAPI().searchIndex(
                "+structureInode:" + contentType.id() + " +working:true", 0, -1, "score",
                APILocator.systemUser(), false);
        assertFalse("The stale index document was not created; the scenario under test is not in place",
                staleMatches.isEmpty());
        assertNull("The ghost must no longer be resolvable from the database",
                APILocator.getContentletAPI().find(ghost.getInode(), APILocator.systemUser(), false));

        final Contentlet fromBundle = new Contentlet();
        fromBundle.setContentTypeId(contentType.id());
        fromBundle.setIdentifier(UUIDGenerator.generateUuid());
        fromBundle.setInode(UUIDGenerator.generateUuid());
        fromBundle.setLanguageId(languageId);
        fromBundle.setStringProperty(uniqueVarName, uniqueValue);

        final Contentlet result = new ContentHandler(new PublisherConfig()).findUniqueContentMatch(fromBundle,
                FieldsCache.getFieldsByStructureInode(contentType.id()), Pair.of(languageId, languageId));

        assertSame("The stale index document must be ignored, not matched", fromBundle, result);
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: A bundle whose content item has an inode that is a relative path
     * ({@code ../<name>}) rather than a UUID, and a file at the folder that inode points to.
     * Expected Result: The bundle is refused, and nothing is written next to the asset store, where
     * that inode would place the item's binary folder.
     */
    @Test
    public void TEST_BUNDLE_CONTENT_WITH_PATH_AS_INODE_IS_REFUSED() throws Exception {
        final ContentType contentType = binaryContentType();
        final File bundleFolder = newBundleFolder();
        final String probeName = "ctprobe" + UUIDGenerator.shorty();
        final File probeFolder = new File(
                new File(APILocator.getFileAssetAPI().getRealAssetsRootPath()).getParentFile(), probeName);
        try {
            final Contentlet source = persistedSource(contentType, "bundle binary");
            final String inode = "../" + probeName;
            writeContentXml(bundleFolder, source, inode, UUIDGenerator.generateUuid(), null);
            // The file the receiver would pick up as the item's binary, at <bundle>/<name>/<field>
            FileUtils.writeStringToFile(new File(bundleFolder, probeName + "/" + BINARY_VAR + "/marker.txt"),
                    "marker", StandardCharsets.UTF_8);

            assertThrows(DotPublishingException.class, () -> handlerFor(bundleFolder).handle(bundleFolder));

            assertFalse("No folder may be created outside the asset store", probeFolder.exists());
            assertTrue("The item must not be saved",
                    new DotConnect().setSQL("select inode from contentlet where inode = ?")
                            .addParam(inode).loadResults().isEmpty());
        } finally {
            FileUtils.deleteQuietly(probeFolder);
            FileUtils.deleteQuietly(bundleFolder);
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: A bundle whose content item has a valid inode but an identifier that is a
     * relative path rather than a UUID.
     * Expected Result: The bundle is refused and no identifier is created for it.
     */
    @Test
    public void TEST_BUNDLE_CONTENT_WITH_PATH_AS_IDENTIFIER_IS_REFUSED() throws Exception {
        final ContentType contentType = binaryContentType();
        final File bundleFolder = newBundleFolder();
        try {
            final Contentlet source = persistedSource(contentType, "bundle binary");
            final String identifier = "../" + UUIDGenerator.shorty();
            writeContentXml(bundleFolder, source, UUIDGenerator.generateUuid(), identifier, null);

            assertThrows(DotPublishingException.class, () -> handlerFor(bundleFolder).handle(bundleFolder));

            assertTrue("No identifier may be created",
                    new DotConnect().setSQL("select id from identifier where id = ?")
                            .addParam(identifier).loadResults().isEmpty());
        } finally {
            FileUtils.deleteQuietly(bundleFolder);
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: A bundle whose content item has a UUID inode and an identifier chosen by its
     * author rather than generated, which check-in keeps and the sender bundles unchanged.
     * Expected Result: The item is imported under that identifier.
     */
    @Test
    public void TEST_BUNDLE_CONTENT_WITH_CUSTOM_IDENTIFIER_IS_IMPORTED() throws Exception {
        final ContentType contentType = binaryContentType();
        final File bundleFolder = newBundleFolder();
        try {
            final Contentlet source = persistedSource(contentType, "bundle binary");
            final String inode = UUIDGenerator.generateUuid();
            final String identifier = "custom_id-" + UUIDGenerator.shorty();
            writeContentXml(bundleFolder, source, inode, identifier, null);

            handlerFor(bundleFolder).handle(bundleFolder);

            final Contentlet imported = APILocator.getContentletAPI().find(inode, APILocator.systemUser(), false);
            assertNotNull("The item must be imported", imported);
            assertEquals(identifier, imported.getIdentifier());
        } finally {
            FileUtils.deleteQuietly(bundleFolder);
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: A bundle whose content item does not carry its binary under the bundle's
     * {@code assets} folder, while the item's binary value in the content XML names a file
     * elsewhere on the receiver.
     * Expected Result: The item is imported without a binary: only files the bundle itself carries
     * are used, so the named file is not copied into the asset store.
     */
    @Test
    public void TEST_BUNDLE_BINARY_VALUE_OUTSIDE_THE_BUNDLE_IS_NOT_IMPORTED() throws Exception {
        final ContentType contentType = binaryContentType();
        final File bundleFolder = newBundleFolder();
        final File outsideFolder = Files.createTempDirectory("ct-outside").toFile();
        try {
            final File outsideFile = new File(outsideFolder, "outside.txt");
            FileUtils.writeStringToFile(outsideFile, "outside the bundle", StandardCharsets.UTF_8);
            final Contentlet source = persistedSource(contentType, "bundle binary");
            final String inode = UUIDGenerator.generateUuid();
            writeContentXml(bundleFolder, source, inode, UUIDGenerator.generateUuid(), outsideFile);
            new File(bundleFolder, "assets").mkdirs();

            handlerFor(bundleFolder).handle(bundleFolder);

            final Contentlet imported = APILocator.getContentletAPI().find(inode, APILocator.systemUser(), false);
            assertNotNull("The item itself must still be imported", imported);
            assertNull("A file outside the bundle must not become the item's binary",
                    imported.getBinary(BINARY_VAR));
        } finally {
            FileUtils.deleteQuietly(outsideFolder);
            FileUtils.deleteQuietly(bundleFolder);
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: An ordinary bundle: the content item has a UUID inode and carries its binary
     * under {@code assets/<i0>/<i1>/<inode>/<field>/}.
     * Expected Result: The item is imported and its binary, read from the asset store, has the
     * content of the file in the bundle.
     */
    @Test
    public void TEST_BUNDLE_CONTENT_WITH_BINARY_IS_IMPORTED() throws Exception {
        final ContentType contentType = binaryContentType();
        final File bundleFolder = newBundleFolder();
        try {
            final Contentlet source = persistedSource(contentType, "bundle binary");
            final String inode = UUIDGenerator.generateUuid();
            writeContentXml(bundleFolder, source, inode, UUIDGenerator.generateUuid(), null);
            FileUtils.writeStringToFile(new File(bundleFolder, "assets/" + inode.charAt(0) + "/"
                            + inode.charAt(1) + "/" + inode + "/" + BINARY_VAR + "/from-bundle.txt"),
                    "carried by the bundle", StandardCharsets.UTF_8);

            handlerFor(bundleFolder).handle(bundleFolder);

            final Contentlet imported = APILocator.getContentletAPI().find(inode, APILocator.systemUser(), false);
            assertNotNull(imported);
            final File binary = imported.getBinary(BINARY_VAR);
            assertNotNull("The binary carried by the bundle must be imported", binary);
            assertEquals("carried by the bundle", FileUtils.readFileToString(binary, StandardCharsets.UTF_8));
            assertTrue("The binary must be stored in the asset store",
                    binary.getCanonicalPath().startsWith(new File(
                            APILocator.getFileAssetAPI().getRealAssetsRootPath()).getCanonicalPath() + File.separator));
        } finally {
            FileUtils.deleteQuietly(bundleFolder);
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The receiver has an item with a binary. A bundle brings a new version of it
     * (same identifier, new inode) whose binary value is empty and carries no binary file, which
     * is what a sender bundles for a version whose binary was removed.
     * Expected Result: The receiver's new version has no binary, so the removal arrives, and the
     * previous version keeps its own.
     */
    @Test
    public void TEST_NEW_VERSION_WITHOUT_BINARY_HAS_NO_BINARY() throws Exception {
        assertNewVersionWithoutBundledFileHasNoBinary(null);
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The receiver has an item with a binary. A bundle brings a new version of it
     * (same identifier, new inode) and carries no binary file, while the binary value in its
     * content XML names a path that does not exist on the receiver, as a sender's own path does.
     * Expected Result: The receiver's new version has no binary, and the previous version keeps
     * its own.
     */
    @Test
    public void TEST_NEW_VERSION_WITH_SENDER_BINARY_PATH_AND_NO_FILE_HAS_NO_BINARY() throws Exception {
        final File tempFolder = Files.createTempDirectory("ct-sender").toFile();
        try {
            final File senderPath = new File(tempFolder, "missing/" + BINARY_VAR + "/sender.txt");
            assertFalse("The sender's path must not exist on the receiver", senderPath.exists());
            assertNewVersionWithoutBundledFileHasNoBinary(senderPath);
        } finally {
            FileUtils.deleteQuietly(tempFolder);
        }
    }

    /**
     * Pushes a new version of a receiver item that has a binary, with no binary file in the bundle,
     * and checks that the new version has no binary while the previous one keeps its own.
     *
     * @param binaryValue the path the binary value names in the content XML, or {@code null} for
     *                    no value at all
     */
    private static void assertNewVersionWithoutBundledFileHasNoBinary(final File binaryValue)
            throws Exception {
        final ContentType contentType = binaryContentType();
        final File bundleFolder = newBundleFolder();
        try {
            final Contentlet receiverItem = persistedSource(contentType, "receiver binary");
            final String identifier = receiverItem.getIdentifier();
            final String previousInode = receiverItem.getInode();
            final long languageId = receiverItem.getLanguageId();
            final String newInode = UUIDGenerator.generateUuid();
            writeContentXml(bundleFolder, receiverItem, newInode, identifier, binaryValue);
            final File xmlFile = new File(bundleFolder, "working/1/0-content.content.xml");
            if (binaryValue == null) {
                final XStream xstream = XStreamHandler.newXStreamInstance();
                final ContentWrapper wrapper = (ContentWrapper) xstream.fromXML(xmlFile);
                wrapper.getContent().getMap().remove(BINARY_VAR);
                FileUtils.writeStringToFile(xmlFile, xstream.toXML(wrapper), StandardCharsets.UTF_8);
            }
            assertFalse("The bundle must not name the receiver's own binary file",
                    FileUtils.readFileToString(xmlFile, StandardCharsets.UTF_8).contains("source.txt"));
            new File(bundleFolder, "assets").mkdirs();

            handlerFor(bundleFolder).handle(bundleFolder);

            final Contentlet working = APILocator.getContentletAPI().findContentletByIdentifier(
                    identifier, false, languageId, APILocator.systemUser(), false);
            assertEquals("The bundle's version must be the working version", newInode,
                    working.getInode());
            assertNull("A version pushed without a binary must have none on the receiver",
                    working.getBinary(BINARY_VAR));
            final Contentlet previous = APILocator.getContentletAPI().find(previousInode,
                    APILocator.systemUser(), false);
            assertNotNull("The previous version must keep its binary", previous.getBinary(BINARY_VAR));
        } finally {
            FileUtils.deleteQuietly(bundleFolder);
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The bundle's {@code assets} entry is a symbolic link to a folder outside the
     * bundle, which holds a regular file at the {@code <i0>/<i1>/<inode>/<field>/} path the item's
     * binary is read from.
     * Expected Result: The item is imported without a binary: the file does not resolve inside the
     * bundle folder.
     */
    @Test
    public void TEST_BUNDLE_ASSETS_FOLDER_LINKED_OUTSIDE_THE_BUNDLE_IS_NOT_IMPORTED() throws Exception {
        assertLinkedBinaryNotImported(inode -> "assets");
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The bundle's {@code assets/<i0>} folder is a symbolic link to a folder outside
     * the bundle, which holds a regular file at the {@code <i1>/<inode>/<field>/} path below it.
     * Expected Result: The item is imported without a binary: the file does not resolve inside the
     * bundle folder.
     */
    @Test
    public void TEST_BUNDLE_ASSETS_SUBFOLDER_LINKED_OUTSIDE_THE_BUNDLE_IS_NOT_IMPORTED() throws Exception {
        assertLinkedBinaryNotImported(inode -> "assets/" + inode.charAt(0));
    }

    /**
     * Imports a bundle in which one folder on the path to the item's binary is a symbolic link to a
     * folder outside the bundle that holds the binary file, and checks that the item is imported
     * without it.
     *
     * @param linkedPath given the item's inode, the path, relative to the bundle folder, of the
     *                   folder that is replaced by the link
     */
    private static void assertLinkedBinaryNotImported(final Function<String, String> linkedPath)
            throws Exception {
        final ContentType contentType = binaryContentType();
        final File bundleFolder = newBundleFolder();
        final File outsideFolder = Files.createTempDirectory("ct-outside").toFile();
        try {
            final Contentlet source = persistedSource(contentType, "bundle binary");
            final String inode = UUIDGenerator.generateUuid();
            writeContentXml(bundleFolder, source, inode, UUIDGenerator.generateUuid(), null);
            final String binaryPath = "assets/" + inode.charAt(0) + "/" + inode.charAt(1) + "/" + inode
                    + "/" + BINARY_VAR + "/outside.txt";
            final String link = linkedPath.apply(inode);
            FileUtils.writeStringToFile(new File(outsideFolder, binaryPath.substring(link.length() + 1)),
                    "outside the bundle", StandardCharsets.UTF_8);
            final File linkFile = new File(bundleFolder, link);
            linkFile.getParentFile().mkdirs();
            Files.createSymbolicLink(linkFile.toPath(), outsideFolder.toPath());
            assertTrue("The test file must be reachable through the link",
                    new File(bundleFolder, binaryPath).isFile());

            handlerFor(bundleFolder).handle(bundleFolder);

            final Contentlet imported = APILocator.getContentletAPI().find(inode, APILocator.systemUser(), false);
            assertNotNull("The item itself must still be imported", imported);
            assertNull("A file reached through a link out of the bundle must not become the item's binary",
                    imported.getBinary(BINARY_VAR));
        } finally {
            FileUtils.deleteQuietly(outsideFolder);
            FileUtils.deleteQuietly(bundleFolder);
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: A bundle whose content item has a new identifier but the same unique field
     * value as an item in the receiver that has a binary. The bundle carries no binary file, and
     * the binary value in its content XML names a file elsewhere on the receiver.
     * Expected Result: The receiver's item is updated and keeps its own binary.
     */
    @Test
    public void TEST_UNIQUE_FIELD_MATCH_KEEPS_RECEIVER_BINARY() throws Exception {
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").unique(true).next())
                .field(new FieldDataGen().type(BinaryField.class).velocityVarName(BINARY_VAR).next())
                .nextPersisted();
        final File bundleFolder = newBundleFolder();
        final File outsideFolder = Files.createTempDirectory("ct-outside").toFile();
        try {
            final File outsideFile = new File(outsideFolder, "outside.txt");
            FileUtils.writeStringToFile(outsideFile, "outside the bundle", StandardCharsets.UTF_8);
            final Contentlet receiverItem = persistedSource(contentType, "receiver binary");
            // Kept as values: the handler may change the cached object receiverItem refers to
            final String receiverIdentifier = receiverItem.getIdentifier();
            final String receiverInode = receiverItem.getInode();
            final long languageId = receiverItem.getLanguageId();
            writeContentXml(bundleFolder, receiverItem, UUIDGenerator.generateUuid(),
                    UUIDGenerator.generateUuid(), outsideFile);
            new File(bundleFolder, "assets").mkdirs();

            handlerFor(bundleFolder).handle(bundleFolder);

            final Contentlet updated = APILocator.getContentletAPI().findContentletByIdentifier(
                    receiverIdentifier, false, languageId, APILocator.systemUser(), false);
            assertNotEquals("The receiver's item must have a new version", receiverInode,
                    updated.getInode());
            final File binary = updated.getBinary(BINARY_VAR);
            assertNotNull("The receiver's binary must be kept", binary);
            assertEquals("receiver binary", FileUtils.readFileToString(binary, StandardCharsets.UTF_8));
        } finally {
            FileUtils.deleteQuietly(outsideFolder);
            FileUtils.deleteQuietly(bundleFolder);
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: An item in the receiver has a binary with a custom metadata attribute. A
     * bundle item with a new identifier but the same unique field value matches it, and the bundle
     * carries neither a binary file nor metadata for that field.
     * Expected Result: The receiver's new version keeps the binary, its metadata and the custom
     * attribute, and the previous version keeps its own metadata.
     */
    @Test
    public void TEST_UNIQUE_FIELD_MATCH_KEEPS_RECEIVER_BINARY_METADATA() throws Exception {
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").unique(true).next())
                .field(new FieldDataGen().type(BinaryField.class).velocityVarName(BINARY_VAR).next())
                .nextPersisted();
        final File bundleFolder = newBundleFolder();
        try {
            final FileMetadataAPI metadataAPI = APILocator.getFileMetadataAPI();
            final Contentlet receiverItem = persistedSource(contentType, "receiver binary");
            metadataAPI.putCustomMetadataAttributes(receiverItem,
                    Map.of(BINARY_VAR, Map.of("focalpoint", "0.25,0.75")));
            final String receiverIdentifier = receiverItem.getIdentifier();
            final String receiverInode = receiverItem.getInode();
            final long languageId = receiverItem.getLanguageId();
            assertEquals("0.25,0.75", metadataAPI.getFullMetadataNoCache(receiverItem, BINARY_VAR)
                    .getCustomMeta().get("focalpoint"));
            writeContentXml(bundleFolder, receiverItem, UUIDGenerator.generateUuid(),
                    UUIDGenerator.generateUuid(), null);
            new File(bundleFolder, "assets").mkdirs();
            // The handler replaces the new version's metadata with the bundle's only when the
            // bundle has a metadata map, so the scenario needs one, empty for this field
            final ContentWrapper bundled = (ContentWrapper) XStreamHandler.newXStreamInstance()
                    .fromXML(new File(bundleFolder, "working/1/0-content.content.xml"));
            assertNotNull("The bundle must carry a metadata map", bundled.getBinariesMetadata());

            handlerFor(bundleFolder).handle(bundleFolder);

            final Contentlet updated = APILocator.getContentletAPI().findContentletByIdentifier(
                    receiverIdentifier, false, languageId, APILocator.systemUser(), false);
            assertNotEquals("The receiver's item must have a new version", receiverInode,
                    updated.getInode());
            assertNotNull("The receiver's binary must be kept", updated.getBinary(BINARY_VAR));
            final Metadata metadata = metadataAPI.getFullMetadataNoCache(updated, BINARY_VAR);
            assertTrue("The new version must keep the binary's metadata, found " + metadata,
                    metadata != null && metadata.getSize() > 0);
            assertEquals("The new version must keep the custom attribute, found " + metadata,
                    "0.25,0.75", metadata.getCustomMeta().get("focalpoint"));
            final Contentlet previous = APILocator.getContentletAPI().find(receiverInode,
                    APILocator.systemUser(), false);
            assertEquals("The previous version must keep its own metadata", "0.25,0.75",
                    metadataAPI.getFullMetadataNoCache(previous, BINARY_VAR).getCustomMeta().get("focalpoint"));
        } finally {
            FileUtils.deleteQuietly(bundleFolder);
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#persistMetadata(Contentlet, Map)}
     * Given scenario: A saved item's binary has a custom metadata attribute, and the bundle's
     * metadata map has no entry for that field, as when the bundle carries no file for it.
     * Expected Result: The stored metadata keeps the custom attribute. It is read from storage,
     * not from the metadata cache, right after the call, so a later regeneration that merges
     * with a cached copy cannot put it back.
     */
    @Test
    public void TEST_FIELD_MISSING_FROM_BUNDLE_METADATA_KEEPS_STORED_METADATA() throws Exception {
        final ContentType contentType = binaryContentType();
        try {
            final FileMetadataAPI metadataAPI = APILocator.getFileMetadataAPI();
            final Contentlet item = persistedSource(contentType, "receiver binary");
            metadataAPI.putCustomMetadataAttributes(item,
                    Map.of(BINARY_VAR, Map.of("focalpoint", "0.25,0.75")));

            handlerFor(new File("ct-bundle-" + UUIDGenerator.shorty())).persistMetadata(item, Map.of());

            final Metadata stored = metadataAPI.getFullMetadataNoCache(item, BINARY_VAR);
            assertNotNull("The item's stored metadata must be kept", stored);
            assertTrue("The generated metadata must be kept, found " + stored, stored.getSize() > 0);
            assertEquals("The custom attribute must be kept, found " + stored, "0.25,0.75",
                    stored.getCustomMeta().get("focalpoint"));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#persistMetadata(Contentlet, Map)}
     * Given scenario: A saved item's binary field holds only a custom attribute in storage, as
     * right after check-in, so its metadata has to be generated, but the binary file cannot be
     * read, so generation skips the field. The bundle's metadata map has no entry for it.
     * Expected Result: What was stored for the field before the call is still stored after it.
     */
    @Test
    public void TEST_FIELD_WHOSE_BINARY_CANNOT_BE_READ_KEEPS_STORED_METADATA() throws Exception {
        final ContentType contentType = binaryContentType();
        final FileMetadataAPI metadataAPI = APILocator.getFileMetadataAPI();
        File binary = null;
        try {
            final Contentlet item = persistedSource(contentType, "receiver binary");
            // indexing generates metadata on another thread, so it must be done before the test
            // writes the metadata it starts from
            assertTrue("The item must be indexed",
                    APILocator.getContentletAPI().isInodeIndexed(item.getInode(), 30));
            metadataAPI.setMetadata(item, Map.of(BINARY_VAR, new Metadata(BINARY_VAR,
                    Map.of(Metadata.CUSTOM_PROP_PREFIX + "focalpoint", "0.25,0.75"))));
            final Map<String, Serializable> before = metadataAPI.getFullMetadataNoCache(item,
                    BINARY_VAR).getMap();
            binary = item.getBinary(BINARY_VAR);
            assertTrue("The binary file must be made unreadable",
                    binary.setReadable(false, false) && !binary.canRead());

            handlerFor(new File("ct-bundle-" + UUIDGenerator.shorty())).persistMetadata(item, Map.of());

            final Metadata stored = metadataAPI.getFullMetadataNoCache(item, BINARY_VAR);
            assertNotNull("The item's stored metadata must be kept", stored);
            assertEquals("Everything stored before the call must be kept", before, stored.getMap());
        } finally {
            if (null != binary) {
                binary.setReadable(true, false);
            }
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#persistMetadata(Contentlet, Map)}
     * Given scenario: A saved item's binary field was indexed when its metadata was generated, so
     * full metadata is stored for it, with a custom attribute. The field is then made not indexed,
     * so generation now treats it as a basic-metadata field, and the bundle's metadata map has no
     * entry for it.
     * Expected Result: Everything stored for the field before the call is still stored after it:
     * the keys only full metadata has and the custom attribute.
     */
    @Test
    public void TEST_FIELD_MISSING_FROM_BUNDLE_METADATA_KEEPS_STORED_FULL_METADATA_OF_UNINDEXED_FIELD()
            throws Exception {
        final ContentType contentType = binaryContentType();
        try {
            final FileMetadataAPI metadataAPI = APILocator.getFileMetadataAPI();
            final Contentlet item = persistedSource(contentType, "receiver binary");
            metadataAPI.generateContentletMetadata(item);
            metadataAPI.putCustomMetadataAttributes(item,
                    Map.of(BINARY_VAR, Map.of("focalpoint", "0.25,0.75")));
            final Map<String, Serializable> before = metadataAPI.getFullMetadataNoCache(item,
                    BINARY_VAR).getMap();
            final Set<String> fullOnlyKeys = before.keySet().stream()
                    .filter(key -> !BasicMetadataFields.keyMap().containsKey(key)
                            && !key.startsWith(Metadata.CUSTOM_PROP_PREFIX))
                    .collect(Collectors.toSet());
            assertFalse("The stored metadata must be full before the call, found " + before,
                    fullOnlyKeys.isEmpty());

            final Field binaryField = contentType.fieldMap().get(BINARY_VAR);
            APILocator.getContentTypeFieldAPI().save(
                    FieldBuilder.builder(binaryField).indexed(false).searchable(false)
                            .listed(false).build(), APILocator.systemUser());
            final Contentlet reloaded = APILocator.getContentletAPI().find(item.getInode(),
                    APILocator.systemUser(), false);
            assertFalse("The binary field must no longer be indexed",
                    reloaded.getContentType().fieldMap().get(BINARY_VAR).indexed());

            handlerFor(new File("ct-bundle-" + UUIDGenerator.shorty())).persistMetadata(reloaded, Map.of());

            final Metadata stored = metadataAPI.getFullMetadataNoCache(reloaded, BINARY_VAR);
            assertNotNull("The item's stored metadata must be kept", stored);
            assertTrue("The keys only full metadata has must be kept, found " + stored,
                    stored.getMap().keySet().containsAll(fullOnlyKeys));
            assertEquals("Everything stored before the call must be kept", before, stored.getMap());
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#persistMetadata(Contentlet, Map)} with the database
     * metadata store
     * Given scenario: Two saved items hold byte-identical metadata for their binary field (only a
     * custom attribute, as right after check-in), so the database store keeps one copy of the
     * data that both entries reference by hash. The first item's metadata is then generated and
     * replaced, the bundle's metadata map having no entry for the field.
     * Expected Result: The second item's metadata can still be read from storage, unchanged, and
     * the first item's metadata holds the generated keys and the custom attribute.
     */
    @Test
    public void TEST_REPLACING_METADATA_IN_DB_STORE_KEEPS_IDENTICAL_METADATA_OF_ANOTHER_ITEM()
            throws Exception {
        final StoragePersistenceProvider provider = StoragePersistenceProvider.INSTANCE.get();
        final StorageType activeType = StoragePersistenceProvider.getStorageType();
        final StoragePersistenceAPI activeStorage = provider.getStorage(activeType);
        final StoragePersistenceAPI dbStorage = provider.getStorage(StorageType.DB);
        provider.addStorageInitializer(activeType, () -> dbStorage);
        provider.forceInitialize();
        final ContentType contentType = binaryContentType();
        final FileMetadataAPI metadataAPI = APILocator.getFileMetadataAPI();
        final List<Contentlet> items = new ArrayList<>();
        try {
            final Map<String, Metadata> customOnly = Map.of(BINARY_VAR, new Metadata(BINARY_VAR,
                    Map.of(Metadata.CUSTOM_PROP_PREFIX + "focalpoint", "0.25,0.75")));
            final Contentlet replaced = persistedSource(contentType, "receiver binary");
            final Contentlet other = persistedSource(contentType, "receiver binary");
            items.add(replaced);
            items.add(other);
            // indexing generates metadata on another thread, so it must be done before the test
            // writes the metadata it starts from
            for (final Contentlet item : items) {
                assertTrue("The item must be indexed",
                        APILocator.getContentletAPI().isInodeIndexed(item.getInode(), 30));
            }
            metadataAPI.setMetadata(replaced, customOnly);
            metadataAPI.setMetadata(other, customOnly);
            final Map<String, Serializable> otherBefore = metadataAPI
                    .getFullMetadataNoCache(other, BINARY_VAR).getMap();
            assertEquals("Both items' metadata must share one stored copy",
                    storedHash(metadataAPI.getFileName(replaced, BINARY_VAR)),
                    storedHash(metadataAPI.getFileName(other, BINARY_VAR)));

            handlerFor(new File("ct-bundle-" + UUIDGenerator.shorty())).persistMetadata(replaced, Map.of());

            final Metadata otherStored = metadataAPI.getFullMetadataNoCache(other, BINARY_VAR);
            assertNotNull("The other item's metadata must still be stored", otherStored);
            assertEquals("The other item's metadata must be unchanged", otherBefore,
                    otherStored.getMap());
            final Metadata replacedStored = metadataAPI.getFullMetadataNoCache(replaced, BINARY_VAR);
            assertNotNull("The replaced item's metadata must be stored", replacedStored);
            assertTrue("The replaced item's metadata must be generated, found " + replacedStored,
                    replacedStored.getSize() > 0);
            assertEquals("The replaced item's custom attribute must be kept, found " + replacedStored,
                    "0.25,0.75", replacedStored.getCustomMeta().get("focalpoint"));
        } finally {
            for (final Contentlet item : items) {
                metadataAPI.removeMetadata(item);
            }
            provider.addStorageInitializer(activeType, () -> activeStorage);
            provider.forceInitialize();
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * The hash of the database store's entry for a metadata path, which is the hash of its data.
     */
    private static String storedHash(final String metadataPath) throws Exception {
        return new DotConnect().setSQL("SELECT hash FROM storage WHERE group_name = ? AND path = ?")
                .addParam(Config.getStringProperty(FileMetadataAPI.METADATA_GROUP_NAME,
                        FileMetadataAPI.DOT_METADATA).toLowerCase())
                .addParam(metadataPath.toLowerCase()).getString("hash");
    }

    private static final String BINARY_VAR = "upload";

    private static ContentType binaryContentType() {
        return new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .field(new FieldDataGen().type(BinaryField.class).velocityVarName(BINARY_VAR).next())
                .nextPersisted();
    }

    /**
     * Creates and saves the item the test bundles are made from, with a small text file as its
     * binary.
     */
    private static Contentlet persistedSource(final ContentType contentType, final String binaryText)
            throws Exception {
        final File sourceFolder = Files.createTempDirectory("ct-source").toFile();
        try {
            final File binary = new File(sourceFolder, "source.txt");
            FileUtils.writeStringToFile(binary, binaryText, StandardCharsets.UTF_8);
            final Contentlet saved = new ContentletDataGen(contentType)
                    .setProperty("title", "bundle item " + UUIDGenerator.shorty())
                    .setProperty(BINARY_VAR, binary)
                    .nextPersisted();
            return APILocator.getContentletAPI().find(saved.getInode(), APILocator.systemUser(), false);
        } finally {
            // check-in copies the binary into the asset store, so the source file is no longer needed
            FileUtils.deleteQuietly(sourceFolder);
        }
    }

    /**
     * A folder under the receiver's bundle directory, where received bundles are extracted.
     */
    private static File newBundleFolder() {
        final File folder = new File(ConfigUtils.getBundlePath(), "ct-bundle-" + UUIDGenerator.shorty());
        folder.mkdirs();
        return folder;
    }

    private static ContentHandler handlerFor(final File bundleFolder) {
        if (APILocator.getPublisherAPI().getFilterDescriptorByKey("") == null) {
            new FilterDescriptorDataGen().clearFilterList(false).nextPersisted();
        }
        final PublisherConfig config = new PublisherConfig();
        config.setId(bundleFolder.getName() + ".tar.gz");
        return new ContentHandler(config);
    }

    /**
     * Writes the content XML for {@code source} the way the sender does, then replaces the item's
     * inode and identifier in it, as an edited bundle would.
     *
     * @param binaryValue if set, the file the binary field's value names in the XML
     */
    private static void writeContentXml(final File bundleFolder, final Contentlet source,
            final String inode, final String identifier, final File binaryValue) throws Exception {
        final File sourceBinary = source.getBinary(BINARY_VAR);
        final PushContentWrapper wrapper = new PushContentWrapper();
        wrapper.setContent(source);
        wrapper.setInfo(APILocator.getVersionableAPI()
                .getContentletVersionInfo(source.getIdentifier(), source.getLanguageId()).orElseThrow());
        wrapper.setId(APILocator.getIdentifierAPI().find(source.getIdentifier()));
        wrapper.setTags(new ArrayList<>());
        wrapper.setTree(new ArrayList<>());
        wrapper.setMultiTree(new ArrayList<>());
        wrapper.setCategories(new ArrayList<>());
        wrapper.setContentTags(new HashMap<>());
        wrapper.setBinariesMetadata(new HashMap<>());
        wrapper.setOperation(PushPublisherConfig.Operation.PUBLISH);
        wrapper.setLanguage(APILocator.getLanguageAPI().getLanguage(source.getLanguageId()));

        String xml = XStreamHandler.newXStreamInstance().toXML(wrapper);
        if (binaryValue != null) {
            xml = xml.replace(sourceBinary.getAbsolutePath(), binaryValue.getAbsolutePath());
        }
        xml = xml.replace(source.getInode(), inode).replace(source.getIdentifier(), identifier);
        FileUtils.writeStringToFile(new File(bundleFolder, "working/1/0-content.content.xml"), xml,
                StandardCharsets.UTF_8);
    }

}
