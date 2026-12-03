package com.dotcms.cms.login;

import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotmarketing.util.Config;
import java.util.Collections;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Session-fixation protection replaces the session at login and copies the old session's
 * attributes into the new one.
 */
public class PreventSessionFixationUtilTest {

    @BeforeClass
    public static void prepare() {
        Config.initializeConfig();
    }

    /**
     * A session can list an attribute name whose value then reads back as null, for example when
     * another request removes the attribute in between. The login still gets a new session, the
     * old one is invalidated, the other attributes are copied, and the missing one is not set.
     */
    @Test
    public void test_preventSessionFixation_attributeThatReadsBackNull_isSkipped() {
        final HttpSession oldSession = mock(HttpSession.class);
        when(oldSession.getAttributeNames())
                .thenReturn(Collections.enumeration(List.of("kept", "gone")));
        when(oldSession.getAttribute("kept")).thenReturn("value");
        when(oldSession.getAttribute("gone")).thenReturn(null);
        final HttpSession newSession = mock(HttpSession.class);
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getSession(false)).thenReturn(oldSession);
        when(request.getSession()).thenReturn(newSession);

        final HttpSession result =
                PreventSessionFixationUtil.getInstance().preventSessionFixation(request, false);

        assertSame(newSession, result);
        verify(oldSession).invalidate();
        verify(newSession).setAttribute("kept", "value");
        verify(newSession, never()).setAttribute(anyString(), isNull());
        verify(newSession, never()).setAttribute(eq("gone"), any());
    }
}
