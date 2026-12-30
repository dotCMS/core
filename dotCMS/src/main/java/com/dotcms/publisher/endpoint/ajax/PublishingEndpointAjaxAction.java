package com.dotcms.publisher.endpoint.ajax;

import com.dotcms.api.system.event.message.MessageSeverity;
import com.dotcms.api.system.event.message.MessageType;
import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.api.system.event.message.builder.SystemMessageBuilder;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.endpoint.bean.factory.PublishingEndPointFactory;
import com.dotcms.publisher.endpoint.business.PublishingEndPointAPI;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.PublishingEndPointValidationException;
import com.dotmarketing.servlets.ajax.AjaxAction;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.WebKeys;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.Lists;
import com.liferay.portal.language.LanguageException;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

public class PublishingEndpointAjaxAction extends AjaxAction {

    final PublishingEndPointFactory factory = new PublishingEndPointFactory();

	@Override
	public void action(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		return;
	}

	@Override
	public void service(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		Map<String, String> map = getURIParams();
		String cmd = map.get("cmd");
		Method dispatchMethod = null;

		User user = getUser();

		try{
			// Check permissions if the user has access to the CMS Maintenance Portlet
			if (user == null || !APILocator.getLayoutAPI().doesUserHaveAccessToPortlet("maintenance", user)) {
				user = (User) request.getSession().getAttribute(WebKeys.CMS_USER);
				if(user==null) {
				    setUser(request);
	                user = getUser();
				}
				if(user==null || !APILocator.getLayoutAPI().doesUserHaveAccessToPortlet("publishing-queue", user)){
					response.sendError(401);
					return;
				}
			}
		}
		catch(Exception e){
			Logger.error(this.getClass(), e.getMessage());
			response.sendError(401);
			return;
		}


		if(null!=cmd){
			try {
				dispatchMethod = this.getClass().getMethod(cmd, new Class[]{HttpServletRequest.class, HttpServletResponse.class});
			} catch (Exception e) {
				try {
					dispatchMethod = this.getClass().getMethod("action", new Class[]{HttpServletRequest.class, HttpServletResponse.class});
				} catch (Exception e1) {
					Logger.error(this.getClass(), "Trying to get method:" + cmd);
					Logger.error(this.getClass(), e1.getMessage(), e1.getCause());
					throw new DotRuntimeException(e1.getMessage());
				}
			}
			try {
				dispatchMethod.invoke(this, new Object[]{request,response});
			} catch (Exception e) {
				Logger.error(this.getClass(), "Trying to invoke method:" + cmd);
				Logger.error(this.getClass(), e.getMessage(), e.getCause());
				throw new DotRuntimeException(e.getMessage(),e);
			}
		}
	}

	/**
	 * Registers a publishing endpoint, or edits it when an identifier is sent. Only users allowed by
	 * {@link #hasManagementAccess(User)} can do it; any other user gets a 403.
	 *
	 * @param request  The current instance of the {@link HttpServletRequest}.
	 * @param response The current instance of the {@link HttpServletResponse}.
	 *
	 * @throws ServletException An error occurred while handling the request.
	 * @throws IOException      An error occurred while writing the response.
	 * @throws LanguageException A message could not be resolved.
	 */
	public void addEndpoint(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException, LanguageException {
		if (!hasManagementAccess(getUser())) {
			rejectManagementRequest(response);
			return;
		}

        try {
        	String identifier = request.getParameter("identifier");
        	if(UtilMethods.isSet(identifier)){
        		editEndpoint(request, response);
        		return;
        	}

        	String serverName = request.getParameter("serverName"); // endpoint name
        	PublishingEndPoint existingServer = APILocator.getPublisherEndPointAPI().findEndPointByName(serverName);

        	if(existingServer!=null) {

        		Logger.debug(getClass(), "Can't save EndPoint. An Endpoint with the given name already exists. ");
        		User user = getUser();
    			response.getWriter().println("FAILURE: " + LanguageUtil.get(user, "publisher_Endpoint_name_exists"));
    			return;
        	}

        	String protocol = request.getParameter("protocol");

            PublishingEndPoint endpoint = factory.getPublishingEndPoint(protocol);
            endpoint.setServerName(new StringBuilder(serverName));
        	endpoint.setAddress(request.getParameter("address"));
        	endpoint.setPort(request.getParameter("port"));
        	endpoint.setProtocol(request.getParameter("protocol"));
        	endpoint.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString(request.getParameter("authKey"))));
        	endpoint.setEnabled(null!=request.getParameter("enabled"));
        	String sending = request.getParameter("sending");
        	endpoint.setSending("true".equals(sending));
        	endpoint.setGroupId(request.getParameter("environmentId"));
            //Validate.
            try {
                endpoint.validatePublishingEndPoint();
            } catch (PublishingEndPointValidationException e){
                throw new DotDataException(e.getMessage(getUser()), e);
            }
        	//Save the endpoint.
        	PublishingEndPointAPI peAPI = APILocator.getPublisherEndPointAPI();
        	peAPI.saveEndPoint(endpoint);

        	Logger.info(PublishingEndpointAjaxAction.class, "receiver ; " + endpoint.getId());
			notifyValidationWarning(endpoint, getUser(), SystemMessageEventUtil.getInstance());
			response.getWriter().write(endpoint.getId());

		} catch (DotDataException e) {
			Logger.info(getClass(), "Error saving EndPoint. Error Message: " +  e.getMessage());
			response.getWriter().println("FAILURE: " + e.getMessage());
		}
	}

	/**
	 * Updates a publishing endpoint. Only users allowed by {@link #hasManagementAccess(User)} can
	 * do it; any other user gets a 403.
	 *
	 * @param request  The current instance of the {@link HttpServletRequest}.
	 * @param response The current instance of the {@link HttpServletResponse}.
	 *
	 * @throws ServletException An error occurred while handling the request.
	 * @throws IOException      An error occurred while writing the response.
	 * @throws LanguageException A message could not be resolved.
	 */
	public void editEndpoint(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException, LanguageException {
		if (!hasManagementAccess(getUser())) {
			rejectManagementRequest(response);
			return;
		}

		try {

			String serverName = request.getParameter("serverName");
			String id = request.getParameter("identifier");
        	PublishingEndPoint existingServer = APILocator.getPublisherEndPointAPI().findEndPointByName(serverName);

        	if(existingServer!=null && !id.equals(existingServer.getId())) {

        		Logger.debug(getClass(), "Can't save EndPoint. An Endpoint with the given name already exists. ");
        		User user = getUser();
    			response.getWriter().println("FAILURE: " + LanguageUtil.get(user, "publisher_Endpoint_name_exists"));
    			return;
        	}

        	// Check for authKey changes for troubleshooting
        	User user = getUser();
        	PublishingEndPoint existingEndpoint = APILocator.getPublisherEndPointAPI().findEndPointById(id);
        	String newAuthKey = request.getParameter("authKey");
        	
        	if (existingEndpoint != null) {
        		String oldAuthKey = existingEndpoint.getAuthKey() != null ? PublicEncryptionFactory.decryptString(existingEndpoint.getAuthKey().toString()) : null;
        		boolean oldAuthKeyEmpty = UtilMethods.isEmpty(oldAuthKey);
        		boolean newAuthKeyEmpty = UtilMethods.isEmpty(newAuthKey);
        		
        		if (oldAuthKeyEmpty != newAuthKeyEmpty) {
        			if (oldAuthKeyEmpty && !newAuthKeyEmpty) {
        				Logger.info(getClass(), "EndPoint authKey being set from empty/null to non-empty by user: " + user.getUserId() + " (" + user.getEmailAddress() + ") for endpoint: " + serverName + " (ID: " + id + ")");
        			} else if (!oldAuthKeyEmpty && newAuthKeyEmpty) {
        				Logger.info(getClass(), "EndPoint authKey being cleared from non-empty to empty/null by user: " + user.getUserId() + " (" + user.getEmailAddress() + ") for endpoint: " + serverName + " (ID: " + id + ")");
        			}
        		} else if (!oldAuthKeyEmpty && !newAuthKeyEmpty && !oldAuthKey.equals(newAuthKey)) {
        			Logger.info(getClass(), "EndPoint authKey being changed from one non-empty value to a different non-empty value by user: " + user.getUserId() + " (" + user.getEmailAddress() + ") for endpoint: " + serverName + " (ID: " + id + ")");
        		}
        	}

        	final String protocol = request.getParameter("protocol");

            PublishingEndPoint endpoint = factory.getPublishingEndPoint(protocol);
            endpoint.setId(id);
			endpoint.setServerName(new StringBuilder(request.getParameter("serverName")));
			endpoint.setAddress(request.getParameter("address"));
			endpoint.setPort(request.getParameter("port"));
			endpoint.setProtocol(request.getParameter("protocol"));
			endpoint.setAuthKey(new StringBuilder(PublicEncryptionFactory.encryptString(request.getParameter("authKey"))));
			endpoint.setEnabled(null!=request.getParameter("enabled"));
			endpoint.setSending("true".equals(request.getParameter("sending")));
			endpoint.setGroupId(request.getParameter("environmentId"));
			//Validate.
			try {
                endpoint.validatePublishingEndPoint();
            } catch (PublishingEndPointValidationException e){
                throw new DotDataException(e.getMessage(getUser()), e);
            }

			//Update the endpoint.
			PublishingEndPointAPI peAPI = APILocator.getPublisherEndPointAPI();
			peAPI.updateEndPoint(endpoint);
			notifyValidationWarning(endpoint, user, SystemMessageEventUtil.getInstance());

		} catch (DotDataException e) {
			Logger.info(getClass(), "Error editing EndPoint. Error Message: " +  e.getMessage());
			response.getWriter().println("FAILURE: " + e.getMessage());
		}
	}

	/**
	 * Shows the user who saved an endpoint the warning its validation left, such as an AWS S3
	 * connection check that failed. The REST endpoint returns that warning in the response, but this
	 * screen only shows system messages, so it is pushed as one to that user alone.
	 *
	 * @param endpoint      The endpoint that was just saved.
	 * @param user          The user who saved it.
	 * @param messageEvents Where the system message is pushed.
	 */
	@VisibleForTesting
	static void notifyValidationWarning(final PublishingEndPoint endpoint, final User user,
			final SystemMessageEventUtil messageEvents) {
		endpoint.getValidationWarning().ifPresent(warning -> messageEvents.pushMessage(
				new SystemMessageBuilder()
						.setMessage(warning)
						.setType(MessageType.SIMPLE_MESSAGE)
						.setSeverity(MessageSeverity.WARNING)
						.setLife(100000)
						.create(),
				List.of(user.getUserId())));
	}

	/**
	 * Tells whether a user can create or modify publishing endpoints: an administrator, or a user with
	 * access to the Configuration portlet, the same rule the REST endpoint resource applies.
	 *
	 * @param user The user making the request, which can be {@code null}.
	 *
	 * @return {@code true} if the user is allowed to make the change.
	 */
	private boolean hasManagementAccess(final User user) {
		if (user == null) {
			return false;
		}
		try {
			return user.isAdmin() || APILocator.getLayoutAPI()
					.doesUserHaveAccessToPortlet(PortletID.CONFIGURATION.toString(), user);
		} catch (DotDataException e) {
			Logger.error(this, "Unable to check the portlet access of the user: " + e.getMessage(), e);
			return false;
		}
	}

	/**
	 * Answers a request that the user is not allowed to make with a 403 and leaves a log entry
	 * with the user id and nothing else from the request.
	 *
	 * @param response The current instance of the {@link HttpServletResponse}.
	 *
	 * @throws IOException The response could not be written.
	 */
	private void rejectManagementRequest(final HttpServletResponse response) throws IOException {
		final User user = getUser();
		SecurityLogger.logWarn(getClass(), () -> "Rejected a publishing endpoint change from a user without management access, userId: "
				+ (user != null ? user.getUserId() : "unknown"));
		response.sendError(HttpServletResponse.SC_FORBIDDEN);
	}

}
