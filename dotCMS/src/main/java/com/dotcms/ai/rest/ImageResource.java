package com.dotcms.ai.rest;

import com.dotcms.ai.AiKeys;
import com.dotcms.ai.Marshaller;
import com.dotcms.ai.app.AppConfig;
import com.dotcms.ai.app.ConfigService;
import com.dotcms.ai.model.AIImageRequestDTO;
import com.dotcms.ai.api.ImageAPI;
import com.dotcms.ai.ratelimit.AiRequestLimits;
import com.dotcms.rest.WebResource;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.json.JSONObject;
import com.liferay.portal.model.User;
import org.apache.commons.lang.StringUtils;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.glassfish.jersey.server.JSONP;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.*;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.Response.Status;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;

/**
 * The ImageResource class provides REST endpoints for interacting with the AI image generation service.
 * It includes methods for generating images based on a given prompt.
 */
@Path("/v1/ai/image")
@Tag(name = "AI", description = "AI-powered content generation and analysis endpoints")
public class ImageResource {

    /**
     * Handles GET requests to test the response of the image service.
     *
     * @param request the HTTP request
     * @param response the HTTP response
     * @return a Response object containing the test response
     */
    @GET
    @JSONP
    @Path("/test")
    @Produces(MediaType.APPLICATION_JSON)
    public final Response indexByInode(@Context final HttpServletRequest request,
                                       @Context final HttpServletResponse response) {

        return Response.ok(Map.of(AiKeys.TYPE, AiKeys.IMAGE), MediaType.APPLICATION_JSON).build();
    }

    /**
     * Handles GET requests to generate images based on a given prompt.
     *
     * @param request the HTTP request
     * @param response the HTTP response
     * @param prompt the prompt to generate images from
     * @return a Response object containing the generated images
     * @throws IOException if an I/O error occurs
     */
    @GET
    @JSONP
    @Path("/generate")
    @Produces(MediaType.APPLICATION_JSON)
    public final Response indexByInode(@Context final HttpServletRequest request,
                                       @Context final HttpServletResponse response,
                                       @QueryParam("prompt") final String prompt) throws IOException {
        final AIImageRequestDTO.Builder dto = new AIImageRequestDTO.Builder();
        dto.prompt(prompt);
        return handleImageRequest(request, response, dto.build());
    }

    /**
     * Handles POST requests to generate images based on a given AIImageRequestDTO.
     *
     * <p>Subject to the per-user dotAI request limits: a request over them is refused with
     * {@code 429} before the provider is called. The GET form hands off here, so it is checked
     * and counted once.</p>
     *
     * @param request the HTTP request
     * @param response the HTTP response
     * @param aiImageRequestDTO the AIImageRequestDTO containing the prompt and other parameters
     * @return a Response object containing the generated images, or a {@code 429} refusal
     * @throws IOException if an I/O error occurs
     */
    @POST
    @Path("/generate")
    @Produces(MediaType.APPLICATION_JSON)
    public Response handleImageRequest(@Context final HttpServletRequest request,
                                       @Context final HttpServletResponse response,
                                       final AIImageRequestDTO aiImageRequestDTO) throws IOException {
        final User user = new WebResource.InitBuilder(request, response)
                .requiredBackendUser(true)
                .requiredFrontendUser(true)
                .init().getUser();

        final AiRequestLimits.Admission admission = AiRequestLimits.get()
                .checkV1(request, user, false, ImageResource.class, "handleImageRequest");
        if (admission.refused()) {
            return admission.refusal();
        }

        try {
            return generateImage(request, user, aiImageRequestDTO);
        } finally {
            admission.permit().close();
        }
    }

    /**
     * Generates the image once the request has passed the limits.
     *
     * @param request           the HTTP request
     * @param user              the signed-in user
     * @param aiImageRequestDTO what to generate
     * @return the generated image, or an error response
     * @throws IOException if the request cannot be described for the debug log
     */
    private Response generateImage(final HttpServletRequest request, final User user,
                                   final AIImageRequestDTO aiImageRequestDTO) throws IOException {
        Logger.debug(this.getClass(), String.format(
                "[DotAI API request] : IP address = %s, URL = %s, method = %s, parameters = %s, body = %s",
                request.getRemoteAddr(), request.getRequestURL().toString(), request.getMethod(),
                readParameters(request.getParameterMap()), Marshaller.marshal(aiImageRequestDTO)));

        final AppConfig config = ConfigService.INSTANCE.config(WebAPILocator.getHostWebAPI().getHost(request));
        if (!config.isEnabled()) {
            return Response
                    .status(Status.INTERNAL_SERVER_ERROR)
                    .entity(Map.of(AiKeys.ERROR, "App Config missing"))
                    .build();
        }

        if (StringUtils.isBlank(aiImageRequestDTO.getPrompt())) {
            return Response
                    .status(Status.BAD_REQUEST)
                    .entity(Map.of(AiKeys.ERROR, "`prompt` is required"))
                    .build();
        }

        final ImageAPI service = APILocator.getDotAIAPI().getImageAPI(
                config,
                user,
                APILocator.getHostAPI(),
                APILocator.getTempFileAPI());
        try {
            final JSONObject resp = service.sendRequest(aiImageRequestDTO);
            return Response.ok(Marshaller.marshal(resp)).type(MediaType.APPLICATION_JSON_TYPE).build();
        } catch (Exception e) {
            final Throwable root = e.getCause() != null ? e.getCause() : e;
            final String rawMessage = root.getMessage() != null ? root.getMessage() : "Error generating image";
            final String message = extractErrorMessage(rawMessage);
            return Response.status(Status.BAD_REQUEST)
                    .entity(Map.of(AiKeys.ERROR, Map.of("message", message)))
                    .build();
        }
    }

    private String extractErrorMessage(final String rawMessage) {
        try {
            final JSONObject json = new JSONObject(rawMessage);
            if (json.containsKey(AiKeys.ERROR)) {
                final Object errorVal = json.get(AiKeys.ERROR);
                if (errorVal instanceof JSONObject) {
                    final String msg = ((JSONObject) errorVal).optString("message", null);
                    if (UtilMethods.isSet(msg)) {
                        return msg;
                    }
                }
            }
        } catch (Exception ignored) {
            // rawMessage is not JSON — return as-is
        }
        return rawMessage;
    }

    private String readParameters(final Map<String, String[]> parameterMap) {
        final StringBuilder sb = new StringBuilder("[");
        parameterMap.forEach((key, paramValues) -> {
            sb.append(key).append(":");
            Arrays.stream(paramValues).forEach(sb::append);
        });
        sb.append("]");

        return sb.toString();
    }

}
