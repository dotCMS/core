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
import com.dotcms.datagen.CategoryDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldDataGen;
import com.dotcms.datagen.FilterDescriptorDataGen;
import com.dotcms.datagen.LanguageDataGen;
import com.dotcms.datagen.TestDataUtils;
import com.dotcms.datagen.VariantDataGen;
import com.dotcms.variant.model.Variant;
import com.dotcms.datagen.WorkflowActionClassDataGen;
import com.dotcms.datagen.WorkflowActionDataGen;
import com.dotcms.datagen.WorkflowDataGen;
import com.dotcms.datagen.WorkflowStepDataGen;
import com.dotcms.featureflag.FeatureFlagName;
import com.dotmarketing.portlets.contentlet.model.ContentletDependencies;
import com.dotmarketing.portlets.contentlet.model.ContentletVersionInfo;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.workflows.actionlet.CommentOnWorkflowActionlet;
import com.dotmarketing.portlets.workflows.actionlet.UnpublishContentActionlet;
import com.dotmarketing.portlets.workflows.actionlet.WorkFlowActionlet;
import com.dotmarketing.portlets.workflows.model.WorkflowActionletParameter;
import com.dotmarketing.portlets.workflows.model.WorkflowProcessor;
import com.dotmarketing.portlets.workflows.actionlet.PublishContentActionlet;
import com.dotmarketing.portlets.workflows.business.SystemWorkflowConstants;
import com.dotmarketing.portlets.workflows.business.WorkflowAPI;
import com.dotmarketing.portlets.workflows.business.WorkflowAPIOsgiService;
import com.dotmarketing.portlets.workflows.model.WorkflowAction;
import com.dotmarketing.portlets.workflows.model.WorkflowHistory;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClass;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClassParameter;
import com.dotmarketing.portlets.workflows.model.WorkflowComment;
import com.dotmarketing.portlets.workflows.model.WorkflowScheme;
import com.dotmarketing.portlets.workflows.model.WorkflowState;
import com.dotmarketing.portlets.workflows.model.WorkflowStep;
import com.dotmarketing.portlets.workflows.model.WorkflowTask;
import java.util.EnumSet;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import com.dotcms.enterprise.publishing.remote.bundler.ContentBundler;
import com.dotcms.publisher.pusher.wrapper.PushContentWorkflowWrapper;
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
import com.dotmarketing.portlets.categories.model.Category;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.tag.model.Tag;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.ConfigUtils;
import com.dotmarketing.util.InodeUtils;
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
        return new ContentHandler(handlerConfig(bundleFolder));
    }

    private static PublisherConfig handlerConfig(final File bundleFolder) {
        final PublisherConfig config = new PublisherConfig();
        config.setId(bundleFolder.getName() + ".tar.gz");
        return config;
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

    private static final String RECEIVER_WORKFLOW_FLAG =
            FeatureFlagName.FEATURE_FLAG_PUSH_PUBLISH_USE_DEFAULT_WORKFLOW_ON_RECEIVER;

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The receiver-side workflow flag is on, and the receiver holds a draft copy of
     * an item that the sender pushes as live.
     * Expected Result: The item is live and its workflow step is the one the content type's default
     * Publish action leads to (System Workflow: Published), instead of staying where it was.
     */
    @Test
    public void TEST_FLAG_ON_PUBLISHED_CONTENT_GETS_THE_DEFAULT_PUBLISH_STEP() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            assertNotEquals("The receiver copy must not start in the Published step",
                    SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));

            ingestWithFlag(true, item, true, false, PushPublisherConfig.Operation.PUBLISH);

            assertTrue("The item must be live", isLive(item));
            assertEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the receiver holds a live item in the Published step, and the
     * sender pushes it as not live.
     * Expected Result: The item is no longer live and its step is the one the default Unpublish
     * action leads to (System Workflow: Unpublished).
     */
    @Test
    public void TEST_FLAG_ON_UNPUBLISHED_CONTENT_GETS_THE_DEFAULT_UNPUBLISH_STEP() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            fire(item, SystemWorkflowConstants.WORKFLOW_PUBLISH_ACTION_ID);
            assertEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));

            ingestWithFlag(true, item, false, false, PushPublisherConfig.Operation.PUBLISH);

            assertFalse("The item must no longer be live", isLive(item));
            assertEquals(SystemWorkflowConstants.WORKFLOW_UNPUBLISHED_STEP_ID, stepIdOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, and the sender pushes an archived item; later the sender pushes
     * it again, no longer archived.
     * Expected Result: After the first push the item is archived and in the step the default Archive
     * action leads to; after the second it is not archived and in the step the default Unarchive
     * action leads to (System Workflow: Archived, then Unpublished).
     */
    @Test
    public void TEST_FLAG_ON_ARCHIVE_AND_UNARCHIVE_GET_THE_DEFAULT_STEPS() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            // a receiver item that has been through workflow, so the Archive action is offered
            fire(item, SystemWorkflowConstants.WORKFLOW_PUBLISH_ACTION_ID);

            ingestWithFlag(true, item, false, true, PushPublisherConfig.Operation.PUBLISH);

            assertTrue("The item must be archived", isArchived(item));
            assertEquals(SystemWorkflowConstants.WORKFLOW_ARCHIVE_STEP_ID, stepIdOf(item));

            ingestWithFlag(true, freshOf(item), false, false, PushPublisherConfig.Operation.PUBLISH);

            assertFalse("The item must no longer be archived", isArchived(item));
            assertEquals(SystemWorkflowConstants.WORKFLOW_UNPUBLISHED_STEP_ID, stepIdOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on and the content type's default Publish action carries a
     * Comment actionlet as well as the Publish one.
     * Expected Result: The item is live, in the step the action leads to, and the workflow comment
     * exists, proving every actionlet of the action ran.
     */
    @Test
    public void TEST_FLAG_ON_RUNS_ALL_THE_ACTIONLETS_OF_THE_DEFAULT_ACTION() throws Exception {
        final String marker = "pushed-" + UUIDGenerator.shorty();
        final WorkflowScheme scheme = new WorkflowDataGen().name("recv-" + UUIDGenerator.shorty()).nextPersisted();
        final WorkflowStep draft = new WorkflowStepDataGen(scheme.getId()).name("Draft").order(0).nextPersisted();
        final WorkflowStep live = new WorkflowStepDataGen(scheme.getId()).name("Live").order(1).nextPersisted();
        final WorkflowAction publish = new WorkflowActionDataGen(scheme.getId(), draft.getId())
                .name("Publish").nextStep(live.getId())
                .showOn(EnumSet.allOf(WorkflowState.class)).nextPersisted();
        new WorkflowActionClassDataGen(publish.getId()).actionClass(PublishContentActionlet.class)
                .order(0).nextPersisted();
        final WorkflowActionClass comment = new WorkflowActionClassDataGen(publish.getId())
                .actionClass(CommentOnWorkflowActionlet.class).order(1).nextPersisted();
        final WorkflowActionClassParameter commentText = new WorkflowActionClassParameter();
        commentText.setActionClassId(comment.getId());
        commentText.setKey("comment");
        commentText.setValue(marker);
        APILocator.getWorkflowAPI().saveWorkflowActionClassParameters(List.of(commentText),
                APILocator.systemUser());
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .workflowId(scheme.getId()).nextPersisted();
        try {
            // the data generator always adds the System Workflow; leave only the scheme under test
            APILocator.getWorkflowAPI().saveSchemeIdsForContentType(contentType, Set.of(scheme.getId()));
            APILocator.getWorkflowAPI().mapSystemActionToWorkflowActionForContentType(
                    WorkflowAPI.SystemAction.PUBLISH, publish, contentType);
            final Contentlet item = persistedDraft(contentType);

            ingestWithFlag(true, item, true, false, PushPublisherConfig.Operation.PUBLISH);

            assertTrue("The item must be live", isLive(item));
            assertEquals(live.getId(), stepIdOf(item));
            final WorkflowTask task = APILocator.getWorkflowAPI().findTaskByContentlet(freshOf(item));
            assertNotNull("The fired action must leave a workflow task", task);
            assertTrue("The Comment actionlet must have run",
                    APILocator.getWorkflowAPI().findWorkFlowComments(task).stream()
                            .map(WorkflowComment::getComment).anyMatch(c -> c.contains(marker)));
        } finally {
            ContentTypeDataGen.remove(contentType);
            WorkflowDataGen.remove(scheme);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on and the content type's default Publish action sets a field,
     * saves the content and publishes it, as an actionlet that generates tags or descriptions does.
     * Expected Result: The item is live on the version the workflow saved, with the field the
     * actionlet set: the receiver must not point back at the bundled version and lose it.
     */
    @Test
    public void TEST_FLAG_ON_KEEPS_THE_VERSION_SAVED_BY_AN_ACTIONLET_THAT_CHANGES_THE_CONTENT()
            throws Exception {
        final String generated = "generated-" + UUIDGenerator.shorty();
        final WorkflowScheme scheme = setTitleSaveAndPublishScheme(generated);
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .workflowId(scheme.getId()).nextPersisted();
        try {
            APILocator.getWorkflowAPI().saveSchemeIdsForContentType(contentType, Set.of(scheme.getId()));
            final WorkflowAction publish = publishActionOf(scheme);
            APILocator.getWorkflowAPI().mapSystemActionToWorkflowActionForContentType(
                    WorkflowAPI.SystemAction.PUBLISH, publish, contentType);
            final Contentlet item = persistedDraft(contentType);

            ingestWithFlag(true, item, true, false, PushPublisherConfig.Operation.PUBLISH);

            assertTrue("The item must be live", isLive(item));
            final Contentlet liveVersion = APILocator.getContentletAPI().find(
                    versionInfoOf(item).getLiveInode(), APILocator.systemUser(), false);
            assertEquals("The live version must carry what the actionlet set", generated,
                    liveVersion.getStringProperty("title"));
        } finally {
            ContentTypeDataGen.remove(contentType);
            WorkflowDataGen.remove(scheme);
        }
    }

    /**
     * Method to test: {@link ContentHandler#hasSameFieldValues(Contentlet, Contentlet)}
     * Given scenario: Two versions of an item whose only difference is the file in a binary field.
     * Expected Result: They are reported as different, so the receiver keeps the version a workflow
     * saved; identical versions are reported as the same.
     */
    @Test
    public void TEST_FLAG_ON_VERSIONS_WITH_A_DIFFERENT_BINARY_HAVE_DIFFERENT_FIELD_VALUES() throws Exception {
        final ContentType contentType = binaryContentType();
        try {
            final Contentlet first = persistedSource(contentType, "first file");
            final Contentlet longer = persistedSource(contentType, "a much longer second file");
            first.setStringProperty("title", "same");
            longer.setStringProperty("title", "same");
            final ContentHandler handler = new ContentHandler(new PublisherConfig());

            assertTrue("A version equals itself", handler.hasSameFieldValues(first, first));
            assertFalse("A different binary must make the versions differ",
                    handler.hasSameFieldValues(first, longer));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#hasSameFieldValues(Contentlet, Contentlet)}
     * Given scenario: Two versions of an item that differ only in the tags of a tag field.
     * Expected Result: They are reported as different.
     */
    @Test
    public void TEST_FLAG_ON_VERSIONS_WITH_DIFFERENT_TAGS_HAVE_DIFFERENT_FIELD_VALUES() throws Exception {
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .field(new FieldDataGen().type(TagField.class).velocityVarName("tags").next())
                .nextPersisted();
        try {
            final Contentlet first = new ContentletDataGen(contentType)
                    .setProperty("title", "same").setProperty("tags", "tag-a-" + UUIDGenerator.shorty())
                    .nextPersisted();
            final Contentlet second = new ContentletDataGen(contentType)
                    .setProperty("title", "same").setProperty("tags", "tag-b-" + UUIDGenerator.shorty())
                    .nextPersisted();
            final ContentHandler handler = new ContentHandler(new PublisherConfig());

            assertTrue("A version equals itself", handler.hasSameFieldValues(first, first));
            assertFalse("Different tags must make the versions differ",
                    handler.hasSameFieldValues(first, second));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#hasSameFieldValues(Contentlet, Contentlet)}
     * Given scenario: Two versions whose binaries have the same file name and the same size but
     * different bytes.
     * Expected Result: They are reported as different.
     */
    @Test
    public void TEST_FLAG_ON_VERSIONS_WITH_A_BINARY_OF_THE_SAME_NAME_AND_SIZE_BUT_OTHER_BYTES_DIFFER()
            throws Exception {
        final ContentType contentType = binaryContentType();
        try {
            final Contentlet first = persistedSource(contentType, "aaaa");
            final Contentlet second = persistedSource(contentType, "bbbb");
            first.setStringProperty("title", "same");
            second.setStringProperty("title", "same");

            assertFalse("Other bytes must make the versions differ",
                    new ContentHandler(new PublisherConfig()).hasSameFieldValues(first, second));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#hasSameFieldValues(Contentlet, Contentlet)}
     * Given scenario: Two versions that differ only in the category they are filed under.
     * Expected Result: They are reported as different.
     */
    @Test
    public void TEST_FLAG_ON_VERSIONS_WITH_DIFFERENT_CATEGORIES_HAVE_DIFFERENT_FIELD_VALUES() throws Exception {
        final String key = "cat" + UUIDGenerator.shorty().replace("-", "");
        final Category child1 = new CategoryDataGen().setCategoryName(key + "1").setKey(key + "1")
                .setCategoryVelocityVarName(key + "1").next();
        final Category child2 = new CategoryDataGen().setCategoryName(key + "2").setKey(key + "2")
                .setCategoryVelocityVarName(key + "2").next();
        final Category parent = new CategoryDataGen().setCategoryName(key).setKey(key)
                .setCategoryVelocityVarName(key).children(child1, child2).nextPersisted();
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .addCategory(parent).nextPersisted();
        try {
            final Category saved1 = APILocator.getCategoryAPI().findByKey(key + "1", APILocator.systemUser(), false);
            final Category saved2 = APILocator.getCategoryAPI().findByKey(key + "2", APILocator.systemUser(), false);
            final Contentlet first = new ContentletDataGen(contentType).setProperty("title", "same")
                    .addCategory(saved1).nextPersisted();
            final Contentlet second = new ContentletDataGen(contentType).setProperty("title", "same")
                    .addCategory(saved2).nextPersisted();
            final ContentHandler handler = new ContentHandler(new PublisherConfig());

            assertTrue("A version equals itself", handler.hasSameFieldValues(first, first));
            assertFalse("Different categories must make the versions differ",
                    handler.hasSameFieldValues(first, second));
        } finally {
            ContentTypeDataGen.remove(contentType);
            CategoryDataGen.delete(parent, true);
        }
    }

    /**
     * Method to test: {@link ContentHandler#hasSameFieldValues(Contentlet, Contentlet)}
     * Given scenario: Two versions that differ only in the value of a hidden field.
     * Expected Result: They are reported as different.
     */
    @Test
    public void TEST_FLAG_ON_VERSIONS_WITH_A_DIFFERENT_HIDDEN_FIELD_HAVE_DIFFERENT_FIELD_VALUES() throws Exception {
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .field(new FieldDataGen().type(com.dotcms.contenttype.model.field.HiddenField.class)
                        .velocityVarName("secret").next())
                .nextPersisted();
        try {
            final Contentlet first = new ContentletDataGen(contentType).setProperty("title", "same")
                    .setProperty("secret", "one").nextPersisted();
            final Contentlet second = new ContentletDataGen(contentType).setProperty("title", "same")
                    .setProperty("secret", "two").nextPersisted();
            final ContentHandler handler = new ContentHandler(new PublisherConfig());

            assertTrue("A version equals itself", handler.hasSameFieldValues(first, first));
            assertFalse("A different hidden value must make the versions differ",
                    handler.hasSameFieldValues(first, second));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#hasSameFieldValues(Contentlet, Contentlet)}
     * Given scenario: One version has no value in a text field and the other holds the text "null".
     * Expected Result: They are reported as different.
     */
    @Test
    public void TEST_FLAG_ON_AN_EMPTY_FIELD_AND_THE_TEXT_NULL_HAVE_DIFFERENT_FIELD_VALUES() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet empty = new ContentletDataGen(contentType).nextPersisted();
            final Contentlet text = new ContentletDataGen(contentType).setProperty("title", "null").nextPersisted();

            assertFalse("A missing value and the text null must differ",
                    new ContentHandler(new PublisherConfig()).hasSameFieldValues(empty, text));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on and the sender pushes the removal of an item that deletes it
     * on the receiver (not an archive).
     * Expected Result: The item is destroyed exactly as without the flag, with no error.
     */
    @Test
    public void TEST_FLAG_ON_DESTROY_REMOVAL_IS_UNCHANGED() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);

            ingestWithFlag(true, item, false, false, PushPublisherConfig.Operation.UNPUBLISH);

            assertFalse("The item must be gone from the receiver",
                    APILocator.getContentletAPI().isContentlet(item.getInode()));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on and a bundle publishes one item; the receiver also holds a
     * sibling of the same content type and an item of another content type, none of them in the
     * bundle.
     * Expected Result: The siblings keep their state and their workflow step.
     */
    @Test
    public void TEST_FLAG_ON_ITEMS_NOT_IN_THE_BUNDLE_ARE_UNTOUCHED() throws Exception {
        final ContentType contentType = titleContentType();
        final ContentType otherType = titleContentType();
        try {
            final Contentlet pushed = persistedDraft(contentType);
            final Contentlet sibling = persistedDraft(contentType);
            final Contentlet other = persistedDraft(otherType);
            final String siblingStep = stepIdOf(sibling);
            final String otherStep = stepIdOf(other);

            ingestWithFlag(true, pushed, true, false, PushPublisherConfig.Operation.PUBLISH);

            assertTrue(isLive(pushed));
            assertFalse(isLive(sibling));
            assertFalse(isLive(other));
            assertEquals(siblingStep, stepIdOf(sibling));
            assertEquals(otherStep, stepIdOf(other));
        } finally {
            ContentTypeDataGen.remove(contentType);
            ContentTypeDataGen.remove(otherType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the receiver holds a version of the item in another language,
     * and a bundle publishes only the default-language version.
     * Expected Result: The other-language version keeps its state and its workflow step.
     */
    @Test
    public void TEST_FLAG_ON_ANOTHER_LANGUAGE_OF_THE_SAME_ITEM_IS_UNTOUCHED() throws Exception {
        final ContentType contentType = titleContentType();
        final Language otherLanguage = new LanguageDataGen().nextPersisted();
        try {
            final Contentlet pushed = persistedDraft(contentType);
            final Contentlet checkout = APILocator.getContentletAPI().checkout(pushed.getInode(),
                    APILocator.systemUser(), false);
            checkout.setLanguageId(otherLanguage.getId());
            final Contentlet translation = APILocator.getContentletAPI().checkin(checkout,
                    APILocator.systemUser(), false);
            final String translationStep = stepIdOf(translation);

            ingestWithFlag(true, pushed, true, false, PushPublisherConfig.Operation.PUBLISH);

            assertTrue(isLive(pushed));
            assertFalse("The other language must not be published", isLive(translation));
            assertEquals(translationStep, stepIdOf(translation));
        } finally {
            ContentTypeDataGen.remove(contentType);
            LanguageDataGen.remove(otherLanguage);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the receiver holds an item that is not live, and the sender
     * pushes it as not live as well.
     * Expected Result: No default action is fired, no warning is logged, and the state and the
     * workflow step do not change.
     */
    @Test
    public void TEST_FLAG_ON_UNPUBLISH_OF_AN_ITEM_NOT_LIVE_ON_THE_RECEIVER_IS_QUIET() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String startingStep = stepIdOf(item);

            final List<String> warnings = ingestCapturingWarnings(item, false, false);

            assertFalse(isLive(item));
            assertEquals("The step must not move", startingStep, stepIdOf(item));
            assertTrue("No warning is expected. Captured: " + warnings, warnings.isEmpty());
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the receiver holds a live default version of an item and a
     * live version of it in another variant, and the sender pushes the variant as not live.
     * Expected Result: Only the variant is unpublished; the default version stays live. (The
     * workflow step is not asserted: a workflow task belongs to the item and language, so the
     * variants share it.)
     */
    @Test
    public void TEST_FLAG_ON_UNPUBLISH_OF_A_VARIANT_LEAVES_THE_DEFAULT_VARIANT_UNTOUCHED()
            throws Exception {
        final ContentType contentType = titleContentType();
        final Variant variant = new VariantDataGen().nextPersisted();
        try {
            final Contentlet item = persistedDraft(contentType);
            fire(item, SystemWorkflowConstants.WORKFLOW_PUBLISH_ACTION_ID);
            final Contentlet variantVersion = ContentletDataGen.createNewVersion(item, variant, null);
            APILocator.getContentletAPI().publish(variantVersion, APILocator.systemUser(), false);

            ingestWithFlag(true, variantVersion, false, false, PushPublisherConfig.Operation.PUBLISH);

            assertTrue("The default variant must stay live", isLive(item));
            assertFalse("The variant must be unpublished", UtilMethods.isSet(
                    APILocator.getVersionableAPI().getContentletVersionInfo(item.getIdentifier(),
                            variantVersion.getLanguageId(), variant.name()).orElseThrow()
                            .getLiveInode()));
        } finally {
            ContentTypeDataGen.remove(contentType);
            APILocator.getVariantAPI().archive(variant.name());
            APILocator.getVariantAPI().delete(variant.name());
        }
    }

    /**
     * A content type with a title field, on the default (System) workflow scheme.
     */
    private static ContentType titleContentType() {
        return new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .nextPersisted();
    }

    /**
     * A saved, not published item: what a receiver holds before a bundle changes its state.
     */
    private static Contentlet persistedDraft(final ContentType contentType) {
        return new ContentletDataGen(contentType)
                .setProperty("title", "receiver item " + UUIDGenerator.shorty()).nextPersisted();
    }

    private static Contentlet freshOf(final Contentlet item) throws Exception {
        return APILocator.getContentletAPI().findContentletByIdentifier(item.getIdentifier(), false,
                item.getLanguageId(), APILocator.systemUser(), false);
    }

    private static String stepIdOf(final Contentlet item) throws Exception {
        return APILocator.getWorkflowAPI().findStepByContentlet(freshOf(item)).getId();
    }

    private static boolean isLive(final Contentlet item) throws Exception {
        return freshOf(item).isLive();
    }

    private static boolean isArchived(final Contentlet item) throws Exception {
        return freshOf(item).isArchived();
    }

    private static void fire(final Contentlet item, final String workflowActionId) throws Exception {
        APILocator.getWorkflowAPI().fireContentWorkflow(freshOf(item),
                new ContentletDependencies.Builder().modUser(APILocator.systemUser())
                        .workflowActionId(workflowActionId).build());
    }

    /**
     * Ingests a bundle that carries {@code item} in the given state, with the receiver-side workflow
     * flag set to {@code flag} for the duration of the call.
     */
    private static void ingestWithFlag(final boolean flag, final Contentlet item, final boolean live,
            final boolean archived, final PushPublisherConfig.Operation operation) throws Exception {
        ingestWithFlag(flag, item, live, archived, operation, null, null);
    }

    /**
     * Same as above, but the bundle's version info carries the given working and live inodes when
     * they are not {@code null}, as the sender sends them when the receiver's own versions differ.
     */
    private static void ingestWithFlag(final boolean flag, final Contentlet item, final boolean live,
            final boolean archived, final PushPublisherConfig.Operation operation,
            final String workingInode, final String liveInode) throws Exception {
        final File bundleFolder = newBundleFolder();
        final boolean previous = Config.getBooleanProperty(RECEIVER_WORKFLOW_FLAG, false);
        try {
            writeStateBundle(bundleFolder, item, live, archived, operation, workingInode, liveInode);
            new File(bundleFolder, "assets").mkdirs();
            Config.setProperty(RECEIVER_WORKFLOW_FLAG, flag);
            handlerFor(bundleFolder).handle(bundleFolder);
        } finally {
            Config.setProperty(RECEIVER_WORKFLOW_FLAG, previous);
            FileUtils.deleteQuietly(bundleFolder);
        }
    }

    /**
     * Writes the content XML for {@code source} the way the sender does, with its version info set
     * to the given state. The version info is a copy: the one the API returns is cached.
     */
    private static void writeStateBundle(final File bundleFolder, final Contentlet source,
            final boolean live, final boolean archived, final PushPublisherConfig.Operation operation)
            throws Exception {
        writeStateBundle(bundleFolder, source, live, archived, operation, null, null);
    }

    /**
     * Same as above, but the version info carries the given working and live inodes when they are
     * not {@code null}, as a sender that holds a newer draft would send them.
     */
    private static void writeStateBundle(final File bundleFolder, final Contentlet source,
            final boolean live, final boolean archived, final PushPublisherConfig.Operation operation,
            final String workingInode, final String liveInode) throws Exception {
        writeStateBundle(bundleFolder, "0-content.content.xml", source, live, archived, operation,
                workingInode, liveInode);
    }

    /**
     * Same as above, writing the content file under the given name, so a bundle can hold several.
     */
    private static void writeStateBundle(final File bundleFolder, final String fileName,
            final Contentlet source, final boolean live, final boolean archived,
            final PushPublisherConfig.Operation operation, final String workingInode,
            final String liveInode) throws Exception {
        final ContentletVersionInfo stored = APILocator.getVersionableAPI()
                .getContentletVersionInfo(source.getIdentifier(), source.getLanguageId(),
                        source.getVariantId()).orElseThrow();
        final ContentletVersionInfo info = new ContentletVersionInfo();
        info.setIdentifier(stored.getIdentifier());
        info.setLang(stored.getLang());
        info.setVariant(stored.getVariant());
        info.setWorkingInode(null != workingInode ? workingInode : stored.getWorkingInode());
        info.setLiveInode(null != liveInode ? liveInode : (live ? stored.getWorkingInode() : null));
        info.setDeleted(archived);
        info.setVersionTs(stored.getVersionTs());
        final PushContentWrapper wrapper = new PushContentWrapper();
        wrapper.setContent(source);
        wrapper.setInfo(info);
        wrapper.setId(APILocator.getIdentifierAPI().find(source.getIdentifier()));
        wrapper.setTags(new ArrayList<>());
        wrapper.setTree(new ArrayList<>());
        wrapper.setMultiTree(new ArrayList<>());
        wrapper.setCategories(new ArrayList<>());
        wrapper.setContentTags(new HashMap<>());
        wrapper.setBinariesMetadata(new HashMap<>());
        wrapper.setOperation(operation);
        wrapper.setLanguage(APILocator.getLanguageAPI().getLanguage(source.getLanguageId()));
        FileUtils.writeStringToFile(new File(bundleFolder, "working/1/" + fileName),
                XStreamHandler.newXStreamInstance().toXML(wrapper), StandardCharsets.UTF_8);
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)} followed by
     * {@link ContentWorkflowHandler#handle(File)}, as {@code BundlePublisher} runs them.
     * Given scenario: The flag is on and the bundle carries the item as live together with its
     * workflow task, which holds the step the sender had it in (not the Published step).
     * Expected Result: The item is live and ends in the Published step the default Publish action
     * leads to: importing the bundled task must not put it back in the sender's step.
     */
    @Test
    public void TEST_FLAG_ON_BUNDLED_TASK_DOES_NOT_UNDO_THE_DEFAULT_STEP() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String senderStep = stepIdOf(item);
            assertNotEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, senderStep);

            ingestWithTask(item, true, senderStep);

            assertTrue("The item must be live", isLive(item));
            assertEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)} followed by
     * {@link ContentWorkflowHandler#handle(File)}.
     * Given scenario: The flag is on, the default Publish action leads back to the step the item is
     * already in, and the bundled task holds the step the sender had it in.
     * Expected Result: The item is live and stays in its step: an action that returns to the same
     * step still counts as fired, so the bundled step does not overwrite it.
     */
    @Test
    public void TEST_FLAG_ON_BUNDLED_TASK_DOES_NOT_UNDO_A_SELF_TRANSITION() throws Exception {
        final WorkflowScheme scheme = new WorkflowDataGen().name("recv-" + UUIDGenerator.shorty()).nextPersisted();
        final WorkflowStep draft = new WorkflowStepDataGen(scheme.getId()).name("Draft").order(0).nextPersisted();
        final WorkflowStep other = new WorkflowStepDataGen(scheme.getId()).name("Other").order(1).nextPersisted();
        final WorkflowAction publish = new WorkflowActionDataGen(scheme.getId(), draft.getId())
                .name("Publish").nextStep(draft.getId())
                .showOn(EnumSet.allOf(WorkflowState.class)).nextPersisted();
        new WorkflowActionClassDataGen(publish.getId()).actionClass(PublishContentActionlet.class)
                .order(0).nextPersisted();
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .workflowId(scheme.getId()).nextPersisted();
        try {
            APILocator.getWorkflowAPI().saveSchemeIdsForContentType(contentType, Set.of(scheme.getId()));
            APILocator.getWorkflowAPI().mapSystemActionToWorkflowActionForContentType(
                    WorkflowAPI.SystemAction.PUBLISH, publish, contentType);
            final Contentlet item = persistedDraft(contentType);
            assertEquals(draft.getId(), stepIdOf(item));

            ingestWithTask(item, true, other.getId());

            assertTrue("The item must be live", isLive(item));
            assertEquals(draft.getId(), stepIdOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
            WorkflowDataGen.remove(scheme);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)} followed by
     * {@link ContentWorkflowHandler#handle(File)}.
     * Given scenario: The flag is on and the sender pushes a draft-only copy (not live) with its
     * workflow task in the Published step, so no default action fires on the receiver.
     * Expected Result: The bundled step is imported as it is without the flag: the receiver's step
     * is only kept when a default action moved it.
     */
    @Test
    public void TEST_FLAG_ON_BUNDLED_TASK_STEP_IS_IMPORTED_WHEN_NO_ACTION_FIRED() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            assertNotEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));

            ingestWithTask(item, false, SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID);

            assertFalse("The item must stay a draft", isLive(item));
            assertEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Ingests, with the flag on, a bundle that carries {@code item} in the given state together
     * with its workflow task in step {@code taskStep}, running the content handler and then the
     * workflow handler as {@code BundlePublisher} does.
     */
    private static void ingestWithTask(final Contentlet item, final boolean live,
            final String taskStep) throws Exception {
        ingestWithTask(item, live, taskStep, null, null);
    }

    private static void ingestWithTask(final Contentlet item, final boolean live,
            final String taskStep, final String workingInode, final String liveInode) throws Exception {
        final File bundleFolder = newBundleFolder();
        final boolean previous = Config.getBooleanProperty(RECEIVER_WORKFLOW_FLAG, false);
        try {
            final WorkflowTask receiverTask =
                    APILocator.getWorkflowAPI().findTaskByContentlet(freshOf(item));
            final WorkflowTask bundledTask = new WorkflowTask();
            bundledTask.setId(receiverTask.getId());
            bundledTask.setWebasset(item.getIdentifier());
            bundledTask.setLanguageId(item.getLanguageId());
            bundledTask.setStatus(taskStep);
            bundledTask.setAssignedTo(receiverTask.getAssignedTo());
            bundledTask.setCreatedBy(receiverTask.getCreatedBy());
            bundledTask.setCreationDate(receiverTask.getCreationDate());
            bundledTask.setModDate(new Date());
            bundledTask.setTitle(receiverTask.getTitle());
            final PushContentWorkflowWrapper taskWrapper = new PushContentWorkflowWrapper();
            taskWrapper.setTask(bundledTask);
            taskWrapper.setHistory(new ArrayList<>());
            taskWrapper.setComments(new ArrayList<>());

            writeStateBundle(bundleFolder, item, live, false, PushPublisherConfig.Operation.PUBLISH,
                    workingInode, liveInode);
            new File(bundleFolder, "assets").mkdirs();
            FileUtils.writeStringToFile(new File(bundleFolder, "working/1/" + item.getLanguageId()
                    + "/" + item.getIdentifier() + ContentBundler.CONTENT_WORKFLOW_EXTENSION),
                    XStreamHandler.newXStreamInstance().toXML(taskWrapper), StandardCharsets.UTF_8);

            Config.setProperty(RECEIVER_WORKFLOW_FLAG, true);
            handlerFor(bundleFolder).handle(bundleFolder);
            new ContentWorkflowHandler(handlerConfig(bundleFolder)).handle(bundleFolder);
        } finally {
            Config.setProperty(RECEIVER_WORKFLOW_FLAG, previous);
            FileUtils.deleteQuietly(bundleFolder);
        }
    }

    /** Counts how many times the workflow runs it, so a test can tell whether an action fired. */
    public static class CountingActionlet extends WorkFlowActionlet {
        static final java.util.concurrent.atomic.AtomicInteger RUNS =
                new java.util.concurrent.atomic.AtomicInteger();

        @Override
        public List<WorkflowActionletParameter> getParameters() {
            return new ArrayList<>();
        }

        @Override
        public String getName() {
            return "Counting actionlet";
        }

        @Override
        public String getHowTo() {
            return "Counts its runs";
        }

        @Override
        public void executeAction(final WorkflowProcessor processor,
                final Map<String, WorkflowActionClassParameter> params) {
            RUNS.incrementAndGet();
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the content type's default Unpublish action carries a Comment
     * actionlet, and the sender pushes the removal that deletes (not archives) an item the receiver
     * holds live.
     * Expected Result: The item is destroyed and the Comment actionlet never ran: no default
     * workflow action is fired for the unpublish that precedes the destroy.
     */
    @Test
    public void TEST_FLAG_ON_DESTROY_OF_A_LIVE_ITEM_DOES_NOT_FIRE_WORKFLOW() throws Exception {
        ((WorkflowAPIOsgiService) APILocator.getWorkflowAPI()).addActionlet(CountingActionlet.class);
        CountingActionlet.RUNS.set(0);
        final WorkflowScheme scheme = new WorkflowDataGen().name("recv-" + UUIDGenerator.shorty()).nextPersisted();
        final WorkflowStep draft = new WorkflowStepDataGen(scheme.getId()).name("Draft").order(0).nextPersisted();
        final WorkflowStep live = new WorkflowStepDataGen(scheme.getId()).name("Live").order(1).nextPersisted();
        final WorkflowAction unpublish = new WorkflowActionDataGen(scheme.getId(), draft.getId())
                .name("Unpublish").nextStep(draft.getId())
                .showOn(EnumSet.allOf(WorkflowState.class)).nextPersisted();
        new WorkflowActionClassDataGen(unpublish.getId()).actionClass(UnpublishContentActionlet.class)
                .order(0).nextPersisted();
        new WorkflowActionClassDataGen(unpublish.getId()).actionClass(CountingActionlet.class)
                .order(1).nextPersisted();
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .workflowId(scheme.getId()).nextPersisted();
        try {
            APILocator.getWorkflowAPI().saveSchemeIdsForContentType(contentType, Set.of(scheme.getId()));
            APILocator.getWorkflowAPI().mapSystemActionToWorkflowActionForContentType(
                    WorkflowAPI.SystemAction.UNPUBLISH, unpublish, contentType);
            final Contentlet item = persistedDraft(contentType);
            APILocator.getContentletAPI().publish(freshOf(item), APILocator.systemUser(), false);
            assertTrue("The item must start live", isLive(item));

            ingestWithFlag(true, item, false, false, PushPublisherConfig.Operation.UNPUBLISH);

            assertFalse("The item must be gone from the receiver",
                    APILocator.getContentletAPI().isContentlet(item.getInode()));
            assertEquals("The default Unpublish action must not have run", 0,
                    CountingActionlet.RUNS.get());
        } finally {
            ContentTypeDataGen.remove(contentType);
            WorkflowDataGen.remove(scheme);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is not set (its default) and the sender pushes a live, then an
     * unpublished, then an archived version of a receiver item.
     * Expected Result: The state follows each push as it always did, and the workflow step never
     * moves: no workflow action is fired.
     */
    @Test
    public void TEST_FLAG_OFF_LEAVES_THE_WORKFLOW_STEP_UNTOUCHED() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String startingStep = stepIdOf(item);

            ingestWithFlag(false, item, true, false, PushPublisherConfig.Operation.PUBLISH);
            assertTrue("The item must be live", isLive(item));
            assertEquals(startingStep, stepIdOf(item));

            ingestWithFlag(false, freshOf(item), false, false, PushPublisherConfig.Operation.PUBLISH);
            assertFalse("The item must no longer be live", isLive(item));
            assertEquals(startingStep, stepIdOf(item));

            ingestWithFlag(false, freshOf(item), false, true, PushPublisherConfig.Operation.PUBLISH);
            assertTrue("The item must be archived", isArchived(item));
            assertEquals(startingStep, stepIdOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, and the content type's workflow scheme has no default
     * action mapped to Publish.
     * Expected Result: The item is still published directly, its step does not move, and a warning
     * that names the item and the Publish action is logged.
     */
    @Test
    public void TEST_FLAG_ON_WITHOUT_A_DEFAULT_ACTION_FALLS_BACK_WITH_A_WARNING() throws Exception {
        final WorkflowScheme scheme = new WorkflowDataGen().name("recv-" + UUIDGenerator.shorty()).nextPersisted();
        final WorkflowStep draft = new WorkflowStepDataGen(scheme.getId()).name("Draft").order(0).nextPersisted();
        final WorkflowStep live = new WorkflowStepDataGen(scheme.getId()).name("Live").order(1).nextPersisted();
        final WorkflowAction publish = new WorkflowActionDataGen(scheme.getId(), draft.getId())
                .name("Publish").nextStep(live.getId())
                .showOn(EnumSet.allOf(WorkflowState.class)).nextPersisted();
        new WorkflowActionClassDataGen(publish.getId()).actionClass(PublishContentActionlet.class)
                .order(0).nextPersisted();
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .workflowId(scheme.getId()).nextPersisted();
        try {
            // only the scheme under test, and no system action mapped to its Publish action
            APILocator.getWorkflowAPI().saveSchemeIdsForContentType(contentType, Set.of(scheme.getId()));
            final Contentlet item = persistedDraft(contentType);
            final String startingStep = stepIdOf(item);

            final List<String> warnings = ingestCapturingWarnings(item, true, false);

            assertTrue("The item must still be published", isLive(item));
            assertEquals("The step must not move", startingStep, stepIdOf(item));
            assertWarned(warnings, item, "PUBLISH");
        } finally {
            ContentTypeDataGen.remove(contentType);
            WorkflowDataGen.remove(scheme);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, and the receiver item sits in a step the default Archive
     * action is not offered from (System Workflow: New, before any workflow action has run).
     * Expected Result: The item is still archived directly, its step does not move, and a warning
     * that names the item and the Archive action is logged.
     */
    @Test
    public void TEST_FLAG_ON_ACTION_NOT_AVAILABLE_FROM_THE_CURRENT_STEP_FALLS_BACK_WITH_A_WARNING()
            throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String startingStep = stepIdOf(item);

            final List<String> warnings = ingestCapturingWarnings(item, false, true);

            assertTrue("The item must still be archived", isArchived(item));
            assertEquals("The step must not move", startingStep, stepIdOf(item));
            assertWarned(warnings, item, "ARCHIVE");
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Ingests a bundle with the flag on and returns the warnings {@link ContentHandler} logged.
     */
    private static List<String> ingestCapturingWarnings(final Contentlet item, final boolean live,
            final boolean archived) throws Exception {
        final org.apache.logging.log4j.core.Logger handlerLogger =
                (org.apache.logging.log4j.core.Logger) LogManager.getLogger(ContentHandler.class);
        final WarningCapture capture = new WarningCapture();
        capture.start();
        handlerLogger.addAppender(capture);
        try {
            ingestWithFlag(true, item, live, archived, PushPublisherConfig.Operation.PUBLISH);
            return new ArrayList<>(capture.warnings);
        } finally {
            handlerLogger.removeAppender(capture);
            capture.stop();
        }
    }

    private static void assertWarned(final List<String> warnings, final Contentlet item,
            final String action) {
        assertTrue("A warning naming the content and " + action + " must be logged. Captured: " + warnings,
                warnings.stream().anyMatch(w -> w.contains(item.getIdentifier()) && w.contains(action)));
    }

    /** Collects the formatted message of every WARN event logged to the logger it is added to. */
    private static final class WarningCapture extends AbstractAppender {

        private final List<String> warnings = new CopyOnWriteArrayList<>();

        private WarningCapture() {
            super("ContentHandlerTestWarningCapture", null, null, true, Property.EMPTY_ARRAY);
        }

        @Override
        public void append(final LogEvent event) {
            if (Level.WARN.equals(event.getLevel())) {
                warnings.add(event.getMessage().getFormattedMessage());
            }
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the content type's default Publish action (with a Comment
     * actionlet) is offered only from its first step, and the same bundle is delivered twice.
     * Expected Result: The second delivery ends with the same state and step as the first, with no
     * error, and does not run the actionlets again (still one comment): the receiver already holds
     * that live version, so no publish is issued and no warning is logged.
     */
    @Test
    public void TEST_FLAG_ON_REDELIVERY_OF_THE_SAME_LIVE_VERSION_DOES_NOT_RUN_THE_ACTIONLETS_AGAIN()
            throws Exception {
        final String marker = "pushed-" + UUIDGenerator.shorty();
        final WorkflowScheme scheme = new WorkflowDataGen().name("recv-" + UUIDGenerator.shorty()).nextPersisted();
        final WorkflowStep draft = new WorkflowStepDataGen(scheme.getId()).name("Draft").order(0).nextPersisted();
        final WorkflowStep live = new WorkflowStepDataGen(scheme.getId()).name("Live").order(1).nextPersisted();
        final WorkflowAction publish = new WorkflowActionDataGen(scheme.getId(), draft.getId())
                .name("Publish").nextStep(live.getId())
                .showOn(EnumSet.allOf(WorkflowState.class)).nextPersisted();
        new WorkflowActionClassDataGen(publish.getId()).actionClass(PublishContentActionlet.class)
                .order(0).nextPersisted();
        final WorkflowActionClass comment = new WorkflowActionClassDataGen(publish.getId())
                .actionClass(CommentOnWorkflowActionlet.class).order(1).nextPersisted();
        final WorkflowActionClassParameter commentText = new WorkflowActionClassParameter();
        commentText.setActionClassId(comment.getId());
        commentText.setKey("comment");
        commentText.setValue(marker);
        APILocator.getWorkflowAPI().saveWorkflowActionClassParameters(List.of(commentText),
                APILocator.systemUser());
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .workflowId(scheme.getId()).nextPersisted();
        try {
            APILocator.getWorkflowAPI().saveSchemeIdsForContentType(contentType, Set.of(scheme.getId()));
            APILocator.getWorkflowAPI().mapSystemActionToWorkflowActionForContentType(
                    WorkflowAPI.SystemAction.PUBLISH, publish, contentType);
            final Contentlet item = persistedDraft(contentType);

            ingestWithFlag(true, item, true, false, PushPublisherConfig.Operation.PUBLISH);
            assertEquals(live.getId(), stepIdOf(item));
            assertEquals(1, commentsWith(item, marker));

            final List<String> warnings = ingestCapturingWarnings(freshOf(item), true, false);

            assertTrue("The item must stay live", isLive(item));
            assertEquals("The step must not change", live.getId(), stepIdOf(item));
            assertEquals("The actionlets must not run again", 1, commentsWith(item, marker));
            assertTrue("Nothing is published, so nothing is warned about. Captured: " + warnings,
                    warnings.isEmpty());
        } finally {
            ContentTypeDataGen.remove(contentType);
            WorkflowDataGen.remove(scheme);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the content type uses the System Workflow, and the same
     * publish bundle is delivered twice.
     * Expected Result: Whether or not the Publish action is offered again, the item ends live in the
     * same step as after the first delivery, with no error.
     */
    @Test
    public void TEST_FLAG_ON_REDELIVERY_LEAVES_THE_STATE_AND_STEP_UNCHANGED() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);

            ingestWithFlag(true, item, true, false, PushPublisherConfig.Operation.PUBLISH);
            final String stepAfterFirst = stepIdOf(item);
            assertEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepAfterFirst);

            ingestWithFlag(true, freshOf(item), true, false, PushPublisherConfig.Operation.PUBLISH);

            assertTrue("The item must stay live", isLive(item));
            assertEquals(stepAfterFirst, stepIdOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)} followed by
     * {@link ContentWorkflowHandler#handle(File)}.
     * Given scenario: The flag is on and the same live version is delivered twice, each time with
     * a bundled task holding the step the sender had it in (not the Published step).
     * Expected Result: The second delivery publishes nothing, so the item stays in the Published
     * step the first one left it in: importing the bundled task must not move it back.
     */
    @Test
    public void TEST_FLAG_ON_REDELIVERY_WITH_A_BUNDLED_TASK_KEEPS_THE_RECEIVER_STEP() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String senderStep = stepIdOf(item);

            ingestWithTask(item, true, senderStep);
            assertEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));

            ingestWithTask(freshOf(item), true, senderStep);

            assertTrue("The item must stay live", isLive(item));
            assertEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the receiver holds a variant of the item live but not its
     * default variant, and the sender pushes that same live version of the variant.
     * Expected Result: Nothing is published again, so no default action fires: the workflow
     * history of the item does not grow.
     */
    @Test
    public void TEST_FLAG_ON_REDELIVERY_OF_A_LIVE_VARIANT_PUBLISHES_NOTHING() throws Exception {
        final ContentType contentType = titleContentType();
        final Variant variant = new VariantDataGen().nextPersisted();
        try {
            final Contentlet item = persistedDraft(contentType);
            final Contentlet variantVersion = ContentletDataGen.createNewVersion(item, variant, null);
            variantVersion.setProperty(Contentlet.DISABLE_WORKFLOW, true);
            APILocator.getContentletAPI().publish(variantVersion, APILocator.systemUser(), false);
            final int historyBefore = historySizeOf(item);

            ingestWithFlag(true, variantVersion, true, false, PushPublisherConfig.Operation.PUBLISH);

            assertEquals(historyBefore, historySizeOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
            APILocator.getVariantAPI().archive(variant.name());
            APILocator.getVariantAPI().delete(variant.name());
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)} followed by
     * {@link ContentWorkflowHandler#handle(File)}.
     * Given scenario: The flag is on, the receiver holds a live version in the Published step, and
     * the sender pushes the same live version together with a newer draft and its task, which holds
     * the step the sender has the draft in.
     * Expected Result: The newer draft is not a redelivery, so the bundled step is imported.
     */
    @Test
    public void TEST_FLAG_ON_A_NEWER_DRAFT_WITH_THE_SAME_LIVE_VERSION_IMPORTS_THE_BUNDLED_STEP()
            throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String senderStep = stepIdOf(item);
            ingestWithTask(item, true, senderStep);
            assertEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));

            final Contentlet liveVersion = freshOf(item);
            // a newer draft the sender has and the receiver has never stored: an inode of its own
            final Contentlet draft = new Contentlet(liveVersion);
            draft.setInode(UUIDGenerator.generateUuid());

            ingestWithTask(draft, true, senderStep, draft.getInode(), liveVersion.getInode());

            assertEquals(senderStep, stepIdOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the content type uses the System Workflow, whose default
     * Publish action saves a new version of the item on the receiver, and the same live version is
     * delivered a second time (the bundle still carries the sender's inodes).
     * Expected Result: The second delivery fires nothing: the receiver gains no version and no
     * workflow history entry (AC-006).
     */
    @Test
    public void TEST_FLAG_ON_REDELIVERY_ON_THE_SYSTEM_WORKFLOW_FIRES_NOTHING_AGAIN() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String sentInode = item.getInode();

            ingestWithFlag(true, item, true, false, PushPublisherConfig.Operation.PUBLISH);
            final int versionsAfterFirst = versionsOf(item);
            final int historyAfterFirst = historySizeOf(item);
            assertEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));

            ingestWithFlag(true, item, true, false, PushPublisherConfig.Operation.PUBLISH,
                    sentInode, sentInode);

            assertTrue("The item must stay live", isLive(item));
            assertEquals("No new version must be saved", versionsAfterFirst, versionsOf(item));
            assertEquals("No action must fire", historyAfterFirst, historySizeOf(item));
            assertEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the content type uses the System Workflow, and a draft that
     * the receiver stored earlier (while it held an older live version) is published on the sender
     * without a new version, so the bundle carries the same inode as the earlier draft push.
     * Expected Result: The default Publish action fires: the item is Published and live on the
     * version just delivered. Having stored the inode before must not make it a redelivery.
     */
    @Test
    public void TEST_FLAG_ON_A_STORED_DRAFT_PUBLISHED_WITHOUT_A_NEW_VERSION_FIRES_PUBLISH()
            throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String liveInode = item.getInode();
            ingestWithFlag(true, item, true, false, PushPublisherConfig.Operation.PUBLISH);

            final Contentlet draft = new Contentlet(freshOf(item));
            draft.setInode(UUIDGenerator.generateUuid());
            ingestWithFlag(true, draft, false, false, PushPublisherConfig.Operation.PUBLISH,
                    draft.getInode(), liveInode);
            final int historyBefore = historySizeOf(item);

            ingestWithFlag(true, draft, true, false, PushPublisherConfig.Operation.PUBLISH,
                    draft.getInode(), draft.getInode());

            assertEquals("Publish must have fired", historyBefore + 1, historySizeOf(item));
            assertEquals(SystemWorkflowConstants.WORKFLOW_PUBLISHED_STEP_ID, stepIdOf(item));
            assertEquals("The receiver must point at the delivered version", draft.getInode(),
                    versionInfoOf(item).getLiveInode());
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the content type uses the System Workflow, the receiver holds
     * the item live after a first delivery, and the sender pushes a newer unpublished draft while
     * its live version stays the same.
     * Expected Result: Nothing is published: no action fires and the live version is untouched.
     */
    @Test
    public void TEST_FLAG_ON_AN_UNPUBLISHED_DRAFT_OVER_A_LIVE_ITEM_FIRES_NOTHING() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String liveInode = item.getInode();
            ingestWithFlag(true, item, true, false, PushPublisherConfig.Operation.PUBLISH);
            final int historyBefore = historySizeOf(item);
            final int versionsBefore = versionsOf(item);

            final Contentlet liveVersion = freshOf(item);
            final Contentlet draft = new Contentlet(liveVersion);
            draft.setInode(UUIDGenerator.generateUuid());
            // the sender bundles both versions: the draft and the live one it still has
            ingestWithFlag(true, draft, false, false, PushPublisherConfig.Operation.PUBLISH,
                    draft.getInode(), liveInode);
            ingestWithFlag(true, liveVersion, true, false, PushPublisherConfig.Operation.PUBLISH,
                    draft.getInode(), liveInode);

            assertEquals("No action must fire", historyBefore, historySizeOf(item));
            assertEquals("Only the draft is added", versionsBefore + 1, versionsOf(item));
            assertEquals(liveInode, versionInfoOf(item).getLiveInode());
            assertEquals(draft.getInode(), versionInfoOf(item).getWorkingInode());
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the content type uses the System Workflow, the receiver holds
     * the item live after a first delivery, and the sender pushes, live version file first, a newer unpublished draft while
     * its live version stays the same.
     * Expected Result: Nothing is published: no action fires and the live version is untouched.
     */
    @Test
    public void TEST_FLAG_ON_AN_UNPUBLISHED_DRAFT_OVER_A_LIVE_ITEM_FIRES_NOTHING_WHEN_THE_LIVE_FILE_COMES_FIRST() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String liveInode = item.getInode();
            ingestWithFlag(true, item, true, false, PushPublisherConfig.Operation.PUBLISH);
            final int historyBefore = historySizeOf(item);
            final int versionsBefore = versionsOf(item);

            final Contentlet liveVersion = freshOf(item);
            final Contentlet draft = new Contentlet(liveVersion);
            draft.setInode(UUIDGenerator.generateUuid());
            // the sender bundles both versions: the draft and the live one it still has
            ingestPairWithFlag(liveVersion, true, draft, false, draft.getInode(), liveInode);

            assertEquals("No action must fire", historyBefore, historySizeOf(item));
            assertEquals("Only the draft is added", versionsBefore + 1, versionsOf(item));
            assertEquals(liveInode, versionInfoOf(item).getLiveInode());
            assertEquals(draft.getInode(), versionInfoOf(item).getWorkingInode());
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the default Publish action sets the title, saves and publishes,
     * and the sender bundles, live version file first, a newer draft over that live version.
     * Expected Result: The item stays live on the version the workflow saved: the draft file that
     * follows must not point the receiver back at the bundled live version.
     */
    @Test
    public void TEST_FLAG_ON_KEEPS_THE_ACTIONLET_VERSION_WHEN_A_DRAFT_FILE_FOLLOWS_THE_LIVE_FILE() throws Exception {
        final String generated = "generated-" + UUIDGenerator.shorty();
        final WorkflowScheme scheme = setTitleSaveAndPublishScheme(generated);
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .workflowId(scheme.getId()).nextPersisted();
        try {
            APILocator.getWorkflowAPI().saveSchemeIdsForContentType(contentType, Set.of(scheme.getId()));
            final WorkflowAction publish = publishActionOf(scheme);
            APILocator.getWorkflowAPI().mapSystemActionToWorkflowActionForContentType(
                    WorkflowAPI.SystemAction.PUBLISH, publish, contentType);
            final Contentlet item = persistedDraft(contentType);
            final Contentlet draft = new Contentlet(item);
            draft.setInode(UUIDGenerator.generateUuid());

            ingestPairWithFlag(item, true, draft, false, draft.getInode(), item.getInode());

            assertTrue("The item must have a live version", InodeUtils.isSet(versionInfoOf(item).getLiveInode()));
            final Contentlet liveVersion = APILocator.getContentletAPI().find(
                    versionInfoOf(item).getLiveInode(), APILocator.systemUser(), false);
            assertEquals("The live version must keep what the actionlet set", generated,
                    liveVersion.getStringProperty("title"));
            assertEquals("The sender's newer draft must stay the working version", draft.getInode(),
                    versionInfoOf(item).getWorkingInode());
        } finally {
            ContentTypeDataGen.remove(contentType);
            WorkflowDataGen.remove(scheme);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the default Publish action sets the title, saves and publishes,
     * and the sender bundles, draft file first, then the live version it sits over.
     * Expected Result: The default Publish action still fires, whatever the order of the two files:
     * the live version carries what its actionlets set.
     */
    @Test
    public void TEST_FLAG_ON_FIRES_THE_DEFAULT_PUBLISH_WHEN_THE_DRAFT_FILE_COMES_FIRST() throws Exception {
        final String generated = "generated-" + UUIDGenerator.shorty();
        final WorkflowScheme scheme = setTitleSaveAndPublishScheme(generated);
        final ContentType contentType = new ContentTypeDataGen()
                .field(new FieldDataGen().type(TextField.class).velocityVarName("title").next())
                .workflowId(scheme.getId()).nextPersisted();
        try {
            APILocator.getWorkflowAPI().saveSchemeIdsForContentType(contentType, Set.of(scheme.getId()));
            final WorkflowAction publish = publishActionOf(scheme);
            APILocator.getWorkflowAPI().mapSystemActionToWorkflowActionForContentType(
                    WorkflowAPI.SystemAction.PUBLISH, publish, contentType);
            final Contentlet item = persistedDraft(contentType);
            final Contentlet draft = new Contentlet(item);
            draft.setInode(UUIDGenerator.generateUuid());

            ingestPairWithFlag(draft, false, item, true, draft.getInode(), item.getInode());

            assertTrue("The item must have a live version", InodeUtils.isSet(versionInfoOf(item).getLiveInode()));
            final Contentlet liveVersion = APILocator.getContentletAPI().find(
                    versionInfoOf(item).getLiveInode(), APILocator.systemUser(), false);
            assertEquals("The live version must keep what the actionlet set", generated,
                    liveVersion.getStringProperty("title"));
            assertEquals("The sender's newer draft must stay the working version", draft.getInode(),
                    versionInfoOf(item).getWorkingInode());
        } finally {
            ContentTypeDataGen.remove(contentType);
            WorkflowDataGen.remove(scheme);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the content type uses the System Workflow, and the sender
     * bundles a live version and a newer draft with other content, live file first.
     * Expected Result: The receiver publishes the bundled live version: the live version holds the
     * live content and the draft stays the working version.
     */
    @Test
    public void TEST_FLAG_ON_PUBLISHES_THE_LIVE_VERSION_NOT_THE_DRAFT_WHEN_THE_LIVE_FILE_COMES_FIRST() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String liveTitle = item.getStringProperty("title");
            final Contentlet draft = new Contentlet(item);
            draft.setInode(UUIDGenerator.generateUuid());
            draft.setStringProperty("title", "draft-" + UUIDGenerator.shorty());

            ingestPairWithFlag(item, true, draft, false, draft.getInode(), item.getInode());

            final Contentlet liveVersion = APILocator.getContentletAPI().find(
                    versionInfoOf(item).getLiveInode(), APILocator.systemUser(), false);
            assertEquals("The live version must hold the live content, not the draft's", liveTitle,
                    liveVersion.getStringProperty("title"));
            assertEquals("The draft must stay the working version", draft.getInode(),
                    versionInfoOf(item).getWorkingInode());
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the content type uses the System Workflow, and the sender
     * bundles a live version and a newer draft with other content, draft file first.
     * Expected Result: The receiver publishes the bundled live version: the live version holds the
     * live content and the draft stays the working version.
     */
    @Test
    public void TEST_FLAG_ON_PUBLISHES_THE_LIVE_VERSION_NOT_THE_DRAFT_WHEN_THE_DRAFT_FILE_COMES_FIRST() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            final String liveTitle = item.getStringProperty("title");
            final Contentlet draft = new Contentlet(item);
            draft.setInode(UUIDGenerator.generateUuid());
            draft.setStringProperty("title", "draft-" + UUIDGenerator.shorty());

            ingestPairWithFlag(draft, false, item, true, draft.getInode(), item.getInode());

            final Contentlet liveVersion = APILocator.getContentletAPI().find(
                    versionInfoOf(item).getLiveInode(), APILocator.systemUser(), false);
            assertEquals("The live version must hold the live content, not the draft's", liveTitle,
                    liveVersion.getStringProperty("title"));
            assertEquals("The draft must stay the working version", draft.getInode(),
                    versionInfoOf(item).getWorkingInode());
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    private static WorkflowAction publishActionOf(final WorkflowScheme scheme) throws Exception {
        return APILocator.getWorkflowAPI().findActions(scheme, APILocator.systemUser()).stream()
                .filter(a -> "Publish".equals(a.getName())).findFirst().orElseThrow();
    }

    /**
     * Creates a scheme whose Publish action sets the title to {@code generated}, saves the content
     * and publishes it, as an actionlet that generates content does.
     */
    private static WorkflowScheme setTitleSaveAndPublishScheme(final String generated) throws Exception {
        final WorkflowScheme scheme = new WorkflowDataGen().name("recv-" + UUIDGenerator.shorty()).nextPersisted();
        final WorkflowStep draft = new WorkflowStepDataGen(scheme.getId()).name("Draft").order(0).nextPersisted();
        final WorkflowStep live = new WorkflowStepDataGen(scheme.getId()).name("Live").order(1).nextPersisted();
        final WorkflowAction publish = new WorkflowActionDataGen(scheme.getId(), draft.getId())
                .name("Publish").nextStep(live.getId())
                .showOn(EnumSet.allOf(WorkflowState.class)).nextPersisted();
        final WorkflowActionClass setValue = new WorkflowActionClassDataGen(publish.getId())
                .actionClass(com.dotmarketing.portlets.workflows.actionlet.SetValueActionlet.class)
                .order(0).nextPersisted();
        final WorkflowActionClassParameter field = new WorkflowActionClassParameter();
        field.setActionClassId(setValue.getId());
        field.setKey("field");
        field.setValue("title");
        final WorkflowActionClassParameter value = new WorkflowActionClassParameter();
        value.setActionClassId(setValue.getId());
        value.setKey("value");
        value.setValue(generated);
        APILocator.getWorkflowAPI().saveWorkflowActionClassParameters(List.of(field, value),
                APILocator.systemUser());
        new WorkflowActionClassDataGen(publish.getId())
                .actionClass(com.dotmarketing.portlets.workflows.actionlet.SaveContentActionlet.class)
                .order(1).nextPersisted();
        new WorkflowActionClassDataGen(publish.getId()).actionClass(PublishContentActionlet.class)
                .order(2).nextPersisted();
        return scheme;
    }

    /**
     * Ingests one bundle with two content files, in the order given, as a sender that has a newer
     * draft over a live version sends them. Both carry the same version info.
     */
    private static void ingestPairWithFlag(final Contentlet first, final boolean firstLive,
            final Contentlet second, final boolean secondLive, final String workingInode,
            final String liveInode) throws Exception {
        final File bundleFolder = newBundleFolder();
        final boolean previous = Config.getBooleanProperty(RECEIVER_WORKFLOW_FLAG, false);
        try {
            writeStateBundle(bundleFolder, "0-content.content.xml", first, firstLive, false,
                    PushPublisherConfig.Operation.PUBLISH, workingInode, liveInode);
            writeStateBundle(bundleFolder, "1-content.content.xml", second, secondLive, false,
                    PushPublisherConfig.Operation.PUBLISH, workingInode, liveInode);
            new File(bundleFolder, "assets").mkdirs();
            Config.setProperty(RECEIVER_WORKFLOW_FLAG, true);
            handlerFor(bundleFolder).handle(bundleFolder);
        } finally {
            Config.setProperty(RECEIVER_WORKFLOW_FLAG, previous);
            FileUtils.deleteQuietly(bundleFolder);
        }
    }

    /**
     * The receiver's version info of the item (default variant).
     */
    private static ContentletVersionInfo versionInfoOf(final Contentlet item) throws Exception {
        return APILocator.getVersionableAPI().getContentletVersionInfo(item.getIdentifier(),
                item.getLanguageId(), item.getVariantId()).orElseThrow();
    }

    /**
     * Method to test: {@link ContentHandler#handle(File)}
     * Given scenario: The flag is on, the receiver holds an archived item that is not live, and the
     * sender pushes it again no longer archived (still not live).
     * Expected Result: Only the Unarchive action fires. The Unpublish action must not run: there is
     * nothing live to unpublish.
     */
    @Test
    public void TEST_FLAG_ON_UNARCHIVE_DOES_NOT_ALSO_RUN_THE_UNPUBLISH_ACTION() throws Exception {
        final ContentType contentType = titleContentType();
        try {
            final Contentlet item = persistedDraft(contentType);
            // a receiver item that has been through workflow, so the Archive action is offered
            fire(item, SystemWorkflowConstants.WORKFLOW_PUBLISH_ACTION_ID);
            fire(freshOf(item), SystemWorkflowConstants.WORKFLOW_UNPUBLISH_ACTION_ID);
            fire(freshOf(item), SystemWorkflowConstants.WORKFLOW_ARCHIVE_ACTION_ID);
            assertTrue("Precondition: archived", isArchived(item));

            ingestWithFlag(true, freshOf(item), false, false, PushPublisherConfig.Operation.PUBLISH);

            assertFalse("The item must no longer be archived", isArchived(item));
            final WorkflowTask task = APILocator.getWorkflowAPI().findTaskByContentlet(freshOf(item));
            final List<String> actions = APILocator.getWorkflowAPI().findWorkflowHistory(task).stream()
                    .map(WorkflowHistory::getActionId).collect(Collectors.toList());
            assertTrue("Unarchive must have run. Ran: " + actions,
                    actions.contains(SystemWorkflowConstants.WORKFLOW_UNARCHIVE_ACTION_ID));
            assertEquals("Unpublish must have run only before the push, by the setup",
                    1L, actions.stream().filter(
                            SystemWorkflowConstants.WORKFLOW_UNPUBLISH_ACTION_ID::equals).count());
        } finally {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * How many versions of the item the receiver holds.
     */
    private static int versionsOf(final Contentlet item) throws Exception {
        return APILocator.getContentletAPI().findAllVersions(
                APILocator.getIdentifierAPI().find(item.getIdentifier()), APILocator.systemUser(),
                false).size();
    }

    /**
     * How many workflow history entries the item's task has.
     */
    private static int historySizeOf(final Contentlet item) throws Exception {
        final WorkflowTask task = APILocator.getWorkflowAPI().findTaskByContentlet(freshOf(item));
        return null == task ? 0 : APILocator.getWorkflowAPI().findWorkflowHistory(task).size();
    }

    /**
     * How many workflow comments on the item contain {@code text}.
     */
    private static long commentsWith(final Contentlet item, final String text) throws Exception {
        final WorkflowTask task = APILocator.getWorkflowAPI().findTaskByContentlet(freshOf(item));
        return null == task ? 0 : APILocator.getWorkflowAPI().findWorkFlowComments(task).stream()
                .map(WorkflowComment::getComment).filter(c -> c.contains(text)).count();
    }

}
