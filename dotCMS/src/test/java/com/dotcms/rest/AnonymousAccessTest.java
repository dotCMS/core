package com.dotcms.rest;

import static com.dotcms.rest.AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import com.dotcms.UnitTestBase;
import com.dotcms.config.SystemTableConfigSource;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.EnvironmentVariablesService;
import com.dotmarketing.util.Logger;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.Properties;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/** Tests secure content defaults and the separate anonymous scripting opt-in. */
public class AnonymousAccessTest extends UnitTestBase {

    private static final String ENV_KEY = Config.envKey(CONTENT_APIS_ALLOW_ANONYMOUS);

    private Object originalSystemTable;
    private String originalValue;
    private String originalEnvironmentValue;

    /** Saves the shared configuration that the tests change, and starts them without the variable. */
    @Before
    public void saveConfiguration() throws Exception {
        originalSystemTable = configField("systemTableConfigSource").get(null);
        originalValue = Config.getStringProperty(CONTENT_APIS_ALLOW_ANONYMOUS, null);
        originalEnvironmentValue = EnvironmentVariablesService.getInstance().getenv().remove(ENV_KEY);
    }

    /** Puts the shared configuration back, including the record of keys set by the environment. */
    @After
    @SuppressWarnings("unchecked")
    public void restoreConfiguration() throws Exception {
        configField("systemTableConfigSource").set(null, originalSystemTable);
        EnvironmentVariablesService.getInstance().getenv().remove(ENV_KEY);
        ((Set<String>) configField("environmentSetKeys").get(null)).remove(ENV_KEY);
        Config.setProperty(ENV_KEY, null);
        if (originalEnvironmentValue != null) {
            setInEnvironment(originalEnvironmentValue);
        }
        Config.setProperty(CONTENT_APIS_ALLOW_ANONYMOUS, originalValue);
    }

    private static Field configField(final String name) throws Exception {
        final Field field = Config.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void setInEnvironment(final String value) {
        EnvironmentVariablesService.getInstance().put(ENV_KEY, value);
        Config.initializeConfig();
    }

    private static void setInSystemTable(final String value) throws Exception {
        final SystemTableConfigSource systemTable = mock(SystemTableConfigSource.class);
        when(systemTable.getValue(CONTENT_APIS_ALLOW_ANONYMOUS)).thenReturn(value);
        configField("systemTableConfigSource").set(null, systemTable);
    }

    private static void setInProperties(final String value) {
        Config.setProperty(CONTENT_APIS_ALLOW_ANONYMOUS, value);
    }

    /** Every level set by an environment variable is used as is, whatever the System Table holds. */
    @Test
    public void testSystemSetting_WhenSetInEnvironment_ShouldKeepEveryLevel() throws Exception {
        setInSystemTable("NONE");

        setInEnvironment("WRITE");
        assertEquals(AnonymousAccess.WRITE, AnonymousAccess.systemSetting());

        for (final String padded : new String[] {"WRITE ", "WRITE\n"}) {
            setInEnvironment(padded);
            assertEquals(AnonymousAccess.WRITE, AnonymousAccess.systemSetting());
        }

        setInEnvironment("READ");
        assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());

        setInEnvironment("NONE");
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.systemSetting());

        setInEnvironment("invalid");
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.systemSetting());
    }

    /** A System Table value can allow anonymous reads but not anonymous writes. */
    @Test
    public void testSystemSetting_WhenSetInSystemTable_ShouldReduceWriteToRead() throws Exception {
        setInSystemTable("WRITE");
        assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());

        setInSystemTable("READ");
        assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());

        setInProperties("READ");
        setInSystemTable("NONE");
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.systemSetting());

        setInSystemTable("invalid");
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.systemSetting());
    }

    /** A properties file value can allow anonymous reads but not anonymous writes. */
    @Test
    public void testSystemSetting_WhenSetInProperties_ShouldReduceWriteToRead() {
        setInProperties("WRITE");
        assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());

        setInProperties("READ");
        assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());

        setInProperties("NONE");
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.systemSetting());

        setInProperties("invalid");
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.systemSetting());
    }

    /** The {@code DOT_} name in a properties file is not an environment variable. */
    @Test
    public void testSystemSetting_WhenPrefixedKeyIsInProperties_ShouldReduceWriteToRead() {
        Config.setProperty(ENV_KEY, "WRITE");
        assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());
    }

    /** A runtime change, as the configuration endpoint makes, can lower the level but not turn on writes. */
    @Test
    public void testSystemSetting_WhenChangedAtRuntime_ShouldNotTurnOnWrite() {
        for (final String environmentValue : new String[] {"NONE", "READ"}) {
            setInEnvironment(environmentValue);
            Config.setProperty(CONTENT_APIS_ALLOW_ANONYMOUS, "WRITE");
            assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());

            Config.setProperty(ENV_KEY, "WRITE");
            assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());
        }

        setInEnvironment("WRITE");
        Config.setProperty(CONTENT_APIS_ALLOW_ANONYMOUS, "NONE");
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.systemSetting());
    }

    /**
     * The setting is read on every request, so the warning is logged once for each stored value.
     * The spellings are not used by other tests, because the record of logged values is shared.
     */
    @Test
    public void testSystemSetting_WhenWriteIsReduced_ShouldWarnOncePerValue() {
        try (MockedStatic<Logger> logger = mockStatic(Logger.class)) {
            for (final String value : new String[] {"wRiTe", "wRITe"}) {
                setInProperties(value);
                AnonymousAccess.systemSetting();
                AnonymousAccess.systemSetting();
                logger.verify(() -> Logger.warn(any(Class.class), contains("'" + value + "'")));
            }
            logger.verify(() -> Logger.warn(any(Class.class), contains(ENV_KEY)),
                    times(2));
        }
    }

    /** Spaces around a stored value are ignored, and a padded WRITE is still reduced to READ. */
    @Test
    public void testSystemSetting_WhenStoredValueIsPadded_ShouldTrimIt() throws Exception {
        setInSystemTable(" READ ");
        assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());

        setInProperties(" read ");
        setInSystemTable(null);
        assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());

        setInSystemTable(" WRITE ");
        try (MockedStatic<Logger> logger = mockStatic(Logger.class)) {
            assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());
            assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());
            logger.verify(() -> Logger.warn(any(Class.class), contains("' WRITE '")));
        }
    }

    /** A missing or blank value resolves to NONE. */
    @Test
    public void testNullAndBlankResolveToNone() {
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.from(null));
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.from(""));
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.from("   "));
    }

    /** The shipped configuration must require authentication unless explicitly overridden. */
    @Test
    public void testBundledConfigurationDisallowsAnonymousAccess() throws IOException {
        final Properties properties = new Properties();
        try (InputStream stream = getClass().getClassLoader()
                .getResourceAsStream("dotmarketing-config.properties")) {
            assertNotNull("The bundled configuration must be on the classpath", stream);
            properties.load(stream);
        }
        assertEquals("NONE", properties.getProperty(CONTENT_APIS_ALLOW_ANONYMOUS));
    }

    /** Uppercase, lowercase, and mixed-case values must resolve to the same access level. */
    @Test
    public void testAccessValuesAreCaseInsensitive() {
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.from("NONE"));
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.from("none"));
        assertEquals(AnonymousAccess.NONE, AnonymousAccess.from("NoNe"));
        assertEquals(AnonymousAccess.READ, AnonymousAccess.from("READ"));
        assertEquals(AnonymousAccess.READ, AnonymousAccess.from("read"));
        assertEquals(AnonymousAccess.READ, AnonymousAccess.from("ReAd"));
        assertEquals(AnonymousAccess.WRITE, AnonymousAccess.from("WRITE"));
        assertEquals(AnonymousAccess.WRITE, AnonymousAccess.from("write"));
        assertEquals(AnonymousAccess.WRITE, AnonymousAccess.from("WrItE"));
    }

    /** A missing property must use the secure fallback, not enable anonymous reads. */
    @Test
    public void testMissingPropertyDisallowsAnonymousAccess() {
        try (MockedStatic<Config> config = mockStatic(Config.class)) {
            config.when(() -> Config.getStringProperty(eq(CONTENT_APIS_ALLOW_ANONYMOUS),
                    anyString())).thenAnswer(invocation -> invocation.getArgument(1));

            assertEquals(AnonymousAccess.NONE, AnonymousAccess.systemSetting());
        }
    }

    /** Administrators can still explicitly enable anonymous reads, case-insensitively. */
    @Test
    public void testExplicitReadStillAllowsAnonymousReads() {
        try (MockedStatic<Config> config = mockStatic(Config.class)) {
            config.when(() -> Config.getStringProperty(eq(CONTENT_APIS_ALLOW_ANONYMOUS),
                    anyString())).thenReturn("read");

            assertEquals(AnonymousAccess.READ, AnonymousAccess.systemSetting());
        }
    }

    /**
     * When SCRIPTING_APIS_ALLOW_ANONYMOUS is unset, anonymous callers are kept out of the
     * scripting endpoints; setting it to true lets them in.
     */
    @Test
    public void scriptingEndpointsAllowAnonymous_defaultsToFalse_andHonoursTrue() {
        final String original = Config.getStringProperty(AnonymousAccess.SCRIPTING_APIS_ALLOW_ANONYMOUS, null);
        try {
            Config.setProperty(AnonymousAccess.SCRIPTING_APIS_ALLOW_ANONYMOUS, null);
            assertFalse(AnonymousAccess.scriptingEndpointsAllowAnonymous());

            Config.setProperty(AnonymousAccess.SCRIPTING_APIS_ALLOW_ANONYMOUS, "true");
            assertTrue(AnonymousAccess.scriptingEndpointsAllowAnonymous());
        } finally {
            Config.setProperty(AnonymousAccess.SCRIPTING_APIS_ALLOW_ANONYMOUS, original);
        }
    }

}
