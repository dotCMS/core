package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.dotcms.rest.ErrorEntity;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.exception.BadRequestException;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import javax.ws.rs.core.Response;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * The shared error shape of the observability endpoints ({@code contracts/logging-api.md}, "Error shape"): every 4xx
 * other than authentication carries {@code errors: [{errorCode, message, fieldName}]}, with the message read from
 * {@code observability.error.<CODE>} in the caller's language.
 */
public class ObservabilityErrorsTest {

    private static final String CODE = "DURATION_OUT_OF_RANGE";
    private static final String KEY = "observability.error." + CODE;
    private static final String GERMAN_MESSAGE = "Die Dauer muss zwischen 1 und 240 Minuten liegen.";

    private MockedStatic<LanguageUtil> languageUtil;
    private User user;

    @Before
    public void setUp() {
        user = mock(User.class);
        when(user.getLocale()).thenReturn(Locale.GERMAN);
        languageUtil = mockStatic(LanguageUtil.class);
        languageUtil.when(() -> LanguageUtil.get(eq(Locale.GERMAN), eq(KEY))).thenReturn(GERMAN_MESSAGE);
    }

    @After
    public void tearDown() {
        languageUtil.close();
    }

    /**
     * Given Scenario: a request field fails validation.
     * Expected Result: a {@link BadRequestException} whose response is a 400 with a {@link ResponseEntityView} entity
     * holding one error with the code, the field name and the message in the user's language, and no entity.
     */
    @Test
    public void testBadRequest_ShouldCarryCodeFieldAndLocalisedMessage() {
        final BadRequestException exception = ObservabilityErrors.badRequest(user, CODE, "durationMinutes");

        final Response response = exception.getResponse();
        assertEquals(400, response.getStatus());
        final ResponseEntityView<?> body = (ResponseEntityView<?>) response.getEntity();
        assertNull(body.getEntity());
        assertEquals(1, body.getErrors().size());
        final ErrorEntity error = body.getErrors().get(0);
        assertEquals(CODE, error.getErrorCode());
        assertEquals(GERMAN_MESSAGE, error.getMessage());
        assertEquals("durationMinutes", error.getFieldName());
    }

    /**
     * Given Scenario: a request that conflicts with a change already in place.
     * Expected Result: a 409 whose entity is the current change, with the error alongside it.
     */
    @Test
    public void testConflict_ShouldCarryTheCurrentChangeAsEntity() {
        final Object currentChange = Map.of("id", "change-1");

        final Response response = ObservabilityErrors.conflict(user, CODE, currentChange);

        assertEquals(409, response.getStatus());
        final ResponseEntityView<?> body = (ResponseEntityView<?>) response.getEntity();
        assertSame(currentChange, body.getEntity());
        assertEquals(CODE, body.getErrors().get(0).getErrorCode());
        assertEquals(GERMAN_MESSAGE, body.getErrors().get(0).getMessage());
    }

    /**
     * Given Scenario: a request for something that does not exist.
     * Expected Result: a 404 with the error shape and no entity.
     */
    @Test
    public void testNotFound_ShouldUseTheErrorShape() {
        final Response response = ObservabilityErrors.notFound(user, CODE);

        assertEquals(404, response.getStatus());
        final ResponseEntityView<?> body = (ResponseEntityView<?>) response.getEntity();
        assertNull(body.getEntity());
        assertEquals(GERMAN_MESSAGE, body.getErrors().get(0).getMessage());
    }

    /**
     * Given Scenario: a refusal whose message names the value that was refused.
     * Expected Result: the given status and field, the current state as entity, and the message in the user's
     * language with the value filled in.
     */
    @Test
    public void testError_ShouldFillTheMessageArgumentsAndKeepStatusAndField() {
        final String code = "UNKNOWN_PROFILE";
        final String key = "observability.error." + code;
        languageUtil.when(() -> LanguageUtil.get(eq(Locale.GERMAN), eq(key), eq("indexing")))
                .thenReturn("Es gibt kein Protokollprofil mit der ID indexing.");
        final Object current = Map.of("id", "change-1");

        final Response response = ObservabilityErrors.error(user, 404, code, "profileId", current, "indexing");

        assertEquals(404, response.getStatus());
        final ResponseEntityView<?> body = (ResponseEntityView<?>) response.getEntity();
        assertSame(current, body.getEntity());
        final ErrorEntity error = body.getErrors().get(0);
        assertEquals(code, error.getErrorCode());
        assertEquals("profileId", error.getFieldName());
        assertEquals("Es gibt kein Protokollprofil mit der ID indexing.", error.getMessage());
    }

    /**
     * Given Scenario: the helper's public methods.
     * Expected Result: none builds a 401 or 403, because authentication failures keep the shape
     * {@code WebResource} produces and are never routed through this helper.
     */
    @Test
    public void testHelper_ShouldOfferNoAuthenticationErrors() {
        final boolean offersAuthenticationError = Arrays.stream(ObservabilityErrors.class.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .map(Method::getName)
                .map(name -> name.toLowerCase(Locale.ROOT))
                .anyMatch(name -> name.contains("unauthori") || name.contains("forbidden")
                        || name.contains("authentication"));

        assertFalse(offersAuthenticationError);
    }
}
