package com.dotcms.javadoc.doclet;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts the small HTML subset that appears in Javadoc comments into Markdown.
 * Unknown tags are stripped and their text is kept.
 */
final class HtmlCommentConverter {

    private static final Pattern TAG = Pattern.compile("(?is)<(/)?([a-z0-9]+)([^>]*)>");
    private static final Pattern HREF = Pattern.compile("(?is)href\\s*=\\s*['\"]([^'\"]+)['\"]");

    private HtmlCommentConverter() {
    }

    /**
     * Converts HTML fragments in {@code html} to Markdown.
     *
     * @param html comment text that may contain HTML
     * @return Markdown text
     */
    static String toMarkdown(final String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }
        final StringBuilder out = new StringBuilder();
        final Deque<String> open = new ArrayDeque<>();
        final Matcher matcher = TAG.matcher(html);
        int last = 0;
        while (matcher.find()) {
            out.append(html, last, matcher.start());
            final boolean closing = matcher.group(1) != null;
            final String tag = matcher.group(2).toLowerCase(Locale.ROOT);
            final String attrs = matcher.group(3) == null ? "" : matcher.group(3);
            apply(out, open, closing, tag, attrs);
            last = matcher.end();
        }
        out.append(html.substring(last));
        return collapseBlankLines(decodeEntities(out.toString())).trim();
    }

    /**
     * Applies one HTML tag conversion.
     */
    private static void apply(
            final StringBuilder out,
            final Deque<String> open,
            final boolean closing,
            final String tag,
            final String attrs) {
        switch (tag) {
            case "p", "div" -> out.append("\n\n");
            case "br" -> out.append("  \n");
            case "ul", "ol" -> {
                if (!closing) {
                    open.push(tag);
                    out.append('\n');
                } else if (!open.isEmpty()) {
                    open.pop();
                    out.append('\n');
                }
            }
            case "li" -> {
                if (!closing) {
                    out.append("ol".equals(open.peek()) ? "1. " : "- ");
                } else {
                    out.append('\n');
                }
            }
            case "pre" -> out.append(closing ? "\n```\n" : "\n```\n");
            case "code" -> out.append('`');
            case "b", "strong" -> out.append("**");
            case "i", "em" -> out.append('*');
            case "a" -> {
                if (!closing) {
                    final Matcher href = HREF.matcher(attrs);
                    open.push(href.find() ? href.group(1) : "");
                    out.append('[');
                } else {
                    final String href = open.isEmpty() ? "" : open.pop();
                    out.append("](").append(href).append(')');
                }
            }
            default -> {
                // Drop unknown tags and keep the enclosed text.
            }
        }
    }

    /**
     * Decodes the HTML entities that commonly appear in comments.
     */
    private static String decodeEntities(final String text) {
        return text.replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&nbsp;", " ");
    }

    /**
     * Collapses extra blank lines left by stripped tags.
     */
    private static String collapseBlankLines(final String text) {
        return text.replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n");
    }
}
