package com.dotmarketing.util;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

public class XMLUtilsTest {

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void isValidXML_null_Test() throws IOException {

        assertFalse(XMLUtils.isValidXML(null));
    }

    @Test
    public void isValidXML_empty_Test() throws IOException {

        assertFalse(XMLUtils.isValidXML(""));
    }

    @Test
    public void isValidXML_invalid_Test() throws IOException {

        assertFalse(XMLUtils.isValidXML("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n" +
                "<md:EntityDescriptor xmlns:md=\"urn:oasis:names:tc:SAML:2.0:metadata\" entityID=\"https://accounts.google.com/o/saml2?idpid=C00zafdhs\" validUntil=\"2020-10-17T13:33:53.000Z\">\n"));
    }

    @Test
    public void isValidXML_valid_Test() throws IOException {

        assertTrue(XMLUtils.isValidXML("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n" +
                "<test><test1/></test>"));
    }

    /**
     * Given a well-formed identity provider metadata document with namespaces and no document type
     * declaration, when it is checked, then it is valid.
     */
    @Test
    public void isValidXML_metadataWithoutDoctype_isValid() {

        assertTrue(XMLUtils.isValidXML("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<md:EntityDescriptor xmlns:md=\"urn:oasis:names:tc:SAML:2.0:metadata\" entityID=\"https://idp.example.com/metadata\">"
                + "<md:IDPSSODescriptor protocolSupportEnumeration=\"urn:oasis:names:tc:SAML:2.0:protocol\">"
                + "<md:SingleSignOnService Binding=\"urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect\" Location=\"https://idp.example.com/sso\"/>"
                + "</md:IDPSSODescriptor></md:EntityDescriptor>"));
    }

    /**
     * Given a document whose document type declaration defines only an internal entity, when it
     * is checked, then it is not valid: document type declarations are not accepted.
     */
    @Test
    public void isValidXML_doctypeWithInternalEntity_isNotValid() {

        assertFalse(XMLUtils.isValidXML("<?xml version=\"1.0\"?>\n"
                + "<!DOCTYPE test [<!ENTITY name \"value\">]>\n"
                + "<test>&name;</test>"));
    }

    /**
     * Given a document whose document type declaration defines an entity read from a local file
     * that exists and holds plain text, when it is checked, then it is not valid.
     */
    @Test
    public void isValidXML_doctypeWithFileEntity_isNotValid() throws IOException {

        final File text = temporaryFolder.newFile("entity.txt");
        Files.write(text.toPath(), "plain text".getBytes(StandardCharsets.UTF_8));

        assertFalse(XMLUtils.isValidXML("<?xml version=\"1.0\"?>\n"
                + "<!DOCTYPE test [<!ENTITY name SYSTEM \"" + text.toURI() + "\">]>\n"
                + "<test>&name;</test>"));
    }

    /**
     * Given a document whose document type declaration points at a local DTD file that exists and
     * is well formed, when it is checked, then it is not valid.
     */
    @Test
    public void isValidXML_doctypeWithFileDtd_isNotValid() throws IOException {

        final File dtd = temporaryFolder.newFile("test.dtd");
        Files.write(dtd.toPath(), "<!ELEMENT test (#PCDATA)>".getBytes(StandardCharsets.UTF_8));

        assertFalse(XMLUtils.isValidXML("<?xml version=\"1.0\"?>\n"
                + "<!DOCTYPE test SYSTEM \"" + dtd.toURI() + "\">\n"
                + "<test>value</test>"));
    }

    /**
     * Given a parser that does not support one of the required settings, when the factory is
     * configured, then no factory is returned and no exception escapes, so the class still loads.
     */
    @Test
    public void newDocumentBuilderFactory_unsupportedFeature_returnsNull() throws ParserConfigurationException {

        final DocumentBuilderFactory unsupported = mock(DocumentBuilderFactory.class);
        doThrow(new ParserConfigurationException("not supported"))
                .when(unsupported).setFeature(anyString(), anyBoolean());

        assertNull(XMLUtils.newDocumentBuilderFactory(unsupported));
    }

    /**
     * Given a parser that does not support XInclude settings, when the factory is configured,
     * then no factory is returned and no exception escapes.
     */
    @Test
    public void newDocumentBuilderFactory_unsupportedXInclude_returnsNull() {

        final DocumentBuilderFactory unsupported = mock(DocumentBuilderFactory.class);
        doThrow(new UnsupportedOperationException("not supported"))
                .when(unsupported).setXIncludeAware(anyBoolean());

        assertNull(XMLUtils.newDocumentBuilderFactory(unsupported));
    }

    /**
     * Given a parser that rejects one of the required settings with an unchecked exception other
     * than the ones JAXP declares, when the factory is configured, then no factory is returned and
     * no exception escapes.
     */
    @Test
    public void newDocumentBuilderFactory_featureRejectedWithUncheckedException_returnsNull()
            throws ParserConfigurationException {

        final DocumentBuilderFactory unsupported = mock(DocumentBuilderFactory.class);
        doThrow(new IllegalArgumentException("not supported"))
                .when(unsupported).setFeature(anyString(), anyBoolean());

        assertNull(XMLUtils.newDocumentBuilderFactory(unsupported));
    }

    /**
     * Given no configured factory, when a well-formed document is checked, then it is not valid:
     * nothing is parsed with a parser that could not be configured.
     */
    @Test
    public void isValidXML_noConfiguredFactory_isNotValid() {

        assertFalse(XMLUtils.isValidXML("<test><test1/></test>", null));
    }
}
