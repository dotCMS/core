package com.dotcms.rest.api.v1.system.logger;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.api.system.event.Payload;
import com.dotcms.api.system.event.SystemEventType;
import com.dotcms.api.system.event.SystemEventsAPI;
import com.dotcms.cdi.CDIUtils;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.logging.ImmutableLoggerState;
import com.dotcms.observability.logging.LevelSource;
import com.dotcms.observability.logging.LogLevelEngine;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.util.Logger;
import com.liferay.portal.model.User;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import org.apache.logging.log4j.Level;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * {@code /api/v1/logger} keeps main's behaviour and answer while the Observability feature is off, and gives the
 * level engine's behaviour while it is on.
 */
@SuppressWarnings("deprecation")
public class LoggerResourceFeatureTest {

    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final HttpServletResponse response = mock(HttpServletResponse.class);
    private LoggerResource resource;

    @Before
    public void setUp() {
        final User admin = mock(User.class);
        when(admin.isAdmin()).thenReturn(true);
        final InitDataObject init = mock(InitDataObject.class);
        when(init.getUser()).thenReturn(admin);
        final WebResource webResource = mock(WebResource.class);
        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(init);
        resource = new LoggerResource(webResource);
    }

    @After
    public void tearDown() {
        ObservabilityFeature.setEnabledForTesting(null);
    }

    private static org.apache.logging.log4j.core.Logger log4jLogger(final String name, final Level level) {
        final org.apache.logging.log4j.core.Logger logger = mock(org.apache.logging.log4j.core.Logger.class);
        when(logger.getName()).thenReturn(name);
        when(logger.getLevel()).thenReturn(level);
        return logger;
    }

    /**
     * Given Scenario: the feature flag is off and a logger is asked for.
     * Expected Result: the answer is main's: the logger found or created by {@code Logger.getLogger}, as a plain
     * {@code ResponseEntityView} of a name and level, and the level engine is not used.
     */
    @Test
    public void testGetLogger_WhenFeatureIsOff_ShouldAnswerAsMainDoes() throws Exception {
        ObservabilityFeature.setEnabledForTesting(false);
        final org.apache.logging.log4j.core.Logger found = log4jLogger("com.dotcms.a", Level.WARN);
        try (MockedStatic<Logger> logger = mockStatic(Logger.class);
                MockedStatic<CDIUtils> cdi = mockStatic(CDIUtils.class)) {
            logger.when(() -> Logger.getLogger("com.dotcms.a")).thenReturn(found);

            final Response answer = resource.getLogger(request, response, "com.dotcms.a");

            assertEquals(ResponseEntityView.class, answer.getEntity().getClass());
            final LoggerView view = (LoggerView) ((ResponseEntityView<?>) answer.getEntity()).getEntity();
            assertEquals("com.dotcms.a", view.getName());
            assertEquals("WARN", view.getLevel());
            cdi.verifyNoInteractions();
        }
    }

    /**
     * Given Scenario: the feature flag is off and the loggers are listed.
     * Expected Result: the list is main's: the loggers {@code Logger} holds, not those of the level engine.
     */
    @Test
    public void testGetLoggers_WhenFeatureIsOff_ShouldListTheLoggersLoggerHolds() throws Exception {
        ObservabilityFeature.setEnabledForTesting(false);
        final List<Object> held = List.of(log4jLogger("a", Level.INFO));
        try (MockedStatic<Logger> logger = mockStatic(Logger.class);
                MockedStatic<CDIUtils> cdi = mockStatic(CDIUtils.class)) {
            logger.when(Logger::getCurrentLoggers).thenReturn(held);

            final Response answer = resource.getLoggers(request, response);

            final List<?> entity = (List<?>) ((ResponseEntityView<?>) answer.getEntity()).getEntity();
            assertEquals(1, entity.size());
            assertEquals("a", ((LoggerView) entity.get(0)).getName());
            cdi.verifyNoInteractions();
        }
    }

    /**
     * Given Scenario: the feature flag is off and a level is set on two names.
     * Expected Result: main's behaviour: each logger instance is set with {@code Logger.setLevel}, the old cluster
     * event is published, the answer is a plain {@code ResponseEntityView} holding the list of loggers (no
     * {@code confirmation}, no {@code messages}), and the logging change service is not used.
     */
    @Test
    public void testChangeLoggerLevel_WhenFeatureIsOff_ShouldSetInstancesAndPublishTheClusterEvent() throws Exception {
        ObservabilityFeature.setEnabledForTesting(false);
        final SystemEventsAPI events = mock(SystemEventsAPI.class);
        final org.apache.logging.log4j.core.Logger a = log4jLogger("a", Level.DEBUG);
        final org.apache.logging.log4j.core.Logger b = log4jLogger("b", Level.DEBUG);
        try (MockedStatic<Logger> logger = mockStatic(Logger.class);
                MockedStatic<CDIUtils> cdi = mockStatic(CDIUtils.class);
                MockedStatic<APILocator> locator = mockStatic(APILocator.class)) {
            locator.when(APILocator::getSystemEventsAPI).thenReturn(events);
            logger.when(() -> Logger.isValidLevel("DEBUG")).thenReturn(true);
            logger.when(() -> Logger.setLevel("a", "DEBUG")).thenReturn(a);
            logger.when(() -> Logger.setLevel("b", "DEBUG")).thenReturn(b);

            final Response answer = resource.changeLoggerLevel(request, response,
                    new ChangeLoggerForm("a,b", "DEBUG", 30));

            assertEquals(ResponseEntityView.class, answer.getEntity().getClass());
            final List<?> entity = (List<?>) ((ResponseEntityView<?>) answer.getEntity()).getEntity();
            assertEquals(2, entity.size());
            assertEquals("DEBUG", ((LoggerView) entity.get(1)).getLevel());
            verify(events).pushAsync(eq(SystemEventType.CLUSTER_WIDE_EVENT), any(Payload.class));
            cdi.verifyNoInteractions();
        }
    }

    /**
     * Given Scenario: the feature flag is off and a protected logger name is sent.
     * Expected Result: main sets it like any other, with no refusal.
     */
    @Test
    public void testChangeLoggerLevel_WhenFeatureIsOff_ShouldNotRefuseProtectedNames() throws Exception {
        ObservabilityFeature.setEnabledForTesting(false);
        final SystemEventsAPI events = mock(SystemEventsAPI.class);
        final org.apache.logging.log4j.core.Logger security = log4jLogger("SecurityLogger", Level.ERROR);
        try (MockedStatic<Logger> logger = mockStatic(Logger.class);
                MockedStatic<APILocator> locator = mockStatic(APILocator.class)) {
            locator.when(APILocator::getSystemEventsAPI).thenReturn(events);
            logger.when(() -> Logger.isValidLevel("ERROR")).thenReturn(true);
            logger.when(() -> Logger.setLevel("SecurityLogger", "ERROR")).thenReturn(security);

            final Response answer = resource.changeLoggerLevel(request, response,
                    new ChangeLoggerForm("SecurityLogger", "ERROR"));

            assertEquals(200, answer.getStatus());
            logger.verify(() -> Logger.setLevel("SecurityLogger", "ERROR"));
        }
    }

    /**
     * Given Scenario: the feature flag is on and a logger is asked for.
     * Expected Result: the level comes from the level engine, which creates no logger.
     */
    @Test
    public void testGetLogger_WhenFeatureIsOn_ShouldReadTheLevelEngine() throws Exception {
        ObservabilityFeature.setEnabledForTesting(true);
        final LogLevelEngine engine = mock(LogLevelEngine.class);
        when(engine.currentState("com.dotcms.a")).thenReturn(ImmutableLoggerState.builder().name("com.dotcms.a")
                .effectiveLevel("INFO").source(LevelSource.INHERITED).isProtected(false).build());
        try (MockedStatic<CDIUtils> cdi = mockStatic(CDIUtils.class)) {
            cdi.when(() -> CDIUtils.getBeanThrows(LogLevelEngine.class)).thenReturn(engine);

            final Response answer = resource.getLogger(request, response, "com.dotcms.a");

            final LoggerView view = (LoggerView) ((ResponseEntityView<?>) answer.getEntity()).getEntity();
            assertEquals("INFO", view.getLevel());
        }
    }
}
