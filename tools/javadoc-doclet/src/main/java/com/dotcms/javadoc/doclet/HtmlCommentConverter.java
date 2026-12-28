package com.dotcms.javadoc.doclet;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts the small HTML subset that appears in Javadoc comments into Markdown.
 * Real HTML tags are converted or stripped. Generics such as {@code List<String>}
 * stay intact. Contents of code spans and fenced blocks are left unchanged.
 */
final class HtmlCommentConverter {

    private static final Pattern TAG = Pattern.compile("(?is)<(/)?([a-z0-9]+)([^>]*)>");
    private static final Pattern HREF = Pattern.compile("(?is)href\\s*=\\s*['\"]([^'\"]+)['\"]");
    private static final Pattern PRE = Pattern.compile("(?is)<pre\\b[^>]*>(.*?)</pre>");
    private static final Pattern CODE = Pattern.compile("(?is)<code\\b[^>]*>(.*?)</code>");
    private static final Pattern WRAPPING_CODE = Pattern.compile("(?is)^\\s*<code\\b[^>]*>(.*)</code>\\s*$");
    private static final Set<String> KNOWN_TAGS = Set.of(
            "p", "div", "br", "ul", "ol", "li", "pre", "code", "b", "strong", "i", "em", "a");
    private static final Set<String> STRIP_TAGS = Set.of(
            "h1", "h2", "h3", "h4", "h5", "h6",
            "table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption", "col", "colgroup",
            "span", "hr", "img", "dl", "dt", "dd", "blockquote", "font", "center", "tt",
            "small", "big", "sub", "sup", "u", "s", "strike", "nobr", "wbr",
            "section", "article", "header", "footer", "nav", "main", "figure", "figcaption",
            "label", "form", "input", "button", "select", "option", "textarea");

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
        final String withBlocks = replacePre(html);
        final String withCode = replaceTagged(withBlocks, CODE, false);
        return collapseBlankLines(decodeEntities(convertOutsideCode(withCode))).trim();
    }

    /**
     * Rewrites {@code <pre>} regions to fenced blocks and unwraps nested {@code <code>} or backticks.
     */
    private static String replacePre(final String html) {
        final Matcher matcher = PRE.matcher(html);
        final StringBuilder out = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            out.append(html, last, matcher.start());
            out.append("\n```\n").append(unwrapPreInner(matcher.group(1))).append("\n```\n");
            last = matcher.end();
        }
        out.append(html.substring(last));
        return out.toString();
    }

    /**
     * Removes a wrapping {@code <code>} pair or a wrapping pair of Markdown backticks.
     */
    private static String unwrapPreInner(final String inner) {
        String text = inner == null ? "" : inner;
        final Matcher code = WRAPPING_CODE.matcher(text);
        if (code.matches()) {
            text = code.group(1);
        }
        text = text.strip();
        if (text.startsWith("`") && text.endsWith("`") && text.length() >= 2) {
            text = text.substring(1, text.length() - 1);
        }
        return text.strip();
    }

    /**
     * Rewrites {@code <code>} regions to Markdown backticks and leaves the inner text alone.
     */
    private static String replaceTagged(final String html, final Pattern pattern, final boolean fence) {
        final Matcher matcher = pattern.matcher(html);
        final StringBuilder out = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            out.append(html, last, matcher.start());
            final String inner = matcher.group(1);
            if (fence) {
                out.append("\n```\n").append(inner).append("\n```\n");
            } else {
                out.append('`').append(inner.replace("`", "'")).append('`');
            }
            last = matcher.end();
        }
        out.append(html.substring(last));
        return out.toString();
    }

    /**
     * Converts HTML tags that sit outside Markdown code spans and fenced blocks.
     */
    private static String convertOutsideCode(final String html) {
        final StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < html.length()) {
            if (html.startsWith("```", i)) {
                final int end = html.indexOf("```", i + 3);
                if (end < 0) {
                    out.append(convertHtml(html.substring(i)));
                    break;
                }
                out.append(html, i, end + 3);
                i = end + 3;
                continue;
            }
            if (html.charAt(i) == '`') {
                final int end = html.indexOf('`', i + 1);
                if (end < 0) {
                    out.append(convertHtml(html.substring(i)));
                    break;
                }
                out.append(html, i, end + 1);
                i = end + 1;
                continue;
            }
            int nextTick = html.indexOf('`', i);
            if (nextTick < 0) {
                nextTick = html.length();
            }
            out.append(convertHtml(html.substring(i, nextTick)));
            i = nextTick;
        }
        return out.toString();
    }

    /**
     * Converts HTML tags in a fragment that is known to sit outside code.
     * Unknown tags that are not real HTML, such as {@code <String>}, are kept.
     */
    private static String convertHtml(final String html) {
        final StringBuilder out = new StringBuilder();
        final Deque<String> open = new ArrayDeque<>();
        final Matcher matcher = TAG.matcher(html);
        int last = 0;
        while (matcher.find()) {
            out.append(html, last, matcher.start());
            final boolean closing = matcher.group(1) != null;
            final String tag = matcher.group(2).toLowerCase(Locale.ROOT);
            final String attrs = matcher.group(3) == null ? "" : matcher.group(3);
            if (KNOWN_TAGS.contains(tag)) {
                apply(out, open, closing, tag, attrs);
            } else if (STRIP_TAGS.contains(tag) || !attrs.isBlank()) {
                // Drop real HTML tags and keep the enclosed text.
            } else {
                out.append(matcher.group());
            }
            last = matcher.end();
        }
        out.append(html.substring(last));
        return out.toString();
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
                // Known tags are handled above.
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
