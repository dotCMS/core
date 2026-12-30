package com.dotmarketing.portlets.fileassets.ajax;

import static org.junit.Assert.assertEquals;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.Test;

/**
 * Unit tests for {@link FileAssetAjax}, the remote-scripting facade of the legacy file editor.
 */
public class LegacyFileEditorFacadeTest {

    /**
     * Method to test: the public methods {@link FileAssetAjax} exposes to the browser.
     * When: the class is inspected for the operations the legacy editor can call remotely.
     * Should: offer only loading a file's text; saving a binary goes through the content save,
     * which uploads the new file first.
     */
    @Test
    public void exposesOnlyTheTextLoader() {
        final Set<String> exposed = Arrays.stream(FileAssetAjax.class.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .map(Method::getName)
                .collect(Collectors.toSet());

        assertEquals(Set.of("getWorkingTextFile"), exposed);
    }
}
