package com.dotcms.javadoc.doclet;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Writes compact JSON for the doclet output. The module stays on the JDK only,
 * so this class avoids a third-party JSON library.
 */
final class Json {

    private Json() {
    }

    /**
     * Serializes a map as one JSON object. Nested maps and lists are supported.
     *
     * @param value the object to write
     * @return compact JSON text
     */
    static String object(final Map<String, Object> value) {
        final StringBuilder out = new StringBuilder();
        write(out, value);
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    /**
     * Writes one JSON value.
     */
    private static void write(final StringBuilder out, final Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String text) {
            writeString(out, text);
        } else if (value instanceof Boolean || value instanceof Number) {
            out.append(value);
        } else if (value instanceof Map<?, ?> map) {
            writeMap(out, (Map<String, Object>) map);
        } else if (value instanceof List<?> list) {
            writeList(out, list);
        } else {
            writeString(out, String.valueOf(value));
        }
    }

    /**
     * Writes a JSON object.
     */
    private static void writeMap(final StringBuilder out, final Map<String, Object> map) {
        out.append('{');
        final Iterator<Map.Entry<String, Object>> entries = map.entrySet().iterator();
        while (entries.hasNext()) {
            final Map.Entry<String, Object> entry = entries.next();
            writeString(out, entry.getKey());
            out.append(':');
            write(out, entry.getValue());
            if (entries.hasNext()) {
                out.append(',');
            }
        }
        out.append('}');
    }

    /**
     * Writes a JSON array.
     */
    private static void writeList(final StringBuilder out, final List<?> list) {
        out.append('[');
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            write(out, list.get(i));
        }
        out.append(']');
    }

    /**
     * Writes a JSON string with the required escapes, including {@code U+2028} and {@code U+2029}.
     */
    private static void writeString(final StringBuilder out, final String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            final char ch = text.charAt(i);
            switch (ch) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (ch < 0x20 || ch == '\u2028' || ch == '\u2029') {
                        out.append(String.format("\\u%04x", (int) ch));
                    } else {
                        out.append(ch);
                    }
                }
            }
        }
        out.append('"');
    }
}
