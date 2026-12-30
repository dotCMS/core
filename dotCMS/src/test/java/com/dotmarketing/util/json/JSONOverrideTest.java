package com.dotmarketing.util.json;

import static org.junit.Assert.assertEquals;

import java.util.AbstractMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

/**
 * Unit tests for {@link JSONOverride}: an object that {@link JSONObject} prints as another value.
 */
public class JSONOverrideTest {

    /** A map that prints either as itself or as a single {@code shaped} entry. */
    private static final class ShapedMap extends AbstractMap<String, Object> implements JSONOverride {

        private final boolean reshape;

        /**
         * @param reshape whether to print as another value
         */
        private ShapedMap(final boolean reshape) {
            this.reshape = reshape;
        }

        /** @return one entry, {@code plain=1} */
        @Override
        public Set<Entry<String, Object>> entrySet() {
            return Map.<String, Object>of("plain", 1).entrySet();
        }

        /** @return {@code {"shaped": true}} when reshaping, otherwise this map */
        @Override
        public Object toJSONOverride() {
            if (!reshape) {
                return this;
            }
            final Map<String, Object> shape = new LinkedHashMap<>();
            shape.put("shaped", true);
            return shape;
        }
    }

    /** A bean that prints as a map. */
    public static final class ShapedBean implements JSONOverride {

        /** @return a getter the shape replaces */
        public String getName() {
            return "bean";
        }

        /** @return {@code {"shaped": "bean"}} */
        @Override
        public Object toJSONOverride() {
            return Map.of("shaped", "bean");
        }
    }

    /**
     * Method to test: {@link JSONObject#JSONObject(Map)} and {@link JSONObject#JSONObject(Object)}.
     * Given Scenario: a map and a bean that print as another value.
     * ExpectedResult: the JSON holds the other value, not the map entries nor the bean getters.
     */
    @Test
    public void testConstructors_WhenSourceIsShaped_ShouldPrintTheShape() {
        assertEquals("{\"shaped\":true}", new JSONObject((Map) new ShapedMap(true)).toString());
        assertEquals("{\"shaped\":\"bean\"}", new JSONObject(new ShapedBean()).toString());
    }

    /**
     * Method to test: {@code JSONObject.wrap(Object)}, used for every nested value.
     * Given Scenario: shaped values nested in a map and in a list.
     * ExpectedResult: each nested value prints as its shape.
     */
    @Test
    public void testWrap_WhenNestedValueIsShaped_ShouldPrintTheShape() {
        final Map<String, Object> outer = new LinkedHashMap<>();
        outer.put("map", new ShapedMap(true));
        outer.put("list", List.of(new ShapedBean()));
        assertEquals("{\"shaped\":true}", new JSONObject(outer).getJSONObject("map").toString());
        assertEquals("{\"shaped\":\"bean\"}", new JSONObject(outer).getJSONArray("list").get(0).toString());
    }

    /**
     * Method to test: {@link JSONObject#JSONObject(Map)} and {@code wrap(Object)}.
     * Given Scenario: a shaped map that returns itself as its shape.
     * ExpectedResult: it prints its entries, as any map without the interface.
     */
    @Test
    public void testConstructors_WhenShapeIsItself_ShouldPrintAsBefore() {
        assertEquals("{\"plain\":1}", new JSONObject((Map) new ShapedMap(false)).toString());
        assertEquals("{\"plain\":1}", new JSONObject(Map.of("m", new ShapedMap(false))).getJSONObject("m").toString());
    }
}
