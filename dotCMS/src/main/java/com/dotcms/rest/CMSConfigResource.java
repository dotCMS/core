package com.dotcms.rest;

import com.dotcms.company.CompanyAPI;
import com.dotcms.company.CompanyBrandingChanges;
import com.dotcms.company.CompanyLogoPath;
import com.dotcms.enterprise.LicenseUtil;
import com.dotcms.enterprise.license.LicenseLevel;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.endpoint.business.PublishingEndPointAPI;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.environment.business.EnvironmentAPI;
import com.dotcms.repackage.org.apache.commons.httpclient.HttpStatus;
import com.dotcms.rest.api.v1.authentication.ResponseUtil;
import com.dotcms.rest.api.v1.company.CompanyBasicInfoForm;
import com.dotcms.rest.api.v1.system.ConfigurationHelper;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.cms.factories.PublicCompanyFactory;
import com.dotmarketing.exception.InvalidTimeZoneException;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.WebKeys;
import com.dotmarketing.util.json.JSONException;
import com.dotmarketing.util.json.JSONObject;
import com.liferay.portal.auth.PrincipalThreadLocal;
import com.liferay.portal.ejb.CompanyManagerUtil;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.File;
import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.Consumes;
import javax.ws.rs.FormParam;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.glassfish.jersey.media.multipart.FormDataParam;

/**
 * @author Jonathan Gamba
 *         Date: 7/22/13
 */
@Path ("/config")
@Tag(name = "System Configuration")
public class CMSConfigResource {

    private final WebResource webResource = new WebResource();

    /**
     * Saves the basic information and branding of the default company. Called by the Basic Config
     * tab of the Configuration portlet.
     *
     * @param request the current request
     * @param response the current response
     * @param user optional login name from the form body
     * @param password optional credential from the form body
     * @param portalURL the portal URL
     * @param mx the mail domain
     * @param emailAddress the system sender address
     * @param backgroundColor the background color: a hex color, or the stored value unchanged
     * @param primaryColor the primary color: a hex color, or the stored value unchanged
     * @param secondaryColor the secondary color: a hex color, or the stored value unchanged
     * @param homeURL the login background image: a dotAsset path, a bundled background, or the stored value unchanged
     * @param loginLogo the login screen logo; when set it must be a dotAsset path (see
     *                  {@link CompanyLogoPath#isValid(String)})
     * @param navLogo the navigation bar logo; same rule as {@code loginLogo}, empty clears it
     * @return 200 with a success message, or 400 when a parameter is not valid
     * @throws IOException if the response cannot be written
     * @throws JSONException if the response body cannot be built
     */
    @POST
    @Path("/saveCompanyBasicInfo")
    @Produces(MediaType.APPLICATION_JSON)
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Response saveCompanyBasicInfo(@Context HttpServletRequest request,
            @Context final HttpServletResponse response,
            @FormParam("user") final String user,
            @FormParam("password") final String password,
            @FormParam("portalURL") final String portalURL,
            @FormParam("mx") final String mx,
            @FormParam("emailAddress") final String emailAddress,
            @FormParam("size") final String backgroundColor,
            @FormParam("type") final String primaryColor,
            @FormParam("street") final String secondaryColor,
            @FormParam("homeURL") final String homeURL,
            @FormParam("city") final String loginLogo,
            @FormParam("state") String navLogo) throws IOException, JSONException {

        InitDataObject initData = initAsConfigurationAdministrator( user, password, request, response );

        //Nav Logo Feature is not for Community level license
        if(LicenseUtil.getLevel() == LicenseLevel.COMMUNITY.level && UtilMethods.isSet(navLogo)){
            Logger.warn(this,"NavLogo Feature is only for Enterprise Edition");
            navLogo = StringPool.BLANK;
        }

        Map<String, String> paramsMap = initData.getParamsMap();
        paramsMap.put( "portalURL", portalURL );
        paramsMap.put( "mx", mx );
        paramsMap.put( "emailAddress", emailAddress );
        paramsMap.put( "size", backgroundColor );
        paramsMap.put("type", primaryColor);
        paramsMap.put("street", secondaryColor);
        paramsMap.put( "homeURL", homeURL );
        paramsMap.put("city",loginLogo);
        paramsMap.put("state",navLogo);

        ResourceResponse responseResource = new ResourceResponse( paramsMap );
        StringBuilder responseMessage = new StringBuilder();

        //Validate the parameters
        if ( !responseResource.validate( responseMessage, "portalURL", "emailAddress", "size","type","street" ) ) {
            return responseResource.responseError( responseMessage.toString(), HttpStatus.SC_BAD_REQUEST );
        }
        final Company storedCompany = APILocator.getCompanyAPI().getDefaultCompany();
        if ( !isAcceptedColor( backgroundColor, storedCompany.getSize() )
                || !isAcceptedColor( primaryColor, storedCompany.getType() )
                || !isAcceptedColor( secondaryColor, storedCompany.getStreet() ) ) {
            return rejectBasicInfo( responseResource, initData,
                    "Colors must be hex colors (e.g. #FF0000)" );
        }
        if ( !CompanyBasicInfoForm.isAcceptedBackgroundImage( homeURL )
                && !homeURL.equals( storedCompany.getHomeURL() ) ) {
            return rejectBasicInfo( responseResource, initData,
                    "The background image must be a dotAsset path starting with /dA/, one of the bundled backgrounds "
                            + CompanyBasicInfoForm.BACKGROUND_PRESETS_TEXT + ", or the background currently saved" );
        }
        if ( UtilMethods.isSet( loginLogo ) && !CompanyLogoPath.isValid( loginLogo ) ) {
            return rejectBasicInfo( responseResource, initData,
                    "The login screen logo must be a dotAsset path starting with /dA/" );
        }
        if ( UtilMethods.isSet( navLogo ) && !CompanyLogoPath.isValid( navLogo ) ) {
            return rejectBasicInfo( responseResource, initData,
                    "The navigation bar logo must be a dotAsset path starting with /dA/" );
        }

        try {
            ConfigurationHelper.INSTANCE.parseMailAndSender(emailAddress);
        } catch (IllegalArgumentException iae){
            return responseResource.responseError( iae.getMessage(), HttpStatus.SC_BAD_REQUEST );
        }

        try {
            PrincipalThreadLocal.setName( initData.getUser().getUserId() );

            //Getting the current company
            final Company currentCompany = APILocator.getCompanyAPI().getDefaultCompany();
            final Company previousCompany = (Company) currentCompany.clone();

            //Set the values
            currentCompany.setPortalURL( portalURL );
            currentCompany.setMx( mx );
            currentCompany.setEmailAddress( emailAddress );
            currentCompany.setSize( backgroundColor );
            currentCompany.setType(primaryColor);
            currentCompany.setStreet(secondaryColor);
            currentCompany.setHomeURL( homeURL );
            currentCompany.setCity(loginLogo);
            currentCompany.setState(navLogo);

            //Update the company
            CompanyManagerUtil.updateCompany( currentCompany );
            SecurityLogger.logInfo( this.getClass(), "Company basic information saved by user '"
                    + initData.getUser().getUserId() + "'; changed fields: "
                    + CompanyBrandingChanges.changedFields( previousCompany, currentCompany ) );

            //And prepare the response
            JSONObject jsonResponse = new JSONObject();
            jsonResponse.put( "success", true );
            jsonResponse.put( "message", LanguageUtil.get( initData.getUser().getLocale(), "you-have-successfully-updated-the-company-profile" ) );
            responseMessage.append( jsonResponse.toString() );
        } catch ( Exception e ) {
            Logger.error( this.getClass(), "Error saving basic information for current company.", e );

            if ( e.getMessage() != null ) {
                responseMessage.append( e.getMessage() );
            } else {
                responseMessage.append( "Error saving basic information for current company." );
            }
            return responseResource.responseError( responseMessage.toString() );
        } finally {
            // Clear the principal associated with this thread
            PrincipalThreadLocal.setName( null );
        }

        return responseResource.response( responseMessage.toString() );
    }

    /**
     * Records a refused basic information save (who and why, without the submitted values) and
     * builds the 400 response.
     *
     * @param responseResource the response helper of the request
     * @param initData the authenticated request data
     * @param reason why the save was refused; a fixed text, never a submitted value
     * @return the 400 response carrying the reason
     */
    private Response rejectBasicInfo(final ResourceResponse responseResource, final InitDataObject initData,
            final String reason) {
        SecurityLogger.logInfo(this.getClass(), "Company basic information not saved for user '"
                + initData.getUser().getUserId() + "': " + reason);
        return responseResource.responseError(reason, HttpStatus.SC_BAD_REQUEST);
    }

    /**
     * Authenticates the request for a configuration write: the user must be a back-end user who
     * is a CMS Administrator and has the Configuration portlet, the same rule as the
     * {@code /api/v1/configuration} endpoints.
     *
     * @param user optional login name from the form body
     * @param password optional credential from the form body
     * @param request the current request
     * @param response the current response
     * @return the initialized request data
     * @throws com.dotcms.rest.exception.SecurityException if the user may not change the configuration
     */
    private InitDataObject initAsConfigurationAdministrator(final String user, final String password,
            final HttpServletRequest request, final HttpServletResponse response) {
        final InitDataObject initData = webResource.initWithFormCredentials(user, password, request, response,
                PortletID.CONFIGURATION.toString());

        final WebResource.InitBuilder permissions = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .rejectWhenNoUser(true)
                .requiredRoles(Role.CMS_ADMINISTRATOR_ROLE);
        webResource.checkAdminPermissions(permissions, initData.getUser());
        webResource.checkAnonymousPermissions(permissions, initData.getUser());
        webResource.checkRolePermissions(permissions, initData.getUser());
        return initData;
    }

    /**
     * Whether a color may be saved: a hex color, or the value already stored. The Basic Config
     * tab sends back colors it does not show, such as the background color, as they are.
     *
     * @param color the submitted color
     * @param storedColor the color currently stored on the company
     * @return {@code true} if the color may be saved
     */
    private static boolean isAcceptedColor(final String color, final String storedColor) {
        return CompanyBasicInfoForm.isHexColor(color) || (color != null && color.equals(storedColor));
    }

    /**
     * Updates some given locale information to the current company, this method will be call it from the CMS Config portlet
     *
     * @param request
     * @param user
     * @param password
     * @param languageId
     * @param timeZoneId
     * @return
     * @throws IOException
     * @throws JSONException
     */
    @POST
    @Path ("/saveCompanyLocaleInfo")
    @Produces (MediaType.APPLICATION_JSON)
    @Consumes (MediaType.APPLICATION_FORM_URLENCODED)
    public Response saveCompanyLocaleInfo ( @Context HttpServletRequest request,
                                            @Context final HttpServletResponse response,
                                            @FormParam ("user") String user, @FormParam ("password") String password,
                                            @FormParam ("languageId") String languageId,
                                            @FormParam ("timeZoneId") String timeZoneId ) throws IOException, JSONException {

        InitDataObject initData = initAsConfigurationAdministrator( user, password, request, response );

        Map<String, String> paramsMap = initData.getParamsMap();
        paramsMap.put( "languageId", languageId );
        paramsMap.put( "timeZoneId", timeZoneId );
        //Creating an utility response object
        ResourceResponse responseResource = new ResourceResponse( initData.getParamsMap() );
        StringBuilder responseMessage = new StringBuilder();

        //Validate the parameters
        if ( !responseResource.validate( responseMessage, "languageId", "timeZoneId" ) ) {
            return responseResource.responseError( responseMessage.toString(), HttpStatus.SC_BAD_REQUEST );
        }

        try {
            PrincipalThreadLocal.setName( initData.getUser().getUserId() );

            //Updating the locale info
            CompanyManagerUtil.updateUsers( languageId, timeZoneId, null, false, false, null );

            //And prepare the response
            JSONObject jsonResponse = new JSONObject();
            jsonResponse.put( "success", true );
            jsonResponse.put( "message", LanguageUtil.get( initData.getUser().getLocale(), "you-have-successfully-updated-the-company-profile" ) );
            responseMessage.append( jsonResponse.toString() );
        } catch ( Exception e ) {
            if (e instanceof InvalidTimeZoneException) {
                Logger.error(this.getClass(), "Error saving basic information for current company: " + e.getMessage());
            } else {
                Logger.error( this.getClass(), "Error saving basic information for current company.", e );
            }

            if ( e.getMessage() != null ) {
                responseMessage.append( e.getMessage() );
            } else {
                responseMessage.append( "Error saving basic information for current company." );
            }
            return responseResource.responseError( responseMessage.toString() );
        } finally {
            // Clear the principal associated with this thread
            PrincipalThreadLocal.setName( null );
        }

        return responseResource.response( responseMessage.toString() );
    }

    /**
     * Updates a given authentication type to the current company, this method will be call it from the CMS Config portlet
     *
     * @param request
     * @param user
     * @param password
     * @param authType
     * @return
     * @throws IOException
     * @throws JSONException
     */
    @POST
    @Path ("/saveCompanyAuthTypeInfo")
    @Produces (MediaType.APPLICATION_JSON)
    @Consumes (MediaType.APPLICATION_FORM_URLENCODED)
    public Response saveCompanyAuthTypeInfo ( @Context HttpServletRequest request,
                                              @Context final HttpServletResponse response,
                                              @FormParam ("user") String user, @FormParam ("password") String password,
                                              @FormParam ("authType") String authType ) throws IOException, JSONException {

        InitDataObject initData = initAsConfigurationAdministrator( user, password, request, response );

        Map<String, String> paramsMap = initData.getParamsMap();
        paramsMap.put( "authType", authType );
        //Creating an utility response object
        ResourceResponse responseResource = new ResourceResponse( initData.getParamsMap() );
        StringBuilder responseMessage = new StringBuilder();

        //Validate the parameters
        if ( !responseResource.validate( responseMessage, "authType" ) ) {
            return responseResource.responseError( responseMessage.toString(), HttpStatus.SC_BAD_REQUEST );
        }

        try {
            PrincipalThreadLocal.setName( initData.getUser().getUserId() );

            //Getting the current company
            Company currentCompany = PublicCompanyFactory.getDefaultCompany();

            //Set the values
            currentCompany.setAuthType( authType );

            //Update the company
            CompanyManagerUtil.updateCompany( currentCompany );

            //And prepare the response
            JSONObject jsonResponse = new JSONObject();
            jsonResponse.put( "success", true );
            jsonResponse.put( "message", LanguageUtil.get( initData.getUser().getLocale(), "you-have-successfully-updated-the-company-profile" ) );
            responseMessage.append( jsonResponse.toString() );
        } catch ( Exception e ) {
            Logger.error( this.getClass(), "Error saving basic information for current company.", e );

            if ( e.getMessage() != null ) {
                responseMessage.append( e.getMessage() );
            } else {
                responseMessage.append( "Error saving basic information for current company." );
            }
            return responseResource.responseError( responseMessage.toString() );
        } finally {
            // Clear the principal associated with this thread
            PrincipalThreadLocal.setName( null );
        }

        return responseResource.response( responseMessage.toString() );
    }

    /**
     * Updates the company logo. Now to update the logo use the {@link CMSConfigResource#saveCompanyBasicInfo}
     *
     * @param request
     * @param user
     * @param password
     * @param logoFile
     * @param logoDetail
     * @return
     * @throws IOException
     * @throws JSONException
     */
    @Deprecated
    @POST
    @Path ("/saveCompanyLogo")
    @Produces (MediaType.TEXT_HTML)
    @Consumes (MediaType.MULTIPART_FORM_DATA)
    public Response saveCompanyLogo ( @Context HttpServletRequest request,
                                      @Context final HttpServletResponse response,
                                      @FormDataParam("user") String user, @FormDataParam ("password") String password,
                                      @FormDataParam ("logoFile") File logoFile,
                                      @FormDataParam ("logoFile") FormDataContentDisposition logoDetail ) throws IOException, JSONException {

        InitDataObject initData = initAsConfigurationAdministrator( user, password, request, response );

        //Creating an utility response object
        ResourceResponse responseResource = new ResourceResponse( initData.getParamsMap() );
        StringBuilder responseMessage = new StringBuilder();

        //Validate the parameters
        if ( !UtilMethods.isSet( logoFile ) ) {
            //Prepare a proper response
            responseMessage.append( "Error: The Logo file is a required Field." );
            return responseResource.responseError( responseMessage.toString(), HttpStatus.SC_BAD_REQUEST );
        }

        try {
            PrincipalThreadLocal.setName( initData.getUser().getUserId() );

            //Update the logo
            CompanyManagerUtil.updateLogo( logoFile );

            //And prepare the response
            String message = LanguageUtil.get( initData.getUser().getLocale(), "you-have-successfully-updated-the-company-logo" );
            responseMessage.append( "<html><head></head><body><textarea>{'success':'true', 'message':'" ).append( message ).append( "'}</textarea></body></html>" );
        } catch ( Exception e ) {
            Logger.error( this.getClass(), "Error the company logo.", e );

            if ( e.getMessage() != null ) {
                responseMessage.append( e.getMessage() );
            } else {
                responseMessage.append( "Error the company logo." );
            }
            return responseResource.responseError( responseMessage.toString() );
        } finally {
            // Clear the principal associated with this thread
            PrincipalThreadLocal.setName( null );
        }

        return responseResource.response( responseMessage.toString() );
    }

    /**
     * Deletes a given environment
     *
     * @param request
     * @param user
     * @param password
     * @param environment
     * @return
     * @throws JSONException
     * @throws IOException
     */
    @POST
    @Path ("/deleteEnvironment")
    @Produces (MediaType.APPLICATION_JSON)
    @Consumes (MediaType.APPLICATION_FORM_URLENCODED)
    public Response deleteEnvironment ( @Context HttpServletRequest request,
                                        @Context final HttpServletResponse response,
                                        @FormParam ("user") String user, @FormParam ("password") String password,
                                        @FormParam ("environment") String environment,
                                        @FormParam ("type") String type,
                                        @FormParam ("callback") String callback ) throws JSONException, IOException {

        InitDataObject initData = webResource.initWithFormCredentials(user, password, request, response,
                PortletID.CONFIGURATION.toString());

        Map<String, String> paramsMap = initData.getParamsMap();
        paramsMap.put( "environment", environment );
        paramsMap.put( "type", type );
        paramsMap.put( "callback", callback );
        //Creating an utility response object
        ResourceResponse responseResource = new ResourceResponse( initData.getParamsMap() );
        StringBuilder responseMessage = new StringBuilder();

        //Validate the parameters
        if ( !responseResource.validate( responseMessage, "environment" ) ) {
            return responseResource.responseError( responseMessage.toString(), HttpStatus.SC_BAD_REQUEST );
        }

        try {
            EnvironmentAPI environmentAPI = APILocator.getEnvironmentAPI();

            //Delete the environment
            environmentAPI.deleteEnvironment( environment );

            //If it was deleted successfully lets remove it from session
            if ( UtilMethods.isSet( request.getSession().getAttribute( WebKeys.SELECTED_ENVIRONMENTS + user ) ) ) {

                //Get the selected environments from the session
                List<Environment> lastSelectedEnvironments = (List<Environment>) request.getSession().getAttribute( WebKeys.SELECTED_ENVIRONMENTS + user );
                Iterator<Environment> environmentsIterator = lastSelectedEnvironments.iterator();

                while ( environmentsIterator.hasNext() ) {

                    Environment currentEnv = environmentsIterator.next();
                    //Verify if the current env is on the ones stored in session
                    if ( currentEnv.getId().equals( environment ) ) {
                        //If we found it lets remove it
                        environmentsIterator.remove();
                    }
                }
            }

            //And prepare the response
            JSONObject jsonResponse = new JSONObject();
            jsonResponse.put( "success", true );
            jsonResponse.put( "message", LanguageUtil.get( initData.getUser().getLocale(), "publisher_Environment_deleted" ) );
            responseMessage.append( jsonResponse.toString() );
        } catch ( Exception e ) {
            Logger.error( this.getClass(), "Error deleting Environment: " + environment, e );

            if ( e.getMessage() != null ) {
                responseMessage.append( e.getMessage() );
            } else {
                responseMessage.append( "Error deleting Environment: " ).append( environment );
            }
            return responseResource.responseError( responseMessage.toString() );
        }

        return responseResource.response( responseMessage.toString() );
    }

    /**
     * Deletes a given end point
     *
     * @deprecated use {@link EndpointResource#delete(HttpServletRequest, HttpServletResponse, String)}
     * @param request
     * @param user
     * @param password
     * @param endPoint
     * @return
     * @throws JSONException
     * @throws IOException
     */
    @Deprecated
    @POST
    @Path ("/deleteEndpoint")
    @Produces (MediaType.APPLICATION_JSON)
    @Consumes (MediaType.APPLICATION_FORM_URLENCODED)
    public Response deleteEndpoint ( @Context HttpServletRequest request,
                                     @Context final HttpServletResponse response,
                                     @FormParam ("user") String user, @FormParam ("password") String password,
                                     @FormParam ("endPoint") String endPoint,
                                     @FormParam ("type") String type,
                                     @FormParam ("callback") String callback ) throws JSONException, IOException {

        InitDataObject initData = webResource.initWithFormCredentials(user, password, request, response,
                PortletID.CONFIGURATION.toString());

        Map<String, String> paramsMap = initData.getParamsMap();
        paramsMap.put( "endPoint", endPoint );
        paramsMap.put( "type", type );
        paramsMap.put( "callback", callback );
        //Creating an utility response object
        ResourceResponse responseResource = new ResourceResponse( initData.getParamsMap() );
        StringBuilder responseMessage = new StringBuilder();

        //Validate the parameters
        if ( !responseResource.validate( responseMessage, "endPoint" ) ) {
            return responseResource.responseError( responseMessage.toString(), HttpStatus.SC_BAD_REQUEST );
        }
        
        try {
            PublishingEndPointAPI pepAPI = APILocator.getPublisherEndPointAPI();

            PublishingEndPoint pep = pepAPI.findEndPointById(endPoint);
            String environmentId = pep.getGroupId();

            //Delete the end point
            pepAPI.deleteEndPointById( endPoint );

            // if the environment is now empty, lets remove it from session
            if(pepAPI.findSendingEndPointsByEnvironment(environmentId).isEmpty()) {
            	//If it was deleted successfully lets remove it from session
                if ( UtilMethods.isSet( request.getSession().getAttribute( WebKeys.SELECTED_ENVIRONMENTS ) ) ) {

                    //Get the selected environments from the session
                    List<Environment> lastSelectedEnvironments = (List<Environment>) request.getSession().getAttribute( WebKeys.SELECTED_ENVIRONMENTS );
                    Iterator<Environment> environmentsIterator = lastSelectedEnvironments.iterator();

                    while ( environmentsIterator.hasNext() ) {

                        Environment currentEnv = environmentsIterator.next();
                        //Verify if the current env is on the ones stored in session
                        if ( currentEnv.getId().equals( environmentId ) ) {
                            //If we found it lets remove it
                            environmentsIterator.remove();
                        }
                    }
                }
            }


            //And prepare the response
            JSONObject jsonResponse = new JSONObject();
            jsonResponse.put( "success", true );
            jsonResponse.put( "message", LanguageUtil.get( initData.getUser().getLocale(), "publisher_End-Point_deleted" ) );
            responseMessage.append( jsonResponse.toString() );
        } catch ( Exception e ) {
            Logger.error( this.getClass(), "Error deleting End Point: " + endPoint, e );

            if ( e.getMessage() != null ) {
                responseMessage.append( e.getMessage() );
            } else {
                responseMessage.append( "Error deleting End Point: " ).append( endPoint );
            }
            return responseResource.responseError( responseMessage.toString() );
        }

        return responseResource.response( responseMessage.toString() );
    }

    @POST
    @Path ("/regenerateKey")
    @Produces (MediaType.APPLICATION_JSON)
    @Consumes (MediaType.APPLICATION_FORM_URLENCODED)
    public Response regenerateKey ( @Context final HttpServletRequest request,
            @Context final HttpServletResponse response) throws JSONException, IOException {
        try {
            final InitDataObject initData =
                    new WebResource.InitBuilder(webResource)
                            .requiredBackendUser(true)
                            .requiredFrontendUser(false)
                            .requestAndResponse(request, response)
                            .rejectWhenNoUser(true)
                            .init();
            final User user = initData.getUser();
            final CompanyAPI companyAPI = APILocator.getCompanyAPI();
            final Company defaultCompany = companyAPI.getDefaultCompany();
            final Company updatedCompany = companyAPI.regenerateKey(defaultCompany, user);
            return Response.ok(new ResponseEntityView(updatedCompany.getKeyDigest())).build(); // 200
        } catch (Exception e) {
            return ResponseUtil.mapExceptionResponse(this.getClass(),
                    "Exception calling regenerateKey.", e);
        }
    }


}
