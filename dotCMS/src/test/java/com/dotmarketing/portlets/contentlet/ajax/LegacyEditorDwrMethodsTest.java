package com.dotmarketing.portlets.contentlet.ajax;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The methods the legacy content editor's DWR service offers. Links between contentlets are
 * changed only by saving the content, so the service offers no method of its own to drop one.
 */
class LegacyEditorDwrMethodsTest {

    @Test
    void publicMethods_linkBetweenContentlets_isChangedOnlyThroughTheContentSave() {
        // Given the public methods DWR offers for the legacy content editor
        final List<String> offered = Arrays.stream(ContentletAjax.class.getMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .map(Method::getName)
                .collect(Collectors.toList());

        // Then none of them drops the link between two contentlets
        assertTrue(offered.stream().noneMatch("unrelateContent"::equals),
                "Links between contentlets must be changed through the content save");
    }
}
