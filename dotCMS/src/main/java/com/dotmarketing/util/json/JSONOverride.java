package com.dotmarketing.util.json;

/**
 * An object that {@link JSONObject} and {@link JSONArray} print as another value.
 *
 * <p>{@link JSONObject} turns a {@link java.util.Map} into an object of its entries and any other
 * object into an object of its bean getters. An object that implements this interface can instead
 * hand over the value to print in its place, for example a map that must print the way the bean it
 * stands in for printed. The value is printed by the same rules as any other value.</p>
 *
 * <p>It is read by {@code JSONObject.wrap(Object)} (values reached while printing),
 * {@link JSONObject#JSONObject(java.util.Map)} and {@link JSONObject#JSONObject(Object)}. Jackson does
 * not read it, so it never changes REST output.</p>
 *
 * <p>The value may be a ready-made {@link JSONObject}, for example one that answers more keys than it
 * prints. {@code JSONObject.wrap(Object)} and {@code JSONTool.generate(Map)} then return that object
 * itself; the two constructors ignore it and build from this object as if it had no override.</p>
 */
public interface JSONOverride {

    /**
     * The value to print in place of this object: a map, a collection, a bean or a plain value.
     * Returning this object itself prints it as it would print without this interface.
     *
     * @return the value to print; must not lead back to this object, or printing never ends. Return
     *         plain maps, collections, beans or values, not another {@code JSONOverride} that answers a
     *         new object on every call: {@code JSONObject.wrap(Object)} follows overrides recursively.
     */
    Object toJSONOverride();
}
