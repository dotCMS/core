package com.dotcms.publisher.business;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.business.WrapInTransaction;
import com.dotcms.experiments.model.Experiment;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.business.PublishAuditStatus.Status;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.mapper.PublishQueueMapper;
import com.dotcms.publisher.util.PublisherUtil;
import com.dotcms.publisher.util.PusheableAsset;
import com.dotcms.publishing.PublisherConfig.DeliveryStrategy;
import com.dotcms.system.event.local.business.LocalSystemEventsAPI;
import com.dotcms.system.event.local.type.publish.AddedToQueueEvent;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.FactoryLocator;
import com.dotmarketing.business.NoSuchUserException;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.cms.factories.PublicCompanyFactory;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.db.Params;
import com.dotmarketing.common.util.SQLUtil;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotHibernateException;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.exception.InvalidLicenseException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.structure.factories.StructureFactory;
import com.dotmarketing.portlets.structure.model.Structure;
import com.dotmarketing.quartz.QuartzUtils;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PushPublishLogger;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.Company;
import com.dotmarketing.portlets.rules.model.Rule;
import com.dotmarketing.util.PortletID;
import com.liferay.portal.model.User;
import io.vavr.Lazy;
import io.vavr.control.Try;
import org.apache.commons.lang.StringUtils;
import org.apache.felix.framework.OSGIUtil;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.ObjectAlreadyExistsException;
import org.quartz.Scheduler;
import org.quartz.SimpleTrigger;
import org.quartz.Trigger;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.dotcms.util.CollectionsUtils.list;

/**
 * Provides utility methods to interact with asset information added to the
 * Publishing Queue. When the user selects one or more assets to be pushed, they
 * are added to a queue that the Push Publishing mechanism uses to add them to a
 * specific bundle and sends them to the destination server(s).
 * 
 * @author Alberto
 * @version 1.0
 * @since Oct 10, 2012
 *
 */
public class PublisherAPIImpl extends PublisherAPI{

	private final PublishQueueMapper mapper;

	private static PublisherAPIImpl instance= null;

	private final LocalSystemEventsAPI localSystemEventsAPI = APILocator.getLocalSystemEventsAPI();

	/**
	 * Returns a single instance of this class.
	 * 
	 * @return An instance of {@link PublisherAPI}.
	 */
	public static PublisherAPIImpl getInstance() {
		if(instance==null){
			instance = new PublisherAPIImpl();
		}

		return instance;
	}

	/**
	 * Default class constructor.
	 */
	protected PublisherAPIImpl(){
		mapper = new PublishQueueMapper();
	}

	private static final String MANDATORY_FIELDS=
										"operation, "+
										"asset, "+
										"entered_date, "+
										"language_id, "+
										"publish_date, "+
										"type, "+
										"bundle_id ";

	private static final String MANDATORY_PLACE_HOLDER = "?,?,?,?,?,?,?" ;

	private static final String INSERTSQL="insert into publishing_queue("+MANDATORY_FIELDS+") values("+MANDATORY_PLACE_HOLDER+")";
	private static final String SELECT_ASSET ="SELECT asset FROM publishing_queue WHERE bundle_id = ?";

	@Override
    public Map<String, Object> addContentsToPublish ( List<String> identifiers, String bundleId, Date publishDate, User user ) throws DotPublisherException {
    	return addAssetsToQueue(identifiers, bundleId, publishDate, user, ADD_OR_UPDATE_ELEMENT, DeliveryStrategy.ALL_ENDPOINTS);
    }

	@Override
    public Map<String, Object> addContentsToPublish ( List<String> identifiers, String bundleId, Date publishDate, User user, DeliveryStrategy deliveryStrategy) throws DotPublisherException {
    	return addAssetsToQueue(identifiers, bundleId, publishDate, user, ADD_OR_UPDATE_ELEMENT, deliveryStrategy);
    }

	@Override
    public Map<String, Object> addContentsToUnpublish ( List<String> identifiers, String bundleId, Date unpublishDate, User user ) throws DotPublisherException {
    	return addAssetsToQueue(identifiers, bundleId, unpublishDate, user, DELETE_ELEMENT, DeliveryStrategy.ALL_ENDPOINTS);
    }

	@Override
    public Map<String, Object> addContentsToUnpublish ( List<String> identifiers, String bundleId, Date unpublishDate, User user, DeliveryStrategy deliveryStrategy) throws DotPublisherException {
    	return addAssetsToQueue(identifiers, bundleId, unpublishDate, user, DELETE_ELEMENT, deliveryStrategy);
    }

	@Override
    public Map<String, Object> addContentsToPublish(final List<String> identifiers, final String bundleId,
			final Date publishDate, final User user, final DeliveryStrategy deliveryStrategy,
			final boolean allOrNothing) throws DotPublisherException {
    	return addAssetsToQueue(identifiers, bundleId, publishDate, user, ADD_OR_UPDATE_ELEMENT, deliveryStrategy, allOrNothing);
    }

	@Override
    public Map<String, Object> addContentsToUnpublish(final List<String> identifiers, final String bundleId,
			final Date unpublishDate, final User user, final DeliveryStrategy deliveryStrategy,
			final boolean allOrNothing) throws DotPublisherException {
    	return addAssetsToQueue(identifiers, bundleId, unpublishDate, user, DELETE_ELEMENT, deliveryStrategy, allOrNothing);
    }

    @Override
	public Map<String, Object> saveBundleAssets(List<String> identifiers, String bundleId,
			User user) throws DotPublisherException {
    	return addAssetsToQueue(identifiers, bundleId, null, user, -1, DeliveryStrategy.ALL_ENDPOINTS);
	}

	/**
	 * Adds a list of given identifiers to the Push Publish Queue. Each asset in
	 * the queue table will be analyzed and classified depending on its type:
	 * OSGi bundle, Content Type, Contentlet, Category, etc. An asset might not
	 * make it to the queue if one of the following conditions applies:
	 * <ol>
	 * <li>The user doesn't have permissions to access the selected asset(s).</li>
	 * <li>The type of asset is not currently supported by the Push Publish
	 * mechanism.</li>
	 * </ol>
	 *
	 * @param identifiers
	 *            - Identifiers to add to the Push Publish Queue.
	 * @param bundleId
	 *            - The id of the bundle the assets will be part of.
	 * @param operationDate
	 *            - When to apply the operation.
	 * @param user
	 *            - The current user.
	 * @param operationType
	 *            - Publish/Un-publish.
	 * @param deliveryStrategy
	 *            - Send the bundle to all end-points, or to the failed ones only.
	 * @return A map with the results of the operation, this map contains 3
	 *         properties:
	 *         <ul>
	 *         <li><strong>total</strong>: The total number of assets added to
	 *         the queue.</li>
	 *         <li><strong>errors</strong>: The number of assets that failed to
	 *         be added to the queue.</li>
	 *         <li><strong>errorMessages</strong>: The list of error messages
	 *         for the failed assets, including ids that match no pusheable
	 *         asset, which are not added to the queue.</li>
	 *         </ul>
	 * @throws DotPublisherException
	 *             An error occurred during the analysis of data that is being
	 *             added to the queue.
	 */
	@WrapInTransaction
    public Map<String, Object> addAssetsToQueue(final List<String> identifiers,
												 final String bundleId,
												 final Date operationDate,
												 final User user,
												 final long operationType,
												 final DeliveryStrategy deliveryStrategy) throws DotPublisherException {
		return addAssetsToQueue(identifiers, bundleId, operationDate, user, operationType, deliveryStrategy, false);
	}

	/**
	 * Adds the given identifiers to the Push Publish Queue, like
	 * {@link #addAssetsToQueue(List, String, Date, User, long, DeliveryStrategy)}. Every identifier
	 * is resolved and checked before any is added. With {@code allOrNothing}, none is added when
	 * any one of them is reported as an error, so an existing bundle is never re-sent in part, and
	 * an identifier that no longer matches any asset is skipped instead of being reported. One
	 * whose lookup fails, for instance because the user may not use it, is still reported, and so
	 * is a call where every identifier was skipped, since nothing would be left to send.
	 *
	 * @param identifiers      identifiers to add to the Push Publish Queue
	 * @param bundleId         the id of the bundle the assets will be part of
	 * @param operationDate    when to apply the operation
	 * @param user             the current user
	 * @param operationType    publish, un-publish, or added by browsing
	 * @param deliveryStrategy send the bundle to all end-points, or to the failed ones only
	 * @param allOrNothing     add every identifier or none of them
	 * @return the same summary map as the method above
	 * @throws DotPublisherException an error occurred during the analysis of the data being added
	 */
	@WrapInTransaction
	public Map<String, Object> addAssetsToQueue(final List<String> identifiers,
												 final String bundleId,
												 final Date operationDate,
												 final User user,
												 final long operationType,
												 final DeliveryStrategy deliveryStrategy,
												 final boolean allOrNothing) throws DotPublisherException {

        //Map to store the results and errors adding Assets to que Queue
        final Map<String, Object> resultMap = new HashMap<>();
        final List<String> errorsList = new ArrayList<>();

    	  if ( identifiers != null ) {
    		  String idToProcess = null;
    		  // (identifier, resolved type) pairs, inserted once every identifier has been checked
    		  final List<Map.Entry<String, String>> assetsToAdd = new ArrayList<>();

              try {
				  Collection<String> assets = getAssets(bundleId);

				  for ( String identifier : identifiers ) {
					  idToProcess = identifier;

					  if (assets.contains(identifier)){
						throw new AssetAlreadyLinkWithBundleException( user, identifier );
					  }

                      PermissionAPI strPerAPI = APILocator.getPermissionAPI();

                      String type = "";
                      // set when an asset lookup throws, e.g. the user may not use a rule, so the
                      // id is reported instead of being taken for a missing asset
                      boolean lookupFailed = false;

                      //First verify what kind of element we want to publish in order to avoid unnecessary calls
                      if ( identifier.contains( "user_" ) ) {//Trying to publish a user
                          try {
                              if ( userExists( identifier ) ) {
                                  type = PusheableAsset.USER.getType();
                              }
                          } catch ( final DotDataException | DotSecurityException e ) {
                              lookupFailed = true;
                              Logger.debug(this, () -> "Could not look up the user of " + identifier + ": " + e.getMessage());
                          }
                      } else if ( identifier.contains( ".jar" ) ) {//Trying to publish an OSGI jar bundle
                          if ( pluginJarExists( identifier ) ) {
                              type = PusheableAsset.OSGI.getType();
                          }
                      } else {
                          Identifier iden = APILocator.getIdentifierAPI().find( identifier );

                          if ( !UtilMethods.isSet( iden.getId() ) ) { // we have an inode, not an identifier
                              try {
                                  // check if it is a Content Type
                                  Structure contentType = null;
                                  List<Structure> contentTypes = StructureFactory.getStructures();
                                  for ( Structure contentTypeItem : contentTypes ) {
                                      if ( contentTypeItem.getInode().equals( identifier ) ) {
                                          contentType = contentTypeItem;
                                          type = PusheableAsset.CONTENT_TYPE.getType();
                                      }
                                  }
                                  if ( UtilMethods.isSet( contentType ) ) {
                                      if ( !strPerAPI.doesUserHavePermission( contentType, PermissionAPI.PERMISSION_PUBLISH, user ) ) {
                                          //Generate and append the error message
                                          appendError( errorsList, ErrorType.PERMISSION, user, "structure", contentType.getName(), contentType.getIdentifier() );
                                          continue;
                                      }
                                  }
                                  Folder folder;
								  Lazy<Optional<Experiment>> lazyExperiment = Lazy.of(()-> {
									  try {
										  return APILocator.getExperimentsAPI().find(identifier, user);
									  } catch (DotDataException | DotSecurityException e) {
										  throw new RuntimeException(e);
									  }
								  });

                                  // check if it is a category
                                  if ( !UtilMethods.isSet(type) && CATEGORY.equals( identifier ) ) {
                                      type = PusheableAsset.CATEGORY.getType();
                                  } // check if it is a language
                                  else if(!UtilMethods.isSet(type) && APILocator.getLanguageAPI().isAssetTypeLanguage(identifier)) {
                                      type = PusheableAsset.LANGUAGE.getType();
                                  } // Check if it's a Rule
                                  else if (!UtilMethods.isSet(type) && APILocator.getRulesAPI()
  										.getRuleById(identifier, user, false) != null) {
                                	  type = PusheableAsset.RULE.getType();
                                  }
                                  // check if it is a folder
                                  else if ( !UtilMethods.isSet(type) && UtilMethods.isSet( folder = APILocator.getFolderAPI().find( identifier, user, false ) ) ) {
                                      if ( !strPerAPI.doesUserHavePermission( folder, PermissionAPI.PERMISSION_PUBLISH, user ) ) {
                                          //Generate and append the error message
                                          appendError( errorsList, ErrorType.PERMISSION, user, "folder", folder.getName(), folder.getIdentifier() );
                                          continue;
                                      }
                                      type = PusheableAsset.FOLDER.getType();
                                  }  // check if it is an Experiment
								  else if ( !UtilMethods.isSet(type) && lazyExperiment.get().isPresent()) {
									  final Experiment experiment = lazyExperiment.get().get();
									  Logger.debug(this, () -> "Experiment found: " + experiment.pageId());
									  Logger.debug(this, "Content: " + APILocator.getContentletAPI()
											  .findContentletByIdentifierAnyLanguage(experiment.pageId()));

									  final HTMLPageAsset pageAsset = APILocator.getHTMLPageAssetAPI().fromContentlet(
											  APILocator.getContentletAPI().findContentletByIdentifierAnyLanguage(experiment.pageId()));

									  Logger.debug(this, () -> "Page asset found: " + pageAsset);

									  if ( !strPerAPI.doesUserHavePermission( pageAsset, PermissionAPI.PERMISSION_PUBLISH, user ) ) {
										  //Generate and append the error message
										  appendError( errorsList, ErrorType.PERMISSION, user, "page", pageAsset.getName(), pageAsset.getIdentifier() );
										  continue;
									  }
									  type = PusheableAsset.EXPERIMENT.getType();
								  }
                              } catch ( Exception ex ) {
                                  // a type found before the failure, such as a content type whose
                                  // Publish check threw, is dropped so the id is reported, not queued
                                  type = "";
                                  lookupFailed = true;
                                  Logger.debug(this, () -> "Id " + identifier + " did not match the inode lookups: " + ex.getMessage());
                              }
                              if ( !UtilMethods.isSet( type ) ) {
                                  try {
                                      type = findWorkflowSchemeType( identifier );
                                  } catch ( final DotDataException | DotSecurityException | RuntimeException e ) {
                                      lookupFailed = true;
                                      Logger.debug(this, () -> "Could not look up workflow scheme " + identifier + ": " + e.getMessage());
                                  }
                              }
                          } else {
							  if ( !iden.getAssetType().equalsIgnoreCase("folder") && !strPerAPI.doesUserHavePermission( iden, PermissionAPI.PERMISSION_PUBLISH, user ) ) {
                                  //Generate and append the error message
                                  appendError( errorsList, ErrorType.PERMISSION, user, iden.getAssetType(), null, iden.getId() );
                                  continue;
                              }
                              type = UtilMethods.isSet( APILocator.getHostAPI().find( identifier, user, false ) ) ? PusheableAsset.SITE.getType() : iden.getAssetType();
                          }
                      }

                      if ( !UtilMethods.isSet( type ) ) {
                          // No asset of any pusheable type has this id. In all-or-nothing mode
                          // (retry, Publish & Expire) an id that every lookup found missing is
                          // skipped, since the asset was deleted after it was added to the bundle
                          // and must not block the rest of a retry; Publish & Expire refuses the
                          // operation once it sees an asset was skipped. An id whose lookup failed,
                          // and any id in the other mode, is reported. Neither queues a row with an
                          // empty type
                          if ( allOrNothing && !lookupFailed ) {
                              Logger.debug( this, () -> "Skipping " + identifier + " in bundle " + bundleId
                                      + ": it no longer matches any asset" );
                          } else {
                              appendError( errorsList, ErrorType.DATA, user, type, "", identifier );
                          }
                          continue;
                      }

                      if ( !canAddToBundle( type, identifier, user ) ) {
                          appendError( errorsList, ErrorType.PERMISSION, user, type, identifier, identifier );
                          continue;
                      }

                      assetsToAdd.add( Map.entry( identifier, type ) );
                  }

                  if ( allOrNothing && errorsList.isEmpty() && assetsToAdd.isEmpty() && !identifiers.isEmpty() ) {
                      // every asset was skipped because none exists anymore: refuse rather than
                      // report success for a bundle that would be sent with nothing in it
                      errorsList.add( String.format( "None of the assets of bundle %s exist anymore", bundleId ) );
                  }

                  if ( allOrNothing && !errorsList.isEmpty() ) {
                      Logger.debug( this, () -> "No asset was added to bundle " + bundleId + ": "
                              + errorsList.size() + " of its assets could not be added" );
                      assetsToAdd.clear();
                  }

                  for ( final Map.Entry<String, String> asset : assetsToAdd ) {
                      final String identifier = asset.getKey();
                      final String type = asset.getValue();
                      idToProcess = identifier;

                      final DotConnect dc = new DotConnect();
                      dc.setSQL( INSERTSQL );
                      String action = operationType==ADD_OR_UPDATE_ELEMENT?"Publish":operationType==DELETE_ELEMENT?"Delete":"Added by Browsing";
                      dc.addParam( operationType );

                      dc.addObject( identifier ); //asset
                      dc.addParam( new Date() ); // entered date
                      dc.addObject( 1 ); // language id //TODO: We are not using this property, we will try to push the content regardless of the language

                      if(UtilMethods.isSet(operationDate)) {
                    	  dc.addParam( operationDate );
                      } else {
                    	  dc.addObject(null);
                      }

                      dc.addObject( type );
                      dc.addObject( bundleId );
                      dc.loadResult();
                      PushPublishLogger.log(getClass(), "Asset added to Push Publish Queue. Action: "+action+", Asset Type: " + type + ", Asset Id: " + identifier, bundleId, user);
                  }
              } catch ( Exception e ) {

                  Logger.error( PublisherAPIImpl.class, e.getMessage(), e );
                  throw new DotPublisherException( "Unable to add element " + idToProcess + " to publish queue table: " + e.getMessage(), e );
              }
		  }

    	  Map<String, Object> dataMap = Map.of("deliveryStrategy", deliveryStrategy);
		  firePublisherQueueNow(dataMap);

		  //Preparing and returning the response status object
		  resultMap.put( "errorMessages", errorsList );
		  resultMap.put( "errors", errorsList.size() );
		  resultMap.put( "bundleId", bundleId );
		  resultMap.put( "total", identifiers != null ? identifiers.size() : 0 );

		  //Triggering event listener
		  try {

			  HibernateUtil.addCommitListener(() -> this.sendQueueElements(bundleId), 1000);
		  } catch (DotHibernateException e) {
			  Logger.error(this, e.getMessage(), e);
		  }

		return resultMap;
    }

    /**
     * Returns the pusheable type of a workflow scheme when the given id or variable names one,
     * or an empty string when no scheme has it. Without an Enterprise license no scheme can be
     * pushed, so that also counts as "not a workflow scheme". Any other failure is thrown, so the
     * id is reported instead of being taken for a missing asset.
     *
     * @param identifier the asset id being added to the queue
     * @return the workflow scheme type, or an empty string
     * @throws DotDataException     if the scheme could not be read
     * @throws DotSecurityException if the scheme could not be read for permission reasons
     */
    private String findWorkflowSchemeType(final String identifier)
            throws DotDataException, DotSecurityException {
        try {
            return UtilMethods.isSet(APILocator.getWorkflowAPI().findScheme(identifier))
                    ? PusheableAsset.WORKFLOW.getType() : "";
        } catch (final DoesNotExistException | InvalidLicenseException e) {
            Logger.debug(this, () -> "Not a workflow scheme: " + identifier);
            return "";
        }
    }

    /**
     * Tells whether the user a {@code user_} id names exists. The user id is what follows the
     * first underscore, as the bundler reads it.
     *
     * @param identifier the asset id being added to the queue
     * @return {@code true} if the user exists
     * @throws DotDataException     if the user could not be read
     * @throws DotSecurityException if the user could not be read for permission reasons
     */
    private static boolean userExists(final String identifier) throws DotDataException, DotSecurityException {
        final String userId = identifier.substring(identifier.indexOf('_') + 1);
        if (!UtilMethods.isSet(userId)) {
            return false;
        }
        try {
            return UtilMethods.isSet(APILocator.getUserAPI().loadUserById(userId));
        } catch (final NoSuchUserException e) {
            return false;
        }
    }

    /**
     * Tells whether a {@code .jar} id names a plugin in the OSGi deploy folder, where the bundler
     * reads it from. An id holding a path separator names no plugin, so files outside that folder
     * are never looked at.
     *
     * @param identifier the asset id being added to the queue
     * @return {@code true} if the jar is in the deploy folder
     */
    private static boolean pluginJarExists(final String identifier) {
        if (identifier.contains("/") || identifier.contains("\\")) {
            return false;
        }
        return Paths.get(OSGIUtil.getInstance().getFelixDeployPath(), identifier).toFile().isFile();
    }

    private void sendQueueElements (final String bundleId) {

		try {

			this.localSystemEventsAPI.asyncNotify(new AddedToQueueEvent(getQueueElementsByBundleId(bundleId)));
		} catch (DotPublisherException e) {
			Logger.error(this, e.getMessage(), e);
		}
	}

    @Override
    public void firePublisherQueueNow(Map<String, Object> dataMap){
		try {
		    Scheduler sched = QuartzUtils.getScheduler();
		    JobDetail job = sched.getJobDetail("PublishQueueJob"  , "dotcms_jobs");
			if(job==null) {
				return;
			}
			job.setJobDataMap(new JobDataMap(dataMap));
			Calendar calendar = Calendar.getInstance();
			calendar.add(Calendar.SECOND, Config.getIntProperty("PUSH_PUBLISHING_FIRING_DELAY_SEC", 2));
			//SCHEDULE PUBLISH QUEUE JOB for NOW
			Trigger trigger = new SimpleTrigger("PublishQueueJob"+ System.currentTimeMillis(),calendar.getTime() );
			trigger.setJobName(job.getName());
			trigger.setJobGroup(job.getGroup());
			trigger.setJobDataMap(job.getJobDataMap());
			sched.scheduleJob(trigger);
		} catch (ObjectAlreadyExistsException e) {
			// Quartz will throw this error if it is already running
		    Logger.debug(this.getClass(), e.getMessage(),e);
		} catch (Exception e) {
		    Logger.error(this.getClass(), e.getMessage(),e);
		}
    }

    /**
     * Tells whether the user may add an asset of the given type to a bundle, for the types whose
     * own permissions are not checked while the type is resolved. Users, plugins, categories,
     * languages and workflow schemes need the tool that manages them (a CMS Administrator holds
     * every tool); a rule needs the Rules API's Publish check on it, and Publish on the page of the
     * experiment it belongs to, if any; a folder needs the Publish permission on it; an identifier
     * whose type could not be resolved, a workflow scheme id included when the lookups before the
     * workflow one do not fail, is accepted from a CMS Administrator only. Every other type was
     * already checked by {@link #addAssetsToQueue(List, String, Date, User, long, DeliveryStrategy, boolean)}
     * while its type was resolved, and refused there without the permission: an asset found by its
     * identifier (contentlet, page, template, container, link, site) needs Publish on that
     * identifier, a content type needs Publish on the content type, and an experiment needs
     * Publish on its page.
     *
     * @param type       the asset type resolved for the identifier
     * @param identifier the asset identifier
     * @param user       the user adding the asset
     * @return {@code true} when the asset may be added
     */
    private boolean canAddToBundle(final String type, final String identifier, final User user) {
        try {
            if (!UtilMethods.isSet(type)) {
                return APILocator.getUserAPI().isCMSAdmin(user);
            }
            final String portletId = managingPortlet(type);
            if (portletId != null) {
                return APILocator.getUserAPI().isCMSAdmin(user)
                        || APILocator.getLayoutAPI().doesUserHaveAccessToPortlet(portletId, user);
            }
            final PermissionAPI permissionAPI = APILocator.getPermissionAPI();
            if (PusheableAsset.RULE.getType().equals(type)) {
                final Rule rule = APILocator.getRulesAPI()
                        .getRuleById(identifier, APILocator.systemUser(), false);
                if (rule == null || !APILocator.getRulesAPI()
                        .doesUserHaveRulePermission(rule, PermissionAPI.PERMISSION_PUBLISH, user, false)) {
                    return false;
                }
                // an experiment's rule is published like the experiment: with Publish on its page
                final Optional<Experiment> experiment = UtilMethods.isSet(rule.getParent())
                        ? FactoryLocator.getExperimentsFactory().find(rule.getParent())
                        : Optional.empty();
                if (experiment.isPresent()) {
                    final Contentlet page = APILocator.getContentletAPI()
                            .findContentletByIdentifierAnyLanguage(experiment.get().pageId());
                    return page != null
                            && permissionAPI.doesUserHavePermission(page, PermissionAPI.PERMISSION_PUBLISH, user);
                }
                return true;
            }
            if (PusheableAsset.FOLDER.getType().equals(type)) {
                final Folder folder = APILocator.getFolderAPI()
                        .find(identifier, APILocator.systemUser(), false);
                return folder != null && UtilMethods.isSet(folder.getInode())
                        && permissionAPI.doesUserHavePermission(folder, PermissionAPI.PERMISSION_PUBLISH, user);
            }
            return true;
        } catch (final DotDataException | DotSecurityException e) {
            Logger.warn(this, "Unable to check whether an asset of type " + type
                    + " may be added to a bundle: " + e.getMessage());
            return false;
        }
    }

    /**
     * The tool that manages the assets of the given type, for the types that are not
     * permissioned one by one.
     *
     * @param type the asset type
     * @return the portlet id, or {@code null} when the type is permissioned on its own
     */
    private static String managingPortlet(final String type) {
        if (PusheableAsset.USER.getType().equals(type)) {
            return PortletID.USERS.toString();
        } else if (PusheableAsset.OSGI.getType().equals(type)) {
            return PortletID.DYNAMIC_PLUGINS.toString();
        } else if (PusheableAsset.CATEGORY.getType().equals(type)) {
            return PortletID.CATEGORIES.toString();
        } else if (PusheableAsset.LANGUAGE.getType().equals(type)) {
            return PortletID.LOCALES.toString();
        } else if (PusheableAsset.WORKFLOW.getType().equals(type)) {
            return PortletID.WORKFLOW_SCHEMES.toString();
        }
        return null;
    }

    /**
     * 
     * @param bundleId
     * @return
     * @throws DotDataException
     */
	private Collection<String> getAssets(String bundleId) throws DotDataException {
		DotConnect dc = new DotConnect();
		dc.setSQL( SELECT_ASSET );

		dc.addParam( bundleId );
		List<Map<String, Object>> maps = dc.loadObjectResults();
		List<String> result = new ArrayList<>();

		for (Map<String, Object> map : maps) {
			Object asset = map.get("asset");
			result.add( asset.toString() );
		}

		return result;
	}

	/**
	 * Utility enum to identify the type of error that might be generated during
	 * the addition of assets to the publishing queue.
	 * 
	 * @author Jose Castro
	 * @version 1.0
	 * @since Mar 9, 2016
	 *
	 */
    private enum ErrorType {
		PERMISSION,
		DATA
	}

	/**
	 * Generate and append error messages in case anything goes wrong when
	 * adding the selected assets to the publishing queue. An asset might failed
	 * to be added to the queue under the following circumstances:
	 * <ul>
	 * <li>The user does not have permissions to access it.</li>
	 * <li>The asset type is not valid for Push Publish (is not pusheable).</li>
	 * <li>The asset does not exist in the database anymore.</li>
	 * </ul>
	 * 
	 * @param errorsList
	 *            - The list of errors reported during the execution process.
	 * @param errorType
	 *            - The {@link ErrorType} marking the root cause of the problem.
	 * @param user
	 *            - The {@link User} performing the action.
	 * @param assetType
	 *            - The type of asset that presented a problem (optional).
	 * @param assetName
	 *            - The name of the asset that presented a problem (optional).
	 * @param identifier
	 *            - The asset identifier that presented a problem.
	 */
    private void appendError ( List<String> errorsList, ErrorType errorType, User user, String assetType, String assetName, String identifier ) {

        //First we should get the authentication type for this company
        Company company = PublicCompanyFactory.getDefaultCompany();
        String authType = company.getAuthType();

        String userData;
        if ( authType.equals( Company.AUTH_TYPE_ID ) ) {
            userData = user.getUserId();
        } else {
            userData = user.getEmailAddress();
        }

        if (assetName == null) {
            assetName = PublishAuditUtil.getInstance().getTitle( assetType, identifier );
        }

        //Generate and append the error message
		String logErrorMessage = "";
		String uiErrorMessage = "";
		switch (errorType) {
		case PERMISSION:
			logErrorMessage = "User: " + userData + " does not have Publish Permission over " + assetType + ": "
					+ identifier;
			uiErrorMessage = "User: " + userData + " does not have Publish Permission over " + assetType + ": " + assetName;
			break;
		case DATA:
			logErrorMessage = "Object " + identifier + " cannot be mapped to a valid pusheable type";
			uiErrorMessage = "Object " + (StringUtils.isNotBlank(assetName) ? assetName : identifier)
					+ " cannot be mapped to a valid pusheable type";
			break;
		}
        Logger.warn( PublisherAPIImpl.class, logErrorMessage );
        errorsList.add( uiErrorMessage );
    }

    private static final String TREE_QUERY = "select * from tree where child = ? or parent = ?";

    @CloseDBIfOpened
    @Override
	public List<Map<String,Object>> getContentTreeMatrix(final String id) throws DotPublisherException {
		List<Map<String,Object>> res = null;
		DotConnect dc=new DotConnect();
		dc.setSQL(TREE_QUERY);
		dc.addParam(id);
		dc.addParam(id);

		try {
			res = dc.loadObjectResults();
		} catch (Exception e) {
			Logger.error(PublisherAPIImpl.class,e.getMessage(),e);
			throw new DotPublisherException("Unable find tree:" + e.getMessage(), e);
		}
		return res;
	}

    private static final String MULTI_TREE_QUERY = "select multi_tree.* from multi_tree join contentlet_version_info page_version on page_version.identifier = multi_tree.parent1 "
    		+ "join container_version_info on container_version_info.identifier = multi_tree.parent2 "
    		+ "join contentlet_version_info on contentlet_version_info.identifier = multi_tree.child where multi_tree.child = ? "
    		+ "and page_version.deleted = ? and container_version_info.deleted = ? and contentlet_version_info.deleted = ?";

	@CloseDBIfOpened
	@Override
	public List<Map<String,Object>> getContentMultiTreeMatrix(final String id) throws DotPublisherException {
		List<Map<String,Object>> res = null;
		DotConnect dc=new DotConnect();
		dc.setSQL(MULTI_TREE_QUERY);
		dc.addParam(id);
		dc.addParam(Boolean.FALSE);
		dc.addParam(Boolean.FALSE);
		dc.addParam(Boolean.FALSE);
		try {
			res = dc.loadObjectResults();
		} catch (Exception e) {
			Logger.error(PublisherAPIImpl.class,e.getMessage(),e);
			throw new DotPublisherException("Unable find multi tree:" + e.getMessage(), e);
		}

		return res;
	}

	private static final String GETENTRIESBYSTATUS =
			"SELECT a.bundle_id, p.entered_date, p.asset, a.status, p.operation "+
			"FROM publishing_queue p, publishing_queue_audit a "+
			"where p.bundle_id = a.bundle_id "+
			"and a.status = ? ";

	@CloseDBIfOpened
	@Override
	public List<Map<String,Object>> getQueueElementsByStatus(Status status) throws DotPublisherException {
		try{
			DotConnect dc = new DotConnect();
			dc.setSQL(GETENTRIESBYSTATUS);

			dc.addParam(status.getCode());

			return dc.loadObjectResults();
		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to get list of elements with error:"+e.getMessage(), e);
		}
	}

	private static final String GETENTRIES =
			"SELECT * "+
			"FROM publishing_queue p order by bundle_id ";

	@Override
	@CloseDBIfOpened
	public List<PublishQueueElement> getQueueElements() throws DotPublisherException {
		try{
			DotConnect dc = new DotConnect();
			dc.setSQL(GETENTRIES);
			return mapper.mapRows(dc.loadObjectResults());
		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to get list of elements with error:"+e.getMessage(), e);
		}
	}

	private static final String COUNTENTRIES="select count(*) as count from publishing_queue ";

	@Override
	@CloseDBIfOpened
	public Integer countQueueElements() throws DotPublisherException {
		try{
			DotConnect dc = new DotConnect();
			dc.setSQL(COUNTENTRIES);

			return Integer.parseInt(dc.loadObjectResults().get(0).get("count").toString());
		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to get list of elements with error:"+e.getMessage(), e);
		}
	}

	private static final String ETENTRIESGROUPED=
			"SELECT a.bundle_id, p.entered_date, a.status, p.operation " +
			"FROM publishing_queue p, publishing_queue_audit a " +
			"where p.bundle_id = a.bundle_id group by bundle_id ";

	@CloseDBIfOpened
	@Override
	public List<Map<String,Object>> getQueueElementsGroupByBundleId() throws DotPublisherException {
		try{
			DotConnect dc = new DotConnect();
			dc.setSQL(ETENTRIESGROUPED);
			return dc.loadObjectResults();
		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to get list of elements with error:"+e.getMessage(), e);
		}
	}

	@CloseDBIfOpened
	@Override
	public List<Map<String,Object>> getQueueElementsGroupByBundleId(String offset, String limit) throws DotPublisherException {
		try{
			DotConnect dc = new DotConnect();
			dc.setSQL(ETENTRIESGROUPED);
			dc.setStartRow(offset);
			dc.setMaxRows(limit);

			return dc.loadObjectResults();
		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to get list of elements with error:"+e.getMessage(), e);
		}
	}

	private static final String ETBUNDLES="select distinct(bundle_id) as bundle_id, publish_date, operation from publishing_queue where publish_date is not null order by publish_date";

	private static final String COUNTBUNDLES="select count(distinct(bundle_id)) as bundle_count from publishing_queue where publish_date is not null";

	@CloseDBIfOpened
	@Override
	public Integer countQueueBundleIds() throws DotPublisherException {
		DotConnect dc = new DotConnect();
		dc.setSQL(COUNTBUNDLES);
		try{
			Object total = dc.loadObjectResults().get(0).get("bundle_count");
			return Integer.parseInt(total.toString());
		}
		catch(Exception e){
			Logger.error(PublisherAPIImpl.class, e.getMessage());
			throw new DotPublisherException(e.getMessage(),e);
		}
	}

	@Override
	@CloseDBIfOpened
	public List<Map<String,Object>> getQueueBundleIds(final int limit, final int offest) throws DotPublisherException {
		try{
			DotConnect dc = new DotConnect();
			dc.setSQL(ETBUNDLES);
			dc.setMaxRows(limit);
			dc.setStartRow(offest);
			return dc.loadObjectResults();
		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to get list of elements with error:"+e.getMessage(), e);
		}
	}

	/**
	 * Shared FROM/WHERE that defines the "scheduled" tier surfaced by the v1 publishing API:
	 * bundles pushed with a future publish date that {@link PublisherQueueJob} has not picked up
	 * yet. They exist in {@code publishing_queue} (non-null {@code publish_date}) but have NO row
	 * in {@code publishing_queue_audit}. The {@code publish_date IS NOT NULL} guard intentionally
	 * excludes unpushed/draft bundles (which also lack an audit row) — same criterion the legacy
	 * Queue tab used via {@link #getQueueBundleIds(int, int)}.
	 */
	private static final String SCHEDULED_BUNDLES_FROM_WHERE =
			"FROM publishing_queue pq " +
			"JOIN publishing_bundle pb ON pq.bundle_id = pb.id " +
			"WHERE pq.publish_date IS NOT NULL " +
			"AND NOT EXISTS (SELECT 1 FROM publishing_queue_audit a WHERE a.bundle_id = pq.bundle_id) ";

	private static final String SCHEDULED_BUNDLES_FILTER =
			"AND (LOWER(pq.bundle_id) LIKE ? OR LOWER(pb.name) LIKE ?) ";

	/** Queue-only bundles whose publish date is already reached (the job picks these up next). */
	private static final String SCHEDULED_BUNDLES_DUE = "AND pq.publish_date <= ? ";

	/** Queue-only bundles whose publish date is still ahead. */
	private static final String SCHEDULED_BUNDLES_FUTURE = "AND pq.publish_date > ? ";

	/**
	 * Appends the {@link QueuedTier} predicate for the scheduled-tier queries. The comparison value
	 * is the JVM's current time, the same clock {@link #getQueueBundleIdsToProcess()} binds, so the
	 * v1 API and the publisher job agree on what is due.
	 */
	private static void appendTierPredicate(final StringBuilder sql, final QueuedTier tier) {
		if (tier == QueuedTier.DUE) {
			sql.append(SCHEDULED_BUNDLES_DUE);
		} else if (tier == QueuedTier.FUTURE) {
			sql.append(SCHEDULED_BUNDLES_FUTURE);
		}
	}

	private static void addTierParam(final DotConnect dc, final QueuedTier tier) {
		if (tier == QueuedTier.DUE || tier == QueuedTier.FUTURE) {
			dc.addParam(new Date());
		}
	}

	@CloseDBIfOpened
	@Override
	public Integer countScheduledBundleIds(final String filter, final QueuedTier tier) throws DotPublisherException {
		try {
			final boolean hasFilter = UtilMethods.isSet(filter);
			final StringBuilder sql = new StringBuilder(
					"SELECT COUNT(*) AS bundle_count FROM (SELECT pq.bundle_id ")
					.append(SCHEDULED_BUNDLES_FROM_WHERE);
			appendTierPredicate(sql, tier);
			if (hasFilter) {
				sql.append(SCHEDULED_BUNDLES_FILTER);
			}
			sql.append("GROUP BY pq.bundle_id) scheduled");

			final DotConnect dc = new DotConnect();
			dc.setSQL(sql.toString());
			addTierParam(dc, tier);
			if (hasFilter) {
				final String likeParam = "%" + SQLUtil.sanitizeParameter(filter).toLowerCase() + "%";
				dc.addParam(likeParam);
				dc.addParam(likeParam);
			}
			return Integer.parseInt(dc.loadObjectResults().get(0).get("bundle_count").toString());
		} catch (Exception e) {
			Logger.error(PublisherAPIImpl.class, e.getMessage(), e);
			throw new DotPublisherException("Unable to count scheduled bundles: " + e.getMessage(), e);
		}
	}

	@CloseDBIfOpened
	@Override
	public List<Map<String, Object>> getScheduledBundleIds(final int limit, final int offset,
			final String filter, final QueuedTier tier) throws DotPublisherException {
		try {
			final boolean hasFilter = UtilMethods.isSet(filter);
			// One row per bundle. asset_count = queue rows (one per asset); environment_count is a
			// correlated subquery, NOT a join, so it does not multiply the asset count.
			final StringBuilder sql = new StringBuilder(
					"SELECT pq.bundle_id AS bundle_id, " + // nosemgrep: gitlab.find_sec_bugs.CUSTOM_INJECTION-2 -- only constants are concatenated; the filter and tier are bound via addParam
					"MAX(pb.name) AS bundle_name, " +
					"MAX(pb.filter_key) AS filter_key, " +
					"MAX(pb.owner) AS owner, " +
					"MAX(pb.pushed_by) AS pushed_by, " +
					// publishing_queue.publish_date is the authoritative scheduled time: it is what
					// publishBundleAssets() sets and what PublisherQueueJob reads. publishing_bundle's
					// publish_date can be stale/null, so the queue value must win.
					"COALESCE(MAX(pq.publish_date), MAX(pb.publish_date)) AS publish_date, " +
					"COALESCE(MAX(pq.entered_date), MAX(pq.publish_date), MAX(pb.publish_date)) AS entered_date, " +
					"COUNT(*) AS asset_count, " +
					"(SELECT COUNT(*) FROM publishing_bundle_environment e WHERE e.bundle_id = pq.bundle_id) " +
					"AS environment_count ")
					.append(SCHEDULED_BUNDLES_FROM_WHERE);
			appendTierPredicate(sql, tier);
			if (hasFilter) {
				sql.append(SCHEDULED_BUNDLES_FILTER);
			}
			sql.append("GROUP BY pq.bundle_id ORDER BY publish_date ASC");

			final DotConnect dc = new DotConnect();
			dc.setSQL(sql.toString());
			addTierParam(dc, tier);
			if (hasFilter) {
				final String likeParam = "%" + SQLUtil.sanitizeParameter(filter).toLowerCase() + "%";
				dc.addParam(likeParam);
				dc.addParam(likeParam);
			}
			dc.setMaxRows(limit);
			dc.setStartRow(offset);
			return dc.loadObjectResults();
		} catch (Exception e) {
			Logger.error(PublisherAPIImpl.class, e.getMessage(), e);
			throw new DotPublisherException("Unable to get scheduled bundles: " + e.getMessage(), e);
		}
	}

	private String SQLGETBUNDLESTOPROCESS =
			"select distinct(p.bundle_id) as bundle_id, " +
			"publish_date, operation, a.status "+
			"from publishing_queue p "+
			"left join publishing_queue_audit a "+
			"ON p.bundle_id=a.bundle_id "+
			"where "+
			"((a.status != ? and a.status != ? AND a.status != ? AND a.status != ?) or a.status is null ) "+
			"and p.publish_date is not null and p.publish_date <= ? "+
			"order by publish_date ASC,operation ASC";

	@Override
	@CloseDBIfOpened
	public List<Map<String, Object>> getQueueBundleIdsToProcess() throws DotPublisherException {
		try{
			DotConnect dc = new DotConnect();
			dc.setSQL(SQLGETBUNDLESTOPROCESS);
			dc.addParam(Status.BUNDLE_SENT_SUCCESSFULLY.getCode());
			dc.addParam(Status.PUBLISHING_BUNDLE.getCode());
			dc.addParam(Status.WAITING_FOR_PUBLISHING.getCode());
			dc.addParam(Status.FAILED_INTEGRITY_CHECK.getCode());
			dc.addParam(new Date());
			return dc.loadObjectResults();
		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to get list of bundles to process: " + e.getMessage(), e);
		}
	}

	private static final String GETENTRIESBYBUNDLE=
			"SELECT * "+
			"FROM publishing_queue p where bundle_id = ? order by asset ";

	@Override
	@CloseDBIfOpened
	public List<PublishQueueElement> getQueueElementsByBundleId(String bundleId) throws DotPublisherException {
		try{
			DotConnect dc = new DotConnect();
			dc.setSQL(GETENTRIESBYBUNDLE);
			dc.addParam(bundleId);

			return mapper.mapRows(dc.loadObjectResults());
		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to get list of elements with error:"+e.getMessage(), e);
		}
	}

	private static final String COUNTENTRIESGROUPED="select count(distinct(bundle_id)) as count from publishing_queue ";

	@Override
	@CloseDBIfOpened
	public Integer countQueueElementsGroupByBundleId() throws DotPublisherException {
		try{
			DotConnect dc = new DotConnect();
			dc.setSQL(COUNTENTRIESGROUPED);
			return Integer.parseInt(dc.loadObjectResults().get(0).get("count").toString());
		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to get list of elements with error:"+e.getMessage(), e);
		}
	}

	/** Upper bound of bind parameters per {@link #countQueueElementsByBundleIds} query. */
	private static final int COUNT_BY_BUNDLE_IDS_BATCH_SIZE = 500;

	@Override
	@CloseDBIfOpened
	public Map<String, Integer> countQueueElementsByBundleIds(final Collection<String> bundleIds)
			throws DotPublisherException {
		final Map<String, Integer> counts = new HashMap<>();
		if (bundleIds == null || bundleIds.isEmpty()) {
			return counts;
		}
		try {
			final List<String> ids = new ArrayList<>(bundleIds);
			for (int from = 0; from < ids.size(); from += COUNT_BY_BUNDLE_IDS_BATCH_SIZE) {
				final List<String> batch =
						ids.subList(from, Math.min(from + COUNT_BY_BUNDLE_IDS_BATCH_SIZE, ids.size()));
				final DotConnect dc = new DotConnect();
				// nosemgrep: gitlab.find_sec_bugs.CUSTOM_INJECTION-2 -- only "?" placeholders are concatenated; every bundle id is bound via addParam
				dc.setSQL("SELECT bundle_id, COUNT(*) AS asset_count FROM publishing_queue"
						+ " WHERE bundle_id IN (" + DotConnect.createParametersPlaceholder(batch.size())
						+ ") GROUP BY bundle_id");
				batch.forEach(dc::addParam);
				for (final Map<String, Object> row : dc.loadObjectResults()) {
					counts.put(String.valueOf(row.get("bundle_id")),
							Integer.parseInt(String.valueOf(row.get("asset_count"))));
				}
			}
			return counts;
		} catch (final Exception e) {
			Logger.error(PublisherAPIImpl.class, e.getMessage(), e);
			throw new DotPublisherException("Unable to count queue elements by bundle: " + e.getMessage(), e);
		}
	}

	private static final String GETENTRY="select * from publishing_queue where asset = ?";

	@CloseDBIfOpened
	@Override
	public List<PublishQueueElement> getQueueElementsByAsset(final String asset) throws DotPublisherException {
		try{
			DotConnect dc = new DotConnect();
			dc.setSQL(GETENTRY);

			dc.addParam(asset);

			return mapper.mapRows(dc.loadObjectResults());
		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to get list of elements with error:"+e.getMessage(), e);
		}
	}

	/**
	 * update element from publishing_queue table by id
	 */
	private static final String UPDATEELEMENTFROMQUEUESQL="UPDATE publishing_queue SET last_try=?, num_of_tries=?, in_error=?, last_results=? where id=?";

	@WrapInTransaction
	@Override
	public void updateElementStatusFromPublishQueueTable(final long id,
														 final Date lastTry,
														 final int numOfTries,
														 final boolean inError,
														 final String lastResults ) throws DotPublisherException {


		try {
			final DotConnect dc = new DotConnect();
			dc.setSQL(UPDATEELEMENTFROMQUEUESQL);
			dc.addParam(lastTry);
			dc.addParam(numOfTries);
			dc.addParam(inError);
			dc.addParam(lastResults);
			dc.addParam(id);
			dc.loadResult();
		} catch(Exception e) {

			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to update element "+id+" :"+e.getMessage(), e);
		}
	}

	/**
	 * Delete element from publishing_queue table by id
	 */
	private static final String DELETEELEMENTFROMQUEUESQL="DELETE FROM publishing_queue where asset=?";

	private static final String DELETE_ELEMENT_IN_LANGUAGE_FROM_QUEUE = "DELETE FROM publishing_queue WHERE asset = ? AND language_id = ?";

	/**
	 * Bundle-scoped delete. The {@code bundle_id} predicate is what keeps the same asset queued in
	 * other bundles intact - see issue #36861.
	 */
	private static final String DELETE_ELEMENT_FROM_BUNDLE_QUEUE = "DELETE FROM publishing_queue WHERE asset = ? AND bundle_id = ?";

	@Override
	public void deleteElementFromPublishQueueTable(final String identifier) throws DotPublisherException{
		deleteElementFromPublishQueueTable(identifier, 0);
	}

	@Override
	@Deprecated(since = "Sep 10th, 26", forRemoval = true)
	public void deleteElementFromPublishQueueTableAndAuditStatus(final String identifier) throws DotPublisherException{
		final List<PublishQueueElement> queueElements = getQueueElementsByAsset(identifier);
		String bundleId = Try.of(()->queueElements.get(0).getBundleId()).getOrNull();

		deleteElementFromPublishQueueTable(identifier, 0);

		List<PublishQueueElement> queueElementsAfterDelete = Try.of(()->PublisherAPI.getInstance()
				.getQueueElementsByBundleId(bundleId)).getOrElse(Collections::emptyList);

		if(queueElementsAfterDelete.isEmpty()) {
			APILocator.getPublishAuditAPI().deletePublishAuditStatus(bundleId);
		}
	}

	@WrapInTransaction
	@Override
	public void deleteElementFromPublishQueueTableAndAuditStatus(final String identifier,
			final String bundleId) throws DotPublisherException {

		if (!UtilMethods.isSet(bundleId)) {
			// Never fall back to the bundle-agnostic DELETE: that would clear the asset from every
			// bundle holding it, which is the behaviour this overload exists to prevent.
			throw new IllegalArgumentException(
					"A bundle id is required to delete asset " + identifier + " from a single bundle");
		}

		try {
			final DotConnect dc = new DotConnect();
			dc.setSQL(DELETE_ELEMENT_FROM_BUNDLE_QUEUE);
			dc.addParam(identifier);
			dc.addParam(bundleId);
			dc.loadResult();
		} catch (final Exception e) {
			Logger.error(PublisherUtil.class, e.getMessage(), e);
			throw new DotPublisherException("Unable to delete element " + identifier
					+ " from bundle " + bundleId + " :" + e.getMessage(), e);
		}

		// Deliberately NOT wrapped in Try: an empty result and a failed lookup are not the same
		// thing, and treating them alike would delete the audit status of a bundle that still has
		// queued assets. bundleId is validated above, so there is nothing benign left to swallow -
		// let the exception propagate and @WrapInTransaction roll the delete back with it.
		final List<PublishQueueElement> remaining = getQueueElementsByBundleId(bundleId);

		if (remaining.isEmpty()) {
			APILocator.getPublishAuditAPI().deletePublishAuditStatus(bundleId);
		}
	}

	@WrapInTransaction
	@Override
	public void deleteElementFromPublishQueueTable(final String identifier, final long languageId) throws DotPublisherException{
		try{
			final DotConnect dc = new DotConnect();
			if (languageId > 0) {
				dc.setSQL(DELETE_ELEMENT_IN_LANGUAGE_FROM_QUEUE);
				dc.addParam(identifier);
				dc.addParam(languageId);
			} else {
				dc.setSQL(DELETEELEMENTFROMQUEUESQL);
				dc.addParam(identifier);
			}
			dc.loadResult();
		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to delete element "+identifier+" :"+e.getMessage(), e);
		}
	}

	@WrapInTransaction
	@Override
	public void deleteElementsFromPublishQueueTable(final List<String> identifiers, final long languageId) throws DotPublisherException{
		try{
			final List<Params> params = list();

			for (String identifier : identifiers) {
				if(languageId > 0) {
					params.add(new Params.Builder().add(identifier, languageId).build());
				} else {
					params.add(new Params.Builder().add(identifier).build());
				}
			}

			final DotConnect dc = new DotConnect();
			String sql;

			if (languageId > 0) {
				sql = DELETE_ELEMENT_IN_LANGUAGE_FROM_QUEUE;
			} else {
				sql = DELETEELEMENTFROMQUEUESQL;
			}

			dc.executeBatch(sql, params);

		}catch(Exception e){
			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to delete elements from Publish Queue :"+e.getMessage(), e);
		}
	}

	/**
	 * Delete element(s) from publishing_queue table by id
	 */
	private static final String DELETEELEMENTSFROMQUEUESQL="DELETE FROM publishing_queue where bundle_id=?";


	@WrapInTransaction
	@Override
	public void deleteElementsFromPublishQueueTableAndAuditStatus(final String bundleId) throws DotPublisherException{

		deleteElementsFromPublishQueueTable(bundleId);

		APILocator.getPublishAuditAPI().deletePublishAuditStatus(bundleId);
	}

	@WrapInTransaction
	@Override
	public void deleteElementsFromPublishQueueTable(final String bundleId) throws DotPublisherException{

		try{
			final DotConnect dc = new DotConnect();
			dc.setSQL(DELETEELEMENTSFROMQUEUESQL);
			dc.addParam(bundleId);
			dc.loadResult();
		}catch(Exception e){

			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to delete element(s) "+bundleId+" :"+e.getMessage(), e);
		}
	}

	private static final String DELETEALLELEMENTFROMQUEUESQL="DELETE FROM publishing_queue";

	@WrapInTransaction
	@Override
	public void deleteAllElementsFromPublishQueueTable() throws DotPublisherException{

		try{
			final DotConnect dc = new DotConnect();
			dc.setSQL(DELETEALLELEMENTFROMQUEUESQL);
			dc.loadResult();
		} catch(Exception e){

			Logger.error(PublisherUtil.class,e.getMessage(),e);
			throw new DotPublisherException("Unable to delete elements :"+e.getMessage(), e);
		}
	}

	private static final String MULTI_TREE_CONTAINER_QUERY = new StringBuilder("select multi_tree.* from multi_tree ")
	.append("join contentlet_version_info page_version on page_version.identifier = multi_tree.parent1 ")
    .append("join container_version_info on container_version_info.identifier = multi_tree.parent2 ")
    .append("join contentlet_version_info on contentlet_version_info.identifier = multi_tree.child ")
    .append("where multi_tree.parent1 = ? ")
    .append("and (page_version.deleted = ? ")
	.append("and container_version_info.deleted = ? ")
    .append("and contentlet_version_info.deleted = ?) ")
    .append("group by multi_tree.child, multi_tree.parent1, multi_tree.parent2, multi_tree.relation_type, multi_tree.tree_order")
    .append(" UNION ALL ")
    .append("select multi_tree.* from multi_tree ")
	.append("join contentlet_version_info page_version on page_version.identifier = multi_tree.parent1 ")
    .append("join container_version_info on container_version_info.identifier = multi_tree.parent2 ")
    .append("join contentlet_version_info on contentlet_version_info.identifier = multi_tree.child ")
    .append("where multi_tree.parent2 = ? ")
    .append("and (page_version.deleted = ? ")
	.append("and container_version_info.deleted = ? ")
    .append("and contentlet_version_info.deleted = ?) ")
    .append("group by multi_tree.child, multi_tree.parent1, multi_tree.parent2, multi_tree.relation_type, multi_tree.tree_order")
    .append(" UNION ALL ")
    .append("select multi_tree.* from multi_tree ")
	.append("join contentlet_version_info page_version on page_version.identifier = multi_tree.parent1 ")
    .append("join container_version_info on container_version_info.identifier = multi_tree.parent2 ")
    .append("join contentlet_version_info on contentlet_version_info.identifier = multi_tree.child ")
    .append("where multi_tree.child = ? ")
    .append("and (page_version.deleted = ? ")
	.append("and container_version_info.deleted = ? ")
    .append("and contentlet_version_info.deleted = ?) ")
    .append("group by multi_tree.child, multi_tree.parent1, multi_tree.parent2, multi_tree.relation_type, multi_tree.tree_order").toString();

	@CloseDBIfOpened
	@Override
	public List<Map<String, Object>> getContainerMultiTreeMatrix(final String id) throws DotPublisherException {
		List<Map<String,Object>> res;
		final DotConnect dc=new DotConnect();
		dc.setSQL(MULTI_TREE_CONTAINER_QUERY);
		dc.addParam(id);
		dc.addParam(Boolean.FALSE);
		dc.addParam(Boolean.FALSE);
		dc.addParam(Boolean.FALSE);
		dc.addParam(id);
		dc.addParam(Boolean.FALSE);
		dc.addParam(Boolean.FALSE);
		dc.addParam(Boolean.FALSE);
		dc.addParam(id);
		dc.addParam(Boolean.FALSE);
		dc.addParam(Boolean.FALSE);
		dc.addParam(Boolean.FALSE);

		try {
			res = dc.loadObjectResults();
		} catch (Exception e) {
			Logger.error(PublisherAPIImpl.class,e.getMessage(),e);
			throw new DotPublisherException("Unable find multi tree:" + e.getMessage(), e);
		}

		return res;
	}

	@WrapInTransaction
	@Override
	public void publishBundleAssets(final String bundleId, final Date publishDate)
			throws DotPublisherException {

		// update the already existing assets in the queue list with the publish operation and publish date

		final DotConnect dc = new DotConnect();
        dc.setSQL( "UPDATE publishing_queue SET operation = ?, publish_date = ? where bundle_id = ?" );
        dc.addParam(ADD_OR_UPDATE_ELEMENT);
        dc.addParam(publishDate);
        dc.addParam(bundleId);

        try {
			dc.loadResult();
		} catch (DotDataException e) {
			Logger.error(getClass(), "Error updating bundles in publishing queue");
			throw new DotPublisherException("Error updating bundles in publishing queue", e);
		}
	}

	@WrapInTransaction
	@Override
	public void unpublishBundleAssets(final String bundleId, final Date expireDate)
			throws DotPublisherException {

		// update the already existing assets in the queue list with the unpublish operation and expiration date

		final DotConnect dc = new DotConnect();
        dc.setSQL( "UPDATE publishing_queue SET operation = ?, publish_date = ? where bundle_id = ?" );
        dc.addParam(DELETE_ELEMENT);
        dc.addParam(expireDate);
        dc.addParam(bundleId);

        try {
			dc.loadResult();
		} catch (DotDataException e) {
			Logger.error(getClass(), "Error updating bundles in publishing queue");
			throw new DotPublisherException("Error updating bundles in publishing queue", e);
		}
	}

	/**
	 * Schedules the bundle's assets to be published on the publish date and, in a new bundle sent
	 * to the same environments, to be removed on the expire date. The assets are added to the
	 * expiry bundle as the given user, all of them or none: when the user may not add any one of
	 * them, or one has been deleted since it was added to the bundle, nothing of the operation is
	 * kept. Both bundles are recorded as pushed by that user.
	 *
	 * @param bundleId    the bundle to publish
	 * @param publishDate when the assets are published
	 * @param expireDate  when the assets are removed again
	 * @param user        the user sending the bundle
	 * @throws DotPublisherException when the assets could not be scheduled, the user may not add
	 *                               one of them to the expiry bundle, or one no longer exists
	 */
	@WrapInTransaction
	@Override
	public void publishAndExpireBundleAssets(final String bundleId, final Date publishDate,
											 final Date expireDate, final User user) throws DotPublisherException {

		// update the already existing assets in the queue list with the publish operation and publish date

		publishBundleAssets(bundleId, publishDate);

        // insert a new version of each asset but with the unpublish operation, the expiration date AND a NEW BUNDLE ID

		List<PublishQueueElement> assets = getQueueElementsByBundleId(bundleId);

		List<String> ids = new ArrayList<>();

		for (PublishQueueElement asset : assets) {
			ids.add(asset.getAsset());
		}

		try {

			Bundle publishBundle = APILocator.getBundleAPI().getBundleById(bundleId);
			List<Environment> envsToSendTo = APILocator.getEnvironmentAPI().findEnvironmentsByBundleId(bundleId);

			Bundle deleteBundle = new Bundle(publishBundle.getName(), publishDate, expireDate, user.getUserId(), publishBundle.isForcePush(),publishBundle.getFilterKey());
			// The expiry half is pushed by the same user as the publish half.
			deleteBundle.setPushedBy(user.getUserId());
	    	APILocator.getBundleAPI().saveBundle(deleteBundle, envsToSendTo);

	        // every asset is scheduled for expiration or none is: a refused one fails the whole
	        // operation, and the transaction rolls back the publish update and the expiry bundle
	        final Map<String, Object> expireResult = addContentsToUnpublish(ids, deleteBundle.getId(),
	                expireDate, user, DeliveryStrategy.ALL_ENDPOINTS, true);
	        final Object errors = expireResult != null ? expireResult.get("errors") : null;
	        if (errors instanceof Integer && (Integer) errors > 0) {
	            throw new DotPublisherException(String.format(
	                    "Bundle '%s' was not sent: %d of its assets could not be scheduled for expiration",
	                    bundleId, (Integer) errors));
	        }
	        // all-or-nothing skips an asset deleted since it was added; it would still be published,
	        // and with no expiry if it came back, so the operation is refused instead
	        final int skipped = ids.size() - getQueueElementsByBundleId(deleteBundle.getId()).size();
	        if (skipped > 0) {
	            throw new DotPublisherException(String.format(
	                    "Bundle '%s' was not sent: %d of its assets no longer exist", bundleId, skipped));
	        }
		} catch (DotDataException e) {
			throw new DotPublisherException(e);
		}

	}

}
