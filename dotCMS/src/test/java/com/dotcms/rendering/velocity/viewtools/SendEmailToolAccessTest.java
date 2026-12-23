package com.dotcms.rendering.velocity.viewtools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotmarketing.util.Mailer;
import com.dotmarketing.util.UtilMethods;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import javax.servlet.http.HttpServletRequest;
import org.apache.velocity.tools.view.context.ViewContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

/**
 * Unit tests for the template tool bound as {@code $mailer}.
 *
 * <p>Sending email and handing out a {@link MailerTool.TemplateMail} are only available when the author of the
 * code being rendered may use the restricted view tools, as decided by
 * {@link RestrictedViewToolAccess#renderingAuthorHasAccess(HttpServletRequest)} for the request
 * the tool was initialised with, or the current request when it was initialised without one.
 */
class SendEmailToolAccessTest {

    private static final String TO = "to@example.com";
    private static final String FROM_NAME = "Team";
    private static final String FROM_EMAIL = "team@example.com";
    private static final String SUBJECT = "Subject";
    private static final String BODY = "Body";

    private HttpServletRequest request;
    private MailerTool tool;

    @BeforeEach
    void setUp() {
        request = mock(HttpServletRequest.class);
        final ViewContext context = mock(ViewContext.class);
        when(context.getRequest()).thenReturn(request);
        tool = new MailerTool();
        tool.init(context);
    }

    @AfterEach
    void tearDown() {
        HttpServletRequestThreadLocal.INSTANCE.setRequest(null);
    }

    /**
     * Method to test: {@link MailerTool#sendEmail(String, String, String, String, boolean, Map)}
     * Given: a tool whose rendering author has no access
     * When: asking it to send an email with custom headers
     * Should: return an error text and build no message at all
     */
    @Test
    void sendEmail_authorWithoutAccess_returnsErrorAndBuildsNoMessage() {
        try (MockedStatic<RestrictedViewToolAccess> gate = mockStatic(RestrictedViewToolAccess.class);
                MockedConstruction<Mailer> built = mockConstruction(Mailer.class)) {
            gate.when(() -> RestrictedViewToolAccess.renderingAuthorHasAccess(any())).thenReturn(false);

            final String result = tool.sendEmail(TO, FROM_EMAIL, SUBJECT, BODY, false,
                    Map.of("Reply-To", FROM_EMAIL));

            assertTrue(UtilMethods.isSet(result), "a refusal must read as an error to the template");
            assertTrue(built.constructed().isEmpty(), "no message may be built when refused");
        }
    }

    /**
     * Method to test: {@link MailerTool#sendEmail(String, String, String, String, boolean)}
     * Given: a tool whose rendering author has no access
     * When: asking it to send an email without custom headers
     * Should: return an error text and build no message at all
     */
    @Test
    void sendEmailWithoutHeaders_authorWithoutAccess_returnsErrorAndBuildsNoMessage() {
        try (MockedStatic<RestrictedViewToolAccess> gate = mockStatic(RestrictedViewToolAccess.class);
                MockedConstruction<Mailer> built = mockConstruction(Mailer.class)) {
            gate.when(() -> RestrictedViewToolAccess.renderingAuthorHasAccess(any())).thenReturn(false);

            final String result = tool.sendEmail(TO, FROM_EMAIL, SUBJECT, BODY, false);

            assertTrue(UtilMethods.isSet(result), "a refusal must read as an error to the template");
            assertTrue(built.constructed().isEmpty(), "no message may be built when refused");
        }
    }

    /**
     * Method to test: {@link MailerTool#getMailer()}
     * Given: a tool whose rendering author has no access
     * When: asking it for a mailer
     * Should: return null and build none
     */
    @Test
    void getMailer_authorWithoutAccess_returnsNull() {
        try (MockedStatic<RestrictedViewToolAccess> gate = mockStatic(RestrictedViewToolAccess.class);
                MockedConstruction<Mailer> built = mockConstruction(Mailer.class)) {
            gate.when(() -> RestrictedViewToolAccess.renderingAuthorHasAccess(any())).thenReturn(false);

            assertNull(tool.getMailer());
            assertTrue(built.constructed().isEmpty(), "no mailer may be built when refused");
        }
    }

    /**
     * Method to test: {@link MailerTool#sendEmail(String, String, String, String, boolean, Map)}
     * Given: a tool whose rendering author has access
     * When: asking it to send a text email with a display name, an address and a custom header
     * Should: build the message from exactly those values, deliver it and return an empty text
     */
    @Test
    void sendEmail_authorWithAccess_deliversTheGivenMessage() {
        try (MockedStatic<RestrictedViewToolAccess> gate = mockStatic(RestrictedViewToolAccess.class);
                MockedConstruction<Mailer> built = mockConstruction(Mailer.class,
                        (mailer, context) -> when(mailer.sendMessage()).thenReturn(true))) {
            gate.when(() -> RestrictedViewToolAccess.renderingAuthorHasAccess(request)).thenReturn(true);

            final String result = tool.sendEmail(TO, FROM_NAME + " " + FROM_EMAIL, SUBJECT, BODY,
                    false, Map.of("Reply-To", FROM_EMAIL));

            assertEquals("", result);
            assertEquals(1, built.constructed().size());
            final Mailer mailer = built.constructed().get(0);
            verify(mailer).setFromName(FROM_NAME);
            verify(mailer).setFromEmail(FROM_EMAIL);
            verify(mailer).setToEmail(TO);
            verify(mailer).setSubject(SUBJECT);
            verify(mailer).setTextBody(BODY);
            verify(mailer).addHeader("Reply-To", FROM_EMAIL);
            verify(mailer).sendMessage();
        }
    }

    /**
     * Method to test: {@link MailerTool#getMailer()}
     * Given: a tool whose rendering author has access
     * When: asking it for a mailer
     * Should: return a new mailer
     */
    @Test
    void getMailer_authorWithAccess_returnsMailer() {
        try (MockedStatic<RestrictedViewToolAccess> gate = mockStatic(RestrictedViewToolAccess.class);
                MockedConstruction<Mailer> built = mockConstruction(Mailer.class)) {
            gate.when(() -> RestrictedViewToolAccess.renderingAuthorHasAccess(request)).thenReturn(true);

            assertNotNull(tool.getMailer());
            assertEquals(1, built.constructed().size());
        }
    }

    /**
     * Method to test: {@link MailerTool#getMailer()}
     * Given: the type of the object it hands out
     * When: listing that type's public methods
     * Should: offer none of the {@link Mailer} methods that {@code sendEmail} does not cover
     * (attachments, Cc, Bcc, custom headers), and none that returns the wrapped {@link Mailer}
     */
    @Test
    void getMailer_returnedType_exposesNoAttachmentCcBccOrHeaderMethods() {
        final Set<String> forbidden = Set.of("addAttachment", "setBcc", "setCc", "addHeader");
        final Method[] methods = MailerTool.TemplateMail.class.getMethods();

        assertTrue(Arrays.stream(methods).noneMatch(m -> forbidden.contains(m.getName())),
                "the template's mail object must not offer " + forbidden);
        assertTrue(Arrays.stream(methods).noneMatch(m -> Mailer.class.isAssignableFrom(m.getReturnType())),
                "the template's mail object must not hand out the Mailer it wraps");
        assertEquals(MailerTool.TemplateMail.class, getMailerReturnType());
    }

    /**
     * Method to test: {@link MailerTool.TemplateMail}
     * Given: a mail object handed out to an author with access
     * When: filling in its fields and sending it
     * Should: set exactly those fields on the wrapped message and send it
     */
    @Test
    void templateMail_authorWithAccess_fillsAndSendsTheWrappedMessage() {
        try (MockedStatic<RestrictedViewToolAccess> gate = mockStatic(RestrictedViewToolAccess.class);
                MockedConstruction<Mailer> built = mockConstruction(Mailer.class,
                        (mailer, context) -> when(mailer.sendMessage()).thenReturn(true))) {
            gate.when(() -> RestrictedViewToolAccess.renderingAuthorHasAccess(request)).thenReturn(true);

            final MailerTool.TemplateMail mail = tool.getMailer();
            mail.setToEmail(TO);
            mail.setFromName(FROM_NAME);
            mail.setFromEmail(FROM_EMAIL);
            mail.setSubject(SUBJECT);
            mail.setHTMLBody(BODY);

            assertTrue(mail.sendMessage());
            final Mailer mailer = built.constructed().get(0);
            verify(mailer).setToEmail(TO);
            verify(mailer).setFromName(FROM_NAME);
            verify(mailer).setFromEmail(FROM_EMAIL);
            verify(mailer).setSubject(SUBJECT);
            verify(mailer).setHTMLBody(BODY);
            verify(mailer).sendMessage();
        }
    }

    /**
     * Gives the declared return type of {@link MailerTool#getMailer()}.
     *
     * @return the type a template receives from {@code $mailer.getMailer()}
     */
    private static Class<?> getMailerReturnType() {
        try {
            return MailerTool.class.getMethod("getMailer").getReturnType();
        } catch (final NoSuchMethodException e) {
            throw new AssertionError("MailerTool#getMailer must exist", e);
        }
    }

    /**
     * Method to test: {@link MailerTool#sendEmail(String, String, String, String, boolean, Map)}
     * Given: a tool initialised with a given request
     * When: asking it to send an email
     * Should: ask about the author of that same request
     */
    @Test
    void sendEmail_asksAboutTheRequestTheToolWasInitialisedWith() {
        try (MockedStatic<RestrictedViewToolAccess> gate = mockStatic(RestrictedViewToolAccess.class);
                MockedConstruction<Mailer> ignored = mockConstruction(Mailer.class)) {
            gate.when(() -> RestrictedViewToolAccess.renderingAuthorHasAccess(any())).thenReturn(false);

            tool.sendEmail(TO, FROM_EMAIL, SUBJECT, BODY, false, null);

            gate.verify(() -> RestrictedViewToolAccess.renderingAuthorHasAccess(request));
        }
    }

    /**
     * Method to test: {@link MailerTool#getMailer()}
     * Given: a tool initialised with something that is not a view context, while a request is
     * being served on the current thread
     * When: asking it for a mailer
     * Should: ask about the author of the current request
     */
    @Test
    void getMailer_initialisedWithoutRequest_asksAboutTheCurrentRequest() {
        final HttpServletRequest current = mock(HttpServletRequest.class);
        HttpServletRequestThreadLocal.INSTANCE.setRequest(current);
        final MailerTool applicationTool = new MailerTool();
        applicationTool.init(new Object());
        try (MockedStatic<RestrictedViewToolAccess> gate = mockStatic(RestrictedViewToolAccess.class);
                MockedConstruction<Mailer> ignored = mockConstruction(Mailer.class)) {
            gate.when(() -> RestrictedViewToolAccess.renderingAuthorHasAccess(any())).thenReturn(false);

            assertNull(applicationTool.getMailer());

            gate.verify(() -> RestrictedViewToolAccess.renderingAuthorHasAccess(current));
        }
    }

    /**
     * Method to test: {@link MailerTool#sendEmail(String, String, String, String, boolean, Map)}
     * Given: a tool initialised without a request, and no request on the current thread
     * When: asking it to send an email
     * Should: refuse, returning an error text and building no message
     */
    @Test
    void sendEmail_noRequestAnywhere_isRefused() {
        final MailerTool applicationTool = new MailerTool();
        applicationTool.init(new Object());
        try (MockedConstruction<Mailer> built = mockConstruction(Mailer.class)) {

            final String result = applicationTool.sendEmail(TO, FROM_EMAIL, SUBJECT, BODY, false, null);

            assertTrue(UtilMethods.isSet(result), "a refusal must read as an error to the template");
            assertTrue(built.constructed().isEmpty(), "no message may be built when refused");
        }
    }
}
