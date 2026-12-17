package com.dotmarketing.util;

import java.util.Set;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * Pins the portlet ids that issues #37574 and #37356 add to or remove from the product's portlet
 * id registry, plus one existing id as a regression guard on the name-derivation rule.
 *
 * @author hassandotcms
 */
public class PortletIDTest {

    /**
     * Given Scenario: the Tools portlet id is looked up in the registry.
     * Expected Result: {@code tools}, the id every Tools gate accepts now that the portlet is
     * promoted.
     */
    @Test
    public void toolsId() {
        assertEquals("tools", PortletID.TOOLS.toString());
    }

    /**
     * Given Scenario: the registry is searched for the retired Users, Roles and Tools beta ids and
     * the ids of the removed legacy Users and Roles &amp; Tools screens.
     * Expected Result: none of them is declared.
     */
    @Test
    public void retiredIdsAreGone() {
        final Set<String> retired =
                Set.of("users-beta", "roles-beta", "tools-beta", "users-legacy", "roles-legacy");
        for (final PortletID portletId : PortletID.values()) {
            assertFalse("The registry still declares " + portletId.toString(),
                    retired.contains(portletId.toString()));
        }
    }

    /**
     * Given Scenario: the Language Variables tool, which ships with the product but is stored as
     * a database row, is looked up in the registry.
     * Expected Result: its stored id {@code c_Language-Variables}, so the custom-tool predicate
     * treats it as a product tool.
     */
    @Test
    public void languageVariablesId() {
        assertEquals("c_Language-Variables", PortletID.LANGUAGE_VARIABLES.toString());
    }

    /**
     * Given Scenario: an existing constant with a derived id.
     * Expected Result: unchanged, proving the additions did not disturb the derivation rule.
     */
    @Test
    public void existingDerivedIdUnchanged() {
        assertEquals("roles", PortletID.ROLES.toString());
    }
}
