package com.dotcms.publishing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.publishing.output.BundleOutput;
import com.dotcms.util.CollectionsUtils;
import com.dotcms.util.IntegrationTestInitService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.liferay.portal.model.User;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.BeforeClass;
import org.junit.Test;

public class BundlerUtilTest {

    @BeforeClass
    public static void prepare() throws Exception {
        //Setting web app environment
        IntegrationTestInitService.getInstance().init();
    }


    /**
     * <b>Method to test:</b> {@link BundlerUtil#jsonToObject(File, TypeReference)}<br></br>
     * <b>Given Scenario:</b> A map is serialized to JSON. Then, the JSON was deserialized and results compared<br></br>
     * <b>ExpectedResult:</b> The original map is returned after the serialization/deserialization process
     * @throws IOException
     */
    @Test
    public void test_jsonToObject_when_typeReference() throws IOException {
        final Map<String, Integer> myInitialMap = Map.of("firstItem", 1, "secondItem", 2);

        //The collection is serialized to a JSON file
        final File tempFile = File.createTempFile("testJsonToObject", ".json");
        BundlerUtil.objectToJSON(myInitialMap, tempFile);

        //The collection is deserialized
        final Map<String, Integer> result = BundlerUtil.jsonToObject(tempFile, new TypeReference<>() {});
        assertNotNull(result);
        assertEquals(2, result.size());
        assertEquals(1, result.get("firstItem").intValue());
        assertEquals(2, result.get("secondItem").intValue());
    }

    /**
     * <b>Method to test:</b> {@link BundlerUtil#writeBundleXML(PublisherConfig, BundleOutput)}<br></br>
     * <b>Given Scenario:</b> a bundle configuration whose user has a password, a password-reset
     * token and a remember-me token<br></br>
     * <b>ExpectedResult:</b> the written bundle.xml names the user but has none of those values
     * or their elements, the configuration read back from it has the user with none of them,
     * and the given configuration keeps its user as it was
     */
    @Test
    public void test_writeBundleXML_leavesUserCredentialsOut() throws IOException {
        final User user = new User("bundle-xml-user");
        user.setCompanyId("dotcms.org");
        user.setEmailAddress("bundle-xml-user@example.com");
        user.setPassword("stored-password-value");
        user.setIcqId("reset-token-value");
        user.setRememberMeToken("remember-me-token-value");
        final PublisherConfig config = new PublisherConfig();
        config.setUser(user);

        final ByteArrayOutputStream written = new ByteArrayOutputStream();
        final BundleOutput output = mock(BundleOutput.class);
        when(output.addFile(anyString())).thenReturn(written);

        BundlerUtil.writeBundleXML(config, output);

        final String xml = written.toString(StandardCharsets.UTF_8);
        assertTrue("bundle.xml must name the user", xml.contains("bundle-xml-user"));
        assertFalse("bundle.xml must carry no password", xml.contains("stored-password-value"));
        assertFalse("bundle.xml must carry no reset token", xml.contains("reset-token-value"));
        assertFalse("bundle.xml must carry no remember-me token",
                xml.contains("remember-me-token-value"));
        assertFalse("bundle.xml must have no password element", xml.contains("<__password>"));
        assertFalse("bundle.xml must have no reset token element", xml.contains("<__icqId>"));
        assertFalse("bundle.xml must have no remember-me token element",
                xml.contains("<__skinId>"));
        assertTrue("the configuration must keep its user", user == config.getUser());
        assertEquals("stored-password-value", config.getUser().getPassword());

        final PublisherConfig readBack = (PublisherConfig) BundlerUtil.xmlToObject(
                new ByteArrayInputStream(written.toByteArray()));
        assertEquals("the configuration read back must name the user",
                "bundle-xml-user", readBack.getUser().getUserId());
        assertNull("the user read back must have no password", readBack.getUser().getPassword());
        assertNull("the user read back must have no reset token", readBack.getUser().getIcqId());
        assertNull("the user read back must have no remember-me token",
                readBack.getUser().getRememberMeToken());
    }

}
