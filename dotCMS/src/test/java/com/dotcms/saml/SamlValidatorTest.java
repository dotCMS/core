package com.dotcms.saml;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.api.system.event.message.builder.SystemMessage;
import com.liferay.portal.language.LanguageUtil;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * Tests the warning {@link SamlValidator#validateXML(String, String, String)} sends to the user who
 * saved the configuration.
 */
public class SamlValidatorTest {

    private static final String FIELD = "idPMetadataFile";
    private static final String USER_ID = "user-1";

    private MockedStatic<SystemMessageEventUtil> systemMessageEventUtil;
    private MockedStatic<LanguageUtil> languageUtil;
    private SystemMessageEventUtil messages;

    @Before
    public void setUp() {

        messages = mock(SystemMessageEventUtil.class);
        systemMessageEventUtil = mockStatic(SystemMessageEventUtil.class);
        systemMessageEventUtil.when(SystemMessageEventUtil::getInstance).thenReturn(messages);
        languageUtil = mockStatic(LanguageUtil.class);
    }

    @After
    public void tearDown() {

        languageUtil.close();
        systemMessageEventUtil.close();
    }

    /**
     * Given metadata with no document type declaration, when it is validated, then no warning is
     * sent.
     */
    @Test
    public void validateXML_metadataWithoutDoctype_sendsNoWarning() {

        SamlValidator.validateXML(FIELD, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<md:EntityDescriptor xmlns:md=\"urn:oasis:names:tc:SAML:2.0:metadata\" entityID=\"https://idp.example.com/metadata\"/>",
                USER_ID);

        verify(messages, never()).pushMessage(any(SystemMessage.class), anyList());
    }

    /**
     * Given metadata that carries a document type declaration, when it is validated, then the user
     * gets the invalid XML warning.
     */
    @Test
    public void validateXML_metadataWithDoctype_sendsWarning() {

        SamlValidator.validateXML(FIELD, "<?xml version=\"1.0\"?>\n"
                + "<!DOCTYPE md:EntityDescriptor [<!ENTITY name \"value\">]>\n"
                + "<md:EntityDescriptor xmlns:md=\"urn:oasis:names:tc:SAML:2.0:metadata\" entityID=\"&name;\"/>",
                USER_ID);

        verify(messages, times(1)).pushMessage(any(SystemMessage.class), anyList());
    }
}
