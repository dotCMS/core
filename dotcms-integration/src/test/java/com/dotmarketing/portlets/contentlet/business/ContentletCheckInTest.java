package com.dotmarketing.portlets.contentlet.business;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import com.dotcms.contenttype.model.field.CheckboxField;
import com.dotcms.contenttype.model.field.DataTypes;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.FieldBuilder;
import com.dotcms.contenttype.model.field.RelationshipField;
import com.dotcms.contenttype.model.field.TextField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.ContentTypeBuilder;
import com.dotcms.contenttype.model.type.SimpleContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldDataGen;
import com.dotcms.rest.AnonymousAccess;
import com.dotcms.util.CollectionsUtils;
import com.dotcms.util.ConfigTestHelper;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.DotConnectionWrapper;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.ContentletBaseTest;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.fileassets.business.FileAsset;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.structure.model.ContentletRelationships;
import com.dotmarketing.portlets.structure.model.Relationship;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.WebKeys;
import com.dotmarketing.util.WebKeys.Relationship.RELATIONSHIP_CARDINALITY;
import com.liferay.portal.model.User;
import java.io.File;
import java.io.FileWriter;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Created by Jonathan Gamba.
 * Date: 3/20/12
 * Time: 12:12 PM
 */
public class ContentletCheckInTest extends ContentletBaseTest{

  private String previousAnonymousAccess;

  /** Saves the anonymous access level that the anonymous tests change. */
  @Before
  public void saveAnonymousAccess() {
      previousAnonymousAccess = Config.getStringProperty(AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS, null);
  }

  /** Puts back the anonymous access level. */
  @After
  public void restoreAnonymousAccess() {
      ConfigTestHelper.restoreEnvironmentProperty(AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS, previousAnonymousAccess);
  }

    
   /**
    * This tests to insure that an anonymous user with write permissions can check in content 
    * @throws Exception
    */
  @Test
  public void checkin_content_anonymously () throws Exception {
      ConfigTestHelper.setEnvironmentProperty(AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS, "WRITE");
      ContentType contentType = createContentType("testingType");
      final String textFieldString = "title";
      createTextField(textFieldString,contentType.id());
      
      // give write permissions on the content type
      Permission permissionRead = new Permission( contentType.getPermissionId(), APILocator.getRoleAPI().loadCMSAnonymousRole().getId(), PermissionAPI.PERMISSION_READ );
      Permission permissionWrite = new Permission( contentType.getPermissionId(),  APILocator.getRoleAPI().loadCMSAnonymousRole().getId(), PermissionAPI.PERMISSION_EDIT );

      
      APILocator.getPermissionAPI().save( permissionRead, contentType, APILocator.systemUser(), false );
      APILocator.getPermissionAPI().save( permissionWrite, contentType, APILocator.systemUser(), false );

    
      Contentlet con = new ContentletDataGen(contentType.id()).nextWithSampleTextValues();
      Contentlet newCon = contentletAPI.checkin(con, null, true);
      assertTrue("we saved a contentlet anonymously", newCon.getIdentifier()!=null);
      assertTrue("the contentlet title was saved", newCon.getTitle().equals(con.getTitle()));
     
      assertTrue("contentlet is not live", newCon.isWorking() && !newCon.hasLiveVersion());

  }

  /**
   * Rejecting a past expiration must leave the cached draft unscheduled.
   */
  @Test
  public void rejectPastExpiryKeepsCache() throws Exception {
      final Contentlet draft = new ContentletDataGen(blogContentType).nextPersisted();
      try {
          final Contentlet edit = ContentletDataGen.checkout(draft);
          final var identifiers = APILocator.getIdentifierAPI();
          assertNull(identifiers.find(draft).getSysExpireDate());

          edit.setDateProperty(blogContentType.expireDateVar(),
                  Date.from(Instant.now().minus(1, ChronoUnit.DAYS)));
          final var error = assertThrows(DotRuntimeException.class,
                  () -> contentletAPI.checkin(edit, user, false));

          assertEquals("message.contentlet.expired", error.getMessage());
          assertNull(identifiers.find(draft).getSysExpireDate());
      } finally {
          ContentletDataGen.remove(draft);
      }
  }

  /**
   * Two body edits must advance the working version without saving its identifier.
   * A subsequent publish-date edit must still write the identifier exactly once.
   */
  @Test
  public void skipUnchangedIdentifier() throws Exception {
      final Contentlet original = new ContentletDataGen(blogContentType)
              .setProperty("body", "original").nextPersisted();

      try (final Connection connection = DbConnectionFactory.getConnection()) {
          final var counter = new DotConnectionWrapper(connection) {
              private int checks;
              private int updates;

              @Override
              public PreparedStatement prepareStatement(final String sql) throws SQLException {
                  final String query = sql.toLowerCase(Locale.ROOT);
                  if (query.startsWith("select count(id) as test from identifier ")) {
                      checks++;
                  } else if (query.startsWith("update identifier ")) {
                      updates++;
                  }
                  return super.prepareStatement(sql);
              }
          };

          DbConnectionFactory.setConnection(counter);
          try {
              Contentlet working = original;
              for (final String body : List.of("first edit", "second edit")) {
                  final Contentlet edit = ContentletDataGen.checkout(working);
                  edit.setStringProperty("body", body);
                  final Contentlet saved = contentletAPI.checkin(edit, user, false);
                  working = contentletAPI.findContentletByIdentifier(original.getIdentifier(),
                          false, original.getLanguageId(), user, false);
                  assertEquals(saved.getInode(), working.getInode());
                  assertEquals(body, working.getStringProperty("body"));
              }
              final int bodyChecks = counter.checks;
              final int bodyUpdates = counter.updates;

              // A real schedule change also proves the counter sees identifier writes.
              final Contentlet scheduled = ContentletDataGen.checkout(working);
              final Date tomorrow = Date.from(Instant.now().plus(1, ChronoUnit.DAYS)
                      .truncatedTo(ChronoUnit.SECONDS));
              scheduled.setDateProperty(blogContentType.publishDateVar(), tomorrow);
              contentletAPI.checkin(scheduled, user, false);

              assertEquals(tomorrow, APILocator.getIdentifierAPI()
                      .find(original.getIdentifier()).getSysPublishDate());
              assertEquals("Body edits: checks, updates; date edit: updates",
                      List.of(0, 0, 1), List.of(bodyChecks, bodyUpdates, counter.updates - bodyUpdates));
          } finally {
              DbConnectionFactory.setConnection(connection);
          }
      } finally {
          ContentletDataGen.remove(original);
      }
  }

  /**
   * Method to Test: {@link ContentletAPI#checkin(Contentlet, User, boolean)}
   * When: A new Contentlet is checked in with a Checkbox field the user explicitly cleared, on a
   *       Content Type whose field declares a default value of "true"
   * Should: Keep the field empty -- an explicit clear must not be mistaken for "never submitted"
   *         and overwritten with the Content Type's default value
   *
   * @see <a href="https://github.com/dotCMS/core/issues/35416">Issue #35416</a>
   */
  @Test
  public void checkin_new_content_with_cleared_checkbox_does_not_apply_default_value()
          throws Exception {

      final ContentType contentType = new ContentTypeDataGen().nextPersisted();
      final Field checkboxField = new FieldDataGen()
              .contentTypeId(contentType.id())
              .type(CheckboxField.class)
              .dataType(DataTypes.TEXT)
              .values("|true")
              .defaultValue("true")
              .nextPersisted();

      final Contentlet contentlet = new ContentletDataGen(contentType.id()).next();
      // Clearing a checkbox sets a null, and ContentletHashMap#put drops the key from the map
      // entirely -- the same state the edit form produces when the box is left unchecked.
      contentlet.setProperty(checkboxField.variable(), null);

      final Contentlet checkedIn = contentletAPI.checkin(contentlet, user, false);
      final String persisted = checkedIn.getStringProperty(checkboxField.variable());

      // Mirrors HTMLPageAsset#isShowOnMenu, which reads the raw value with contains("true")
      assertFalse("A cleared checkbox must not be restored from the field's default value",
              UtilMethods.isSet(persisted) && persisted.contains("true"));
  }
    
  /**
   * This tests to insure that an anonymous user with publish permissions can check in content 
   * @throws Exception
   */
  @Test
  public void publish_content_anonymously () throws Exception {
      ConfigTestHelper.setEnvironmentProperty(AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS, "WRITE");
      final ContentType contentType = createContentType("testingType");

      final Role cmsAnon = APILocator.getRoleAPI().loadCMSAnonymousRole();

      
      // give write permissions to content Type
      Permission permissionRead = new Permission( contentType.getPermissionId(), cmsAnon.getId(), PermissionAPI.PERMISSION_READ );
      Permission permissionWrite = new Permission( contentType.getPermissionId(),  cmsAnon.getId(), PermissionAPI.PERMISSION_EDIT );
      APILocator.getPermissionAPI().save( permissionRead, contentType, APILocator.systemUser(), false );
      APILocator.getPermissionAPI().save( permissionWrite, contentType, APILocator.systemUser(), false );

    
      Contentlet con = new ContentletDataGen(contentType.id()).nextWithSampleTextValues();
      Contentlet newCon = contentletAPI.checkin(con, null, true);
      
      // now give publish permissions on the content itself
      APILocator.getPermissionAPI().save( new Permission(newCon.getPermissionId(),cmsAnon.getId(),PermissionAPI.PERMISSION_READ),newCon, APILocator.systemUser(), false );
      APILocator.getPermissionAPI().save( new Permission(newCon.getPermissionId(),cmsAnon.getId(),PermissionAPI.PERMISSION_EDIT),newCon, APILocator.systemUser(), false );
      APILocator.getPermissionAPI().save( new Permission(newCon.getPermissionId(),cmsAnon.getId(),PermissionAPI.PERMISSION_PUBLISH),newCon, APILocator.systemUser(), false );
      

      contentletAPI.publish(newCon, null, true);
      
      
      
      assertTrue("we published a contentlet anonymously", newCon.isLive());


  }
    
    
    
    
    
    
  @Test
  public void checkinInvalidFileContent () throws Exception {

      Folder folder1  = null;

      final boolean respectFrontendRoles=false;
      final String fileTypeId=APILocator.getContentTypeAPI(APILocator.systemUser()).find("fileAsset").id();
      final String uuid1 = APILocator.getShortyAPI().randomShorty();
      final String uuid3 = APILocator.getShortyAPI().randomShorty();
      
      final User user = APILocator.systemUser();
      final Host host = hostAPI.findDefaultHost(user, false);

      Contentlet con2 = null;

      try {
          folder1 = folderAPI.createFolders("/" + uuid1, host, user, false);
          final Language lang = languageAPI.getDefaultLanguage();
          folder1.setFilesMasks("*.txt");
          folder1.setDefaultFileType(fileTypeId);
          folderAPI.save(folder1, user, false);

          File file = File.createTempFile(uuid3, ".txt");
          try (FileWriter writer = new FileWriter(file)) {
              while (file.length() < 1024 * 10) {
                  writer.write("Im writing\n");
              }
          }

          final FileAsset asset = new FileAsset();
          asset.setLanguageId(lang.getId());
          asset.setBinary("fileAsset", file);
          asset.setTitle(file.getName());
          asset.setContentTypeId(fileTypeId);
          asset.setHost(host.getIdentifier());
          asset.setFolder(folder1.getIdentifier());
          Contentlet con = contentletAPI.checkin(asset, user, true);

          con2 = contentletAPI.find(con.getInode(), user, true);

          assert (con.equals(con2));

          final FileAsset fileAsset = APILocator.getFileAssetAPI().fromContentlet(con2);

          // this fails becuase the name does not match the folder's file mask
          // but it leaves the original file removed from the index
          APILocator.getFileAssetAPI().renameFile(fileAsset, "test.fail", user, respectFrontendRoles);
          assert (!folderAPI.getContent(folder1, user, respectFrontendRoles)
                  .isEmpty());

      }finally{
          try {
              if (folder1 != null) {
                  folderAPI.delete(folder1, user, false);
              }
          }catch (Exception e) { e.printStackTrace(); }
      }
  }

    /**
     * This test is meant to test Relationship Cardinality One to One
     *
     * It creates 2 content types and create a relationship between them, then create 2 contentlets
     * one of each content type and relate them.
     *
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Test
    public void test_checkinContentlet_RelationshipOneToOneCardinality_Success() throws DotSecurityException, DotDataException{
        ContentType parentContentType = null;
        ContentType childContentType = null;
        try{
            //Create content types
            parentContentType = createContentType("parentContentType");
            childContentType = createContentType("childContentType");

            //Create Text and Relationship Fields
            final String textFieldString = "title";
            createTextField(textFieldString,parentContentType.id());
            createTextField(textFieldString,childContentType.id());
            createRelationshipField("relationship", parentContentType.id(),
                    childContentType.variable(), String.valueOf(
                            WebKeys.Relationship.RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal()));


            //Create Contentlets
            Contentlet contentletParent = new ContentletDataGen(parentContentType.id())
                    .setProperty(textFieldString, "parent Contentlet").next();
            final Contentlet contentletChild = new ContentletDataGen(childContentType.id())
                    .setProperty(textFieldString, "child Contentlet").nextPersisted();

            //Find Relationship
            final Relationship relationship = relationshipAPI.byParent(parentContentType).get(0);

            final ContentletRelationships contentletRelationships = new ContentletRelationships(
                    contentletParent);
            ContentletRelationships.ContentletRelationshipRecords records = contentletRelationships.new ContentletRelationshipRecords(
                    relationship, true);
            records.setRecords(CollectionsUtils.list(contentletChild));
            contentletRelationships.getRelationshipsRecords().add(records);

            //Checkin of the parent to validate Relationships
            contentletParent = contentletAPI
                    .checkin(contentletParent, contentletRelationships, null, null, user, false);

            //List Related Contentlets
            final List<Contentlet> relatedContent = contentletAPI.getRelatedContent(contentletParent,relationship,user,false);
            assertNotNull(relatedContent);
            assertEquals(1,relatedContent.size());
            assertEquals(contentletChild.getIdentifier(),relatedContent.get(0).getIdentifier());


        }finally {
            try {
                if (parentContentType != null) {
                    contentTypeAPI.delete(parentContentType);
                }
                if (childContentType != null) {
                    contentTypeAPI.delete(childContentType);
                }
            }catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    /**
     * This test is meant to test Relationship Cardinality One to One
     *
     * It creates 2 content types and create a relationship between them, then create 2 child contentlets
     * and try to relate to the parent contentlet and since the cardinality is
     * one to one, it throws a DotContentletValidationException.
     *
     * @throws DotSecurityException
     * @throws DotDataException
     */
  @Test(expected = DotContentletValidationException.class)
  public void test_checkinContentlet_relationshipOneToOneCardinality_fails_whenRelatingMoreThanOneContentlet()
          throws DotSecurityException, DotDataException {
      ContentType parentContentType = null;
      ContentType childContentType = null;
      try{
          //Create content types
          parentContentType = createContentType("parentContentType");
          childContentType = createContentType("childContentType");

          //Create Text and Relationship Fields
          final String textFieldString = "title";
          createTextField(textFieldString,parentContentType.id());
          createTextField(textFieldString,childContentType.id());

          final Field relationshipField1 = createRelationshipField("invalidRelationship",
                  parentContentType.id(),
                  childContentType.variable(), String.valueOf(
                          WebKeys.Relationship.RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal()));

          final Field relationshipField2 = createRelationshipField("validRelationship",
                  parentContentType.id(),
                  childContentType.variable(), String.valueOf(
                          WebKeys.Relationship.RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal()));

          //Create Contentlets
          final ContentletDataGen parentContentletDataGen = new ContentletDataGen(parentContentType.id());
          final ContentletDataGen childContentletDataGen = new ContentletDataGen(childContentType.id());

          Contentlet contentletParent = parentContentletDataGen
                  .setProperty(textFieldString, "parent Contentlet").next();

          final Contentlet contentletChild = childContentletDataGen
                  .setProperty(textFieldString, "child Contentlet").nextPersisted();
          final Contentlet contentletChild2 = childContentletDataGen
                  .setProperty(textFieldString, "child Contentlet 2").nextPersisted();
          final Contentlet contentletChild3 = childContentletDataGen
                  .setProperty(textFieldString, "child Contentlet 3").nextPersisted();

          //Find Relationships
          final Relationship invalidRelationship = relationshipAPI
                  .getRelationshipFromField(relationshipField1, user);
          final Relationship validRelationship = relationshipAPI
                  .getRelationshipFromField(relationshipField2, user);

          //Relate contentlets
          final ContentletRelationships contentletRelationships = new ContentletRelationships(
                  contentletParent);

          //Set invalid records
          final ContentletRelationships.ContentletRelationshipRecords invalidRecords = contentletRelationships.new ContentletRelationshipRecords(
                  invalidRelationship, true);
          invalidRecords.setRecords(CollectionsUtils.list(contentletChild, contentletChild2));
          contentletRelationships.getRelationshipsRecords().add(invalidRecords);

          //Set valid records
          final ContentletRelationships.ContentletRelationshipRecords validRecords = contentletRelationships.new ContentletRelationshipRecords(
                  validRelationship, true);
          validRecords.setRecords(CollectionsUtils.list(contentletChild3));
          contentletRelationships.getRelationshipsRecords().add(validRecords);

          //Checkin of the parent to validate Relationships
          contentletAPI.checkin(contentletParent, contentletRelationships, null, null, user, false);

      }finally {
          if(parentContentType != null){
              contentTypeAPI.delete(parentContentType);
          }
          if(childContentType != null){
              contentTypeAPI.delete(childContentType);
          }
      }
  }

    /**
     * This test is meant to test Relationship Cardinality One to One
     *
     * It creates 2 content types and create a one to one relationship between them, then create 2
     * contentlets and relates to each other. When a third content tries to relate to the parent,
     * it should fail
     *
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Test(expected = DotContentletValidationException.class)
    public void test_checkinContentlet_relationshipOneToOneCardinality_fails_whenRelatedParentBelongsToAnotherRelationship()
            throws DotSecurityException, DotDataException {
        ContentType parentContentType = null;
        ContentType childContentType = null;
        try {
            //Create content types
            parentContentType = createContentType("parentContentType");
            childContentType = createContentType("childContentType");

            //Create Text and Relationship Fields
            final String textFieldString = "title";
            createTextField(textFieldString, parentContentType.id());
            createTextField(textFieldString, childContentType.id());

            final Field relationshipField1 = createRelationshipField("invalidRelationship",
                    parentContentType.id(),
                    childContentType.variable(), String.valueOf(
                            WebKeys.Relationship.RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal()));

            final Field relationshipField2 = createRelationshipField("validRelationship",
                    parentContentType.id(),
                    childContentType.variable(), String.valueOf(
                            WebKeys.Relationship.RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal()));

            //Create Contentlets
            ContentletDataGen parentContentletDataGen = new ContentletDataGen(parentContentType.id());
            Contentlet contentletParent = parentContentletDataGen
                    .setProperty(textFieldString, "parent Contentlet").next();
            final Contentlet contentletParent2 = parentContentletDataGen
                    .setProperty(textFieldString, "parent Contentlet2").nextPersisted();

            ContentletDataGen childContentletDataGen = new ContentletDataGen(childContentType.id());
            final Contentlet contentletChild = childContentletDataGen
                    .setProperty(textFieldString, "child Contentlet").nextPersisted();
            final Contentlet contentletChild2 = childContentletDataGen
                    .setProperty(textFieldString, "child Contentlet 2").nextPersisted();
            final Contentlet contentletChild3 = childContentletDataGen
                    .setProperty(textFieldString, "child Contentlet3").next();


            //Find Relationships
            final Relationship invalidRelationship = relationshipAPI
                    .getRelationshipFromField(relationshipField1, user);
            final Relationship validRelationship = relationshipAPI
                    .getRelationshipFromField(relationshipField2, user);

            //Relate contentlets
            ContentletRelationships contentletRelationships = new ContentletRelationships(
                    contentletParent);

            ContentletRelationships.ContentletRelationshipRecords invalidRecords = contentletRelationships.new ContentletRelationshipRecords(
                    invalidRelationship, true);
            invalidRecords.setRecords(CollectionsUtils.list(contentletChild));
            contentletRelationships.getRelationshipsRecords().add(invalidRecords);

            ContentletRelationships.ContentletRelationshipRecords validRecords = contentletRelationships.new ContentletRelationshipRecords(
                    validRelationship, true);
            validRecords.setRecords(CollectionsUtils.list(contentletChild2));
            contentletRelationships.getRelationshipsRecords().add(validRecords);

            //Checkin of the parent to validate Relationships
            contentletParent = contentletAPI.checkin(contentletParent, contentletRelationships, null, null,
                    user, false);

            //Relate contentlets for the invalid checkin
            contentletRelationships = new ContentletRelationships(contentletChild3);
            //Set invalid records
            invalidRecords = contentletRelationships.new ContentletRelationshipRecords(
                    invalidRelationship, false);
            invalidRecords.setRecords(CollectionsUtils.list(contentletParent));
            contentletRelationships.getRelationshipsRecords().add(invalidRecords);

            //Set valid records
            validRecords = contentletRelationships.new ContentletRelationshipRecords(
                    validRelationship, false);
            validRecords.setRecords(CollectionsUtils.list(contentletParent2));
            contentletRelationships.getRelationshipsRecords().add(validRecords);

            //This checkin should fail because of cardinality violation
            contentletAPI.checkin(contentletChild3, contentletRelationships, null, null,
                    user, false);

        } finally {
            if (parentContentType != null) {
                contentTypeAPI.delete(parentContentType);
            }
            if (childContentType != null) {
                contentTypeAPI.delete(childContentType);
            }
        }
    }

    /**
     * This test is meant to test Relationship Cardinality One to One
     *
     * It creates 2 content types and create a one to one relationship between them, then create 2
     * contentlets and relates to each other. When a third content tries to relate to the child, it
     * should fail
     */
    @Test(expected = DotContentletValidationException.class)
    public void test_checkinContentlet_relationshipOneToOneCardinality_fails_whenRelatedChildBelongsToAnotherRelationship()
            throws DotSecurityException, DotDataException {
        ContentType parentContentType = null;
        ContentType childContentType = null;
        try {
            //Create content types
            parentContentType = createContentType("parentContentType");
            childContentType = createContentType("childContentType");

            //Create Text and Relationship Fields
            final String textFieldString = "title";
            createTextField(textFieldString, parentContentType.id());
            final Field relationshipField1 = createRelationshipField("invalidRelationship",
                    parentContentType.id(),
                    childContentType.variable(), String.valueOf(
                            WebKeys.Relationship.RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal()));

            final Field relationshipField2 = createRelationshipField("validRelationship",
                    parentContentType.id(),
                    childContentType.variable(), String.valueOf(
                            WebKeys.Relationship.RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal()));

            createTextField(textFieldString, childContentType.id());

            //Create Contentlets
            final ContentletDataGen parentContentletDataGen = new ContentletDataGen(parentContentType.id());
            final ContentletDataGen childContentletDataGen = new ContentletDataGen(childContentType.id());

            final Contentlet contentletParent = parentContentletDataGen
                    .setProperty(textFieldString, "parent Contentlet").next();
            final Contentlet contentletParent2 = parentContentletDataGen
                    .setProperty(textFieldString, "parent Contentlet 2").next();

            final Contentlet contentletChild = childContentletDataGen
                    .setProperty(textFieldString, "child Contentlet").nextPersisted();

            final Contentlet contentletChild2 = childContentletDataGen
                    .setProperty(textFieldString, "child Contentlet2").nextPersisted();

            final Contentlet contentletChild3 = childContentletDataGen
                    .setProperty(textFieldString, "child Contentlet3").nextPersisted();

            //Find Relationships
            final Relationship invalidRelationship = relationshipAPI
                    .getRelationshipFromField(relationshipField1, user);
            final Relationship validRelationship = relationshipAPI
                    .getRelationshipFromField(relationshipField2, user);

            //Relate contentlets
            ContentletRelationships contentletRelationships = new ContentletRelationships(
                    contentletParent);

            ContentletRelationships.ContentletRelationshipRecords invalidRecords = contentletRelationships.new ContentletRelationshipRecords(
                    invalidRelationship, true);
            invalidRecords.setRecords(CollectionsUtils.list(contentletChild));
            contentletRelationships.getRelationshipsRecords().add(invalidRecords);

            ContentletRelationships.ContentletRelationshipRecords validRecords = contentletRelationships.new ContentletRelationshipRecords(
                    validRelationship, true);
            validRecords.setRecords(CollectionsUtils.list(contentletChild2));
            contentletRelationships.getRelationshipsRecords().add(validRecords);

            //Relate parent to child
            contentletAPI.checkin(contentletParent, contentletRelationships, null, null,
                    user, false);

            //Relate contentlets for the invalid checkin
            contentletRelationships = new ContentletRelationships(contentletParent2);
            //Set invalid records
            invalidRecords = contentletRelationships.new ContentletRelationshipRecords(
                    invalidRelationship, true);
            invalidRecords.setRecords(CollectionsUtils.list(contentletChild));
            contentletRelationships.getRelationshipsRecords().add(invalidRecords);

            //Set valid records
            validRecords = contentletRelationships.new ContentletRelationshipRecords(
                    validRelationship, true);
            validRecords.setRecords(CollectionsUtils.list(contentletChild3));
            contentletRelationships.getRelationshipsRecords().add(validRecords);

            //This checkin should fail because of cardinality violation
            contentletAPI.checkin(contentletParent2, contentletRelationships, null,  null,
                    user, false);

        } finally {
            if (parentContentType != null) {
                contentTypeAPI.delete(parentContentType);
            }
            if (childContentType != null) {
                contentTypeAPI.delete(childContentType);
            }
        }
    }

    /**
     * This test is meant to test Relationship Cardinality One to Many
     *
     * It creates 2 content types and create a relationship between them, then create 2 child contentlets
     * and relate to the parent contentlet.
     *
     * @throws DotSecurityException
     * @throws DotDataException
     */
  @Test
    public void test_checkinContentlet_RelationshipOneToManyCardinality_Success() throws DotSecurityException, DotDataException{
        ContentType parentContentType = null;
        ContentType childContentType = null;
        try{
            //Create content types
            parentContentType = createContentType("parentContentType");
            childContentType = createContentType("childContentType");

            //Create Text and Relationship Fields
            final String textFieldString = "title";
            createTextField(textFieldString,parentContentType.id());
            createTextField(textFieldString,childContentType.id());

            createRelationshipField("relationship", parentContentType.id(),
                    childContentType.variable(), String.valueOf(
                            WebKeys.Relationship.RELATIONSHIP_CARDINALITY.ONE_TO_MANY.ordinal()));

            //Create Contentlets
            final ContentletDataGen parentContentletDataGen = new ContentletDataGen(parentContentType.id());
            final ContentletDataGen childContentletDataGen = new ContentletDataGen(childContentType.id());

            Contentlet contentletParent = parentContentletDataGen
                    .setProperty(textFieldString, "parent Contentlet").next();
            final Contentlet contentletChild = childContentletDataGen
                    .setProperty(textFieldString, "child Contentlet").nextPersisted();
            final Contentlet contentletChild2 = childContentletDataGen
                    .setProperty(textFieldString, "child Contentlet 2").nextPersisted();

            //Find Relationship
            final Relationship relationship = relationshipAPI.byParent(parentContentType).get(0);

            //Relate contentlets
            final ContentletRelationships contentletRelationships = new ContentletRelationships(contentletParent);
            ContentletRelationships.ContentletRelationshipRecords records = contentletRelationships.new ContentletRelationshipRecords(
                    relationship, true);
            records.setRecords(CollectionsUtils.list(contentletChild,contentletChild2));
            contentletRelationships.getRelationshipsRecords().add(records);

            //Checkin of the parent to validate Relationships
            contentletParent = contentletAPI.checkin(contentletParent,contentletRelationships, null, null, user,false);

            //List Related Contentlets
            final List<Contentlet> relatedContent = contentletAPI.getRelatedContent(contentletParent,relationship,user,false);
            assertNotNull(relatedContent);
            assertEquals(2,relatedContent.size());
            assertEquals(contentletChild.getIdentifier(),relatedContent.get(0).getIdentifier());
            assertEquals(contentletChild2.getIdentifier(),relatedContent.get(1).getIdentifier());


        }finally {
            if(parentContentType != null){
                contentTypeAPI.delete(parentContentType);
            }
            if(childContentType != null){
                contentTypeAPI.delete(childContentType);
            }
        }
    }

    /**
     * This test is meant to test Relationship Cardinality One to Many
     *
     * It creates 2 content types and create a relationship between them, then create 2 child contentlets
     * and 2 parent contentlets.
     * Then try to relate both child contentlets to both parent contentlets and since the cardinality is
     * one to many, it throws a DotContentletValidationException when trying to relate to the 2nd
     * parent contentlet.
     *
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Test(expected = DotContentletValidationException.class)
    public void test_checkinContentlet_RelationshipOneToManyCardinality_throwsDotContentletValidationException() throws DotSecurityException, DotDataException{
        ContentType parentContentType = null;
        ContentType childContentType = null;
        try{
            //Create content types
            parentContentType = createContentType("parentContentType");
            childContentType = createContentType("childContentType");

            //Create Text and Relationship Fields
            final String textFieldString = "title";
            createTextField(textFieldString,parentContentType.id());
            createTextField(textFieldString,childContentType.id());

            final Field relationshipField1 = createRelationshipField("invalidRelationship", parentContentType.id(),
                    childContentType.variable(), String.valueOf(
                            RELATIONSHIP_CARDINALITY.ONE_TO_MANY.ordinal()));

            final Field relationshipField2 = createRelationshipField("validRelationship", parentContentType.id(),
                    childContentType.variable(), String.valueOf(
                            WebKeys.Relationship.RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal()));

            //Create Contentlets
            final ContentletDataGen parentContentletDataGen = new ContentletDataGen(parentContentType.id());
            final ContentletDataGen childContentletDataGen = new ContentletDataGen(childContentType.id());

            Contentlet contentletParent = parentContentletDataGen
                    .setProperty(textFieldString,"parent Contentlet").next();
            final Contentlet contentletParent2 = parentContentletDataGen
                    .setProperty(textFieldString,"parent Contentlet").next();

            final Contentlet contentletChild = childContentletDataGen
                    .setProperty(textFieldString,"child Contentlet").nextPersisted();
            final Contentlet contentletChild2 = childContentletDataGen
                    .setProperty(textFieldString,"child Contentlet 2").nextPersisted();
            final Contentlet contentletChild3 = childContentletDataGen
                    .setProperty(textFieldString,"child Contentlet 3").nextPersisted();
            final Contentlet contentletChild4 = childContentletDataGen
                    .setProperty(textFieldString,"child Contentlet 4").nextPersisted();

            final Relationship invalidRelationship = relationshipAPI
                    .getRelationshipFromField(relationshipField1, user);
            final Relationship validRelationship = relationshipAPI
                    .getRelationshipFromField(relationshipField2, user);

            //Relate contentlets
            ContentletRelationships contentletRelationships = new ContentletRelationships(
                    contentletParent);

            ContentletRelationships.ContentletRelationshipRecords invalidRecords = contentletRelationships.new ContentletRelationshipRecords(
                    invalidRelationship, true);
            invalidRecords.setRecords(CollectionsUtils.list(contentletChild, contentletChild2));
            contentletRelationships.getRelationshipsRecords().add(invalidRecords);

            ContentletRelationships.ContentletRelationshipRecords validRecords = contentletRelationships.new ContentletRelationshipRecords(
                    validRelationship, true);
            validRecords.setRecords(CollectionsUtils.list(contentletChild3));
            contentletRelationships.getRelationshipsRecords().add(validRecords);

            //Checkin of the parent to validate Relationships
            contentletParent = contentletAPI
                    .checkin(contentletParent, contentletRelationships, null, null, user, false);

            //List Related Contentlets
            List<Contentlet> relatedContent = contentletAPI
                    .getRelatedContent(contentletParent, invalidRelationship, user, false);
            assertNotNull(relatedContent);
            assertEquals(2, relatedContent.size());
            assertEquals(contentletChild.getIdentifier(), relatedContent.get(0).getIdentifier());
            assertEquals(contentletChild2.getIdentifier(), relatedContent.get(1).getIdentifier());

            relatedContent = contentletAPI
                    .getRelatedContent(contentletParent, validRelationship, user, false);
            assertNotNull(relatedContent);
            assertEquals(1, relatedContent.size());
            assertEquals(contentletChild3.getIdentifier(), relatedContent.get(0).getIdentifier());

            //Set a new related content for the valid relationship
            contentletRelationships = new ContentletRelationships(contentletParent2);

            invalidRecords = contentletRelationships.new ContentletRelationshipRecords(
                    invalidRelationship, true);
            invalidRecords.setRecords(CollectionsUtils.list(contentletChild, contentletChild2));
            contentletRelationships.getRelationshipsRecords().add(invalidRecords);

            validRecords = contentletRelationships.new ContentletRelationshipRecords(
                    validRelationship, true);
            validRecords.setRecords(CollectionsUtils.list(contentletChild4));
            contentletRelationships.getRelationshipsRecords().add(validRecords);

            //Checkin of the parent to validate Relationships
            contentletAPI
                    .checkin(contentletParent2, contentletRelationships, null, null, user, false);


        }finally {
            if(parentContentType != null){
                contentTypeAPI.delete(parentContentType);
            }
            if(childContentType != null){
                contentTypeAPI.delete(childContentType);
            }
        }
    }

    /**
     * This test is meant to test Relationship Cardinality Many to Many
     *
     * It creates 2 content types and create a relationship between them, then create 2 child contentlets
     * and 2 parent contentlets.
     * Then try to relate both child contentlets to both parent contentlets.
     *
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Test
    public void test_checkinContentlet_RelationshipManyToManyCardinality_Success() throws DotSecurityException, DotDataException{
        ContentType parentContentType = null;
        ContentType childContentType = null;
        try{
            //Create content types
            parentContentType = createContentType("parentContentType");
            childContentType = createContentType("childContentType");

            //Create Text and Relationship Fields
            final String textFieldString = "title";
            createTextField(textFieldString,parentContentType.id());
            createTextField(textFieldString,childContentType.id());

            createRelationshipField("relationship", parentContentType.id(),
                    childContentType.variable(), String.valueOf(
                            WebKeys.Relationship.RELATIONSHIP_CARDINALITY.MANY_TO_MANY.ordinal()));


            //Create Contentlets
            final ContentletDataGen parentContentletDataGen = new ContentletDataGen(parentContentType.id());
            final ContentletDataGen childContentletDataGen = new ContentletDataGen(childContentType.id());

            Contentlet contentletParent = parentContentletDataGen
                    .setProperty(textFieldString,"parent Contentlet").next();
            Contentlet contentletParent2 = parentContentletDataGen
                    .setProperty(textFieldString,"parent Contentlet 2").next();
            final Contentlet contentletChild = childContentletDataGen
                    .setProperty(textFieldString,"child Contentlet").nextPersisted();
            final Contentlet contentletChild2 = childContentletDataGen
                    .setProperty(textFieldString,"child Contentlet 2").nextPersisted();

            //Find Relationship
            final Relationship relationship = relationshipAPI.byParent(parentContentType).get(0);

            ContentletRelationships contentletRelationships = new ContentletRelationships(contentletParent);
            ContentletRelationships.ContentletRelationshipRecords records = contentletRelationships.new ContentletRelationshipRecords(
                    relationship, true);
            records.setRecords(CollectionsUtils.list(contentletChild,contentletChild2));
            contentletRelationships.getRelationshipsRecords().add(records);

            //Checkin of the parent to validate Relationships
            contentletParent = contentletAPI.checkin(contentletParent,contentletRelationships, null, null, user,false);

            //List Related Contentlets
            List<Contentlet> relatedContent = contentletAPI.getRelatedContent(contentletParent,relationship,user,false);
            assertNotNull(relatedContent);
            assertEquals(2,relatedContent.size());
            assertEquals(contentletChild.getIdentifier(),relatedContent.get(0).getIdentifier());
            assertEquals(contentletChild2.getIdentifier(),relatedContent.get(1).getIdentifier());

            //Relate records to the other parent
            contentletRelationships = new ContentletRelationships(contentletParent2);
            records = contentletRelationships.new ContentletRelationshipRecords(
                    relationship, true);
            records.setRecords(CollectionsUtils.list(contentletChild,contentletChild2));
            contentletRelationships.getRelationshipsRecords().add(records);

            //Checkin of the parent to validate Relationships
            contentletParent2 = contentletAPI
                    .checkin(contentletParent2, contentletRelationships, null, null, user, false);

            relatedContent = contentletAPI.getRelatedContent(contentletParent2,relationship,user,false);
            assertNotNull(relatedContent);
            assertEquals(2,relatedContent.size());
            assertEquals(contentletChild.getIdentifier(),relatedContent.get(0).getIdentifier());
            assertEquals(contentletChild2.getIdentifier(),relatedContent.get(1).getIdentifier());


        }finally {
            if(parentContentType != null){
                contentTypeAPI.delete(parentContentType);
            }
            if(childContentType != null){
                contentTypeAPI.delete(childContentType);
            }
        }
    }

    /**
     * This test is meant to test that you can not relate the contentlet to itself
     *
     * It creates a content type and create a relationship, then create a child contentlet
     * and try to relate to itself the contentlet, it throws a DotContentletValidationException.
     *
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Test(expected = DotContentletValidationException.class)
    public void test_checkinContentlet_RelationshipToItself_throwsDotContentletValidationException() throws DotSecurityException, DotDataException{
        ContentType parentContentType = null;
        try{
            //Create content type
            parentContentType = createContentType("parentContentType");

            //Create Text and Relationship Fields
            final String textFieldString = "title";
            createTextField(textFieldString,parentContentType.id());

            final Field relationshipField1 = createRelationshipField("invalidRelationship", parentContentType.id(),
                    parentContentType.variable(), String.valueOf(
                            WebKeys.Relationship.RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal()));

            final Field relationshipField2 = createRelationshipField("validRelationship", parentContentType.id(),
                    parentContentType.variable(), String.valueOf(
                            WebKeys.Relationship.RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal()));

            //Create Contentlets
            final ContentletDataGen contentletDataGen = new ContentletDataGen(parentContentType.id());
            Contentlet contentlet = contentletDataGen.setProperty(textFieldString,"parent Contentlet").nextPersisted();
            Contentlet contentlet2 = contentletDataGen.setProperty(textFieldString,"parent Contentlet2").nextPersisted();

            //Find Contentlet
            contentlet = contentletAPI.checkout(contentlet.getInode(),user,false);

            //Find Relationships
            final Relationship invalidRelationship = relationshipAPI
                    .getRelationshipFromField(relationshipField1, user);
            final Relationship validRelationship = relationshipAPI
                    .getRelationshipFromField(relationshipField2, user);

            //Relate contentlets
            final ContentletRelationships contentletRelationships = new ContentletRelationships(
                    contentlet);

            //Set invalid records
            final ContentletRelationships.ContentletRelationshipRecords invalidRecords = contentletRelationships.new ContentletRelationshipRecords(
                    invalidRelationship, true);
            invalidRecords.setRecords(CollectionsUtils.list(contentlet));
            contentletRelationships.getRelationshipsRecords().add(invalidRecords);

            //Set valid records
            final ContentletRelationships.ContentletRelationshipRecords validRecords = contentletRelationships.new ContentletRelationshipRecords(
                    validRelationship, true);
            validRecords.setRecords(CollectionsUtils.list(contentlet2));
            contentletRelationships.getRelationshipsRecords().add(validRecords);

            //Checkin again the contentlet with the relationship to itself
            contentletAPI.checkin(contentlet,contentletRelationships, null, null, user,false);

        }finally {
            if(parentContentType != null){
                contentTypeAPI.delete(parentContentType);
            }
        }
    }

    private ContentType createContentType(final String name) throws DotSecurityException, DotDataException {
        return contentTypeAPI.save(ContentTypeBuilder.builder(SimpleContentType.class).folder(
                FolderAPI.SYSTEM_FOLDER).host(Host.SYSTEM_HOST).name(name)
                .owner(user.getUserId()).build());
    }

    private Field createRelationshipField(final String relationshipName, final String parentTypeId,
                                               final String childTypeVar, final String cardinality)
            throws DotSecurityException, DotDataException {

        final Field field = FieldBuilder.builder(RelationshipField.class).name(relationshipName)
                .contentTypeId(parentTypeId).values(cardinality).relationType(childTypeVar).build();

        return fieldAPI.save(field, user);
    }

    private Field createTextField(final String fieldName, final String contentTypeId)
            throws DotSecurityException, DotDataException {

        final Field field = FieldBuilder.builder(TextField.class).name(fieldName).contentTypeId(contentTypeId).build();

        return fieldAPI.save(field, user);
    }
}