package com.dotmarketing.util;

import com.liferay.util.StringPool;
import org.apache.lucene.queryparser.classic.ParseException;

/**
 * Utility class in charge of dealing with Lucene Queries that require a specific formatting, validation, or addition of
 * default parameters.
 *
 * @author Fabrizzio Araya
 * @since Jun 21, 2018
 */
public class LuceneQueryUtils {

    /**
     * Removes the {@code "query_"} prefix that might be included in the Lucene query.
     *
     * @param luceneQuery The Lucene query.
     *
     * @return The Lucene query without the {@code "query_"} prefix.
     */
    private static String removeQueryPrefix(final String luceneQuery) {
        return (luceneQuery.startsWith("query_") ? luceneQuery.replace("query_", StringPool.BLANK)
                : luceneQuery
        );
    }

    /**
     * This method basically does two things:
     * <ol>
     *     <li>Gets rid of the 'query_' prefix.</li>
     *     <li>Adds an additional condition to ensure we exclude all content of type {@code host} since access to
     *     Content Type Host is limited.</li>
     * </ol>
     *
     * @param luceneQuery The Lucene query that will be treated.
     *
     * @return The sanitized query.
     */
    public static String sanitizeBulkActionsQuery(final String luceneQuery) {
        return removeQueryPrefix(luceneQuery) + " -contentType:host";
    }

    /**
     * The characters of the Lucene {@code query_string} syntax that must be backslash-escaped to be
     * treated as literals: {@code \ + - ! ( ) : ^ [ ] " { } ~ * ? | & /}.
     */
    public static final String LUCENE_SPECIAL_CHARS = "\\+-!():^[]\"{}~*?|&/";

    /**
     * Backslash-escapes the Lucene {@code query_string} special characters in the given term, so it
     * is matched as a literal and cannot change the query. Any {@code *} wildcard a caller wraps
     * around the term must be added <em>after</em> escaping.
     *
     * @param term the raw term to escape; must not be {@code null}
     *
     * @return the term with every Lucene special character backslash-escaped
     */
    public static String escape(final String term) {
        final StringBuilder escaped = new StringBuilder(term.length() + 8);
        for (int i = 0; i < term.length(); i++) {
            final char c = term.charAt(i);
            if (LUCENE_SPECIAL_CHARS.indexOf(c) >= 0) {
                escaped.append('\\');
            }
            escaped.append(c);
        }
        return escaped.toString();
    }

}
