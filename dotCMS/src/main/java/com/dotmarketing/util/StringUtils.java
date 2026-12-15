package com.dotmarketing.util;

import static org.apache.commons.lang.StringUtils.split;

import com.google.common.base.CaseFormat;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONObject;
import com.dotcms.repackage.org.jsoup.Jsoup;
import com.dotcms.rest.api.v1.temp.TempFileAPI;
import com.dotcms.uuid.shorty.ShortyException;
import com.google.common.hash.Hashing;
import com.liferay.util.StringPool;

import javax.validation.constraints.NotNull;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringTokenizer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class StringUtils {

    private final static char COMMA = ',';
    public static final char[] BLANK_CHARS = StringPool.BLANK.toCharArray();

    // Pattern is threadsafe
    private static final Pattern camelCaseLowerPattern = Pattern.compile("^[a-z]([a-zA-Z0-9]+)*$");
    private static final Pattern camelCaseUpperPattern = Pattern.compile("^[A-Z]([a-zA-Z0-9]+)*$");

    private static Map<String, Pattern> patternCacheMap = new ConcurrentHashMap<>();

    public static String formatPhoneNumber(String phoneNumber) {
        try {
            String s = phoneNumber.replaceAll("\\(|\\)|:|-|\\.", "");

            s = s.replaceAll("(\\d{3})(\\d{3})(\\d{4})(\\d{3})*", "($1) $2-$3x$4");

            if (s.endsWith("x")){
                s = s.substring(0, s.length() - 1);
            }
            return s;
        } catch (Exception ex) {
            return "";
        }
    }

    public static boolean isHtml(final String htmlString) {

        if(!htmlString.contains("<") || !htmlString.contains(">")){
            return false;
        }

        try {
            Jsoup.parse(htmlString);
        } catch (Exception e) {
            return false;
        }

        return true;
    }


    public static List<String> splitOnCommasWithQuotes(String importPackage){
        
        if(UtilMethods.isEmpty(importPackage)){
            return   Collections.emptyList();
         }
        
        List<String> tokensList = new ArrayList<>();
        boolean inQuotes = false;
        StringBuilder b = new StringBuilder();
        for (char c : importPackage.toCharArray()) {
            switch (c) {
            case ',':
                if (inQuotes) {
                    b.append(c);
                } else {
                    tokensList.add(b.toString());
                    b = new StringBuilder();
                }
                break;
            case '\"':
                inQuotes = !inQuotes;
            default:
                b.append(c);
            break;
            }
        }
        tokensList.add(b.toString());

        return tokensList;
        
    }
    
    
    
    
    

    public static boolean isJson(String jsonString) {
        if(!jsonString.contains("{") || !jsonString.contains("}")){
            return false;
        }
        try {
            if (jsonString.startsWith("{"))
                new JSONObject(jsonString);
            else if (jsonString.startsWith("["))
                new JSONArray(jsonString);

            return true;
        } catch (Exception e) {
            return false;
        }
    }
    
    public static String camelCaseLower(String variable) {
        // are we already camelCase?
        if(camelCaseLowerPattern.matcher(variable).find()){
            return variable;
        }
        String var = variable.toLowerCase().replaceAll("[^a-z\\d]", StringPool.DASH);
        while (UtilMethods.isSet(var) && (var.startsWith("-")
                || Character.isDigit(var.charAt(0)))) {
            var = var.substring(1);
        }
        return CaseFormat.LOWER_HYPHEN.to(CaseFormat.LOWER_CAMEL,var);
    }
    
    public static String camelCaseUpper(String variable) {
            // are we already camelCase?
        if(camelCaseUpperPattern.matcher(variable).find()){
            return variable;
        }
        String ret = camelCaseLower(variable);
        if (UtilMethods.isSet(ret)) {

            String firstChar = ret.substring(0, 1);
            return firstChar.toUpperCase() + ret.substring(1);
        }

        return ret;
    }
    
    public static boolean isSet(String test){
        return UtilMethods.isSet(test);
    }
    
    public static String nullEmptyStr(String test){
        return isSet(test) ? test : null;
    }
    
    /**
     * Split the string by commas
     * Pre: string argument must be not null
     * @param string {@link String}
     * @return String array
     */

    public static String [] splitByCommas (final String string) {

        return split(string, COMMA);
    } // splitByComma.

    // this the pattern for replace variables, such as {xxx} @see interpolate method
    private static final String ALPHA_HYPHEN_VARIABLE_REGEX = "{(.*?)}";

    /**
     * Replace any expression with {?} by the right value in the context Map (interpolation)
     * The objects inside the Map values will be called by the toString method.
     * @param expression {@link String}
     * @param parametersMap {@link Map}
     * @return String
     */
    public  static String interpolate (final String expression,
                                     final Map<String, Object> parametersMap) {

        // PRECONDITIONS
        if (null == expression) {

            return StringPool.BLANK;
        }

        if (null == parametersMap || parametersMap.size() == 0) {

            return expression;
        }

        final StringBuilder interpolatedBuilder =
                new StringBuilder(expression);

        String normalizeMatch;

        final List<RegExMatch> regExMatches =
                RegEX.find(expression, ALPHA_HYPHEN_VARIABLE_REGEX);

        if ((null != regExMatches) && (regExMatches.size() > 0)) {

            // we need to start replacing from the end, to avoid conflicts with the shift chars.
            Collections.reverse(regExMatches);

            for (RegExMatch regExMatch : regExMatches) {

                if (null != regExMatch.getMatch() && regExMatch.getMatch().length() > 2) {

                    // removes from the match the curly braces {}
                    normalizeMatch = regExMatch.getMatch().substring
                            (1, regExMatch.getMatch().length() - 1);

                    if (null != parametersMap.get(normalizeMatch)) {

                        interpolatedBuilder.replace(regExMatch.getBegin(),
                                regExMatch.getEnd(), parametersMap.get(normalizeMatch).toString());
                    }
                }
            }
        }

        return interpolatedBuilder.toString();
    } // interpolate.

    /**
     * Retrieve a map with all the expression that successfully found a match in the parametersMap.
     *
     * @param expression {@link String}
     * @param parametersMap {@link Map}
     * @return Map with all matches, key is the variable and value is the match for that variable.
     */
    public static Map<String, Object> getInterpolateMatches(final String expression,
                                                            final Map<String, Object> parametersMap){
        Map<String, Object> interpolateMatches = new HashMap<>();
        // PRECONDITIONS
        if (null != expression && null != parametersMap && parametersMap.size() != 0) {
            final List<RegExMatch> regExMatches = RegEX.find(expression, ALPHA_HYPHEN_VARIABLE_REGEX);

            if ((null != regExMatches) && (regExMatches.size() > 0)) {
                // we need to start replacing from the end, to avoid conflicts with the shift chars.
                Collections.reverse(regExMatches);

                for (RegExMatch regExMatch : regExMatches) {

                    if (null != regExMatch.getMatch() && regExMatch.getMatch().length() > 2) {
                        // removes from the match the curly braces {}
                        String normalizeMatch = regExMatch.getMatch().substring(1, regExMatch.getMatch().length() - 1);

                        if (null != parametersMap.get(normalizeMatch)) {
                            interpolateMatches.put(normalizeMatch, parametersMap.get(normalizeMatch).toString());
                        }
                    }
                }
            }
        }

        return interpolateMatches;
    }

    public static <T> T getOrDefault (final T value, final Supplier<T> defaultSupplier) {
        return value != null ? value : defaultSupplier.get();
    }

    /**
     * Returns true if the pattern match on the string
     * @param string  String string to search
     * @param pattern String pattern to search
     * @return boolean true if match
     */
    public static boolean matches (final String string, final String pattern) {

        if (!patternCacheMap.containsKey(pattern)) {
            patternCacheMap.put(pattern, Pattern.compile(pattern));
        }

        return patternCacheMap.get(pattern).matcher(string).matches();
    }

    /**
     * Abbreviate for StringBuilder
     * @return StringBuilder
     */
    public static StringBuilder builder () {

        return new StringBuilder();
    }

    /**
     * Abbreviate for StringBuilder
     * @param sequences (optional array of sequences)
     * @return StringBuilder
     */
    public static StringBuilder builder (final CharSequence... sequences) {

        final StringBuilder builder = new StringBuilder();

        if (null != sequences) {

            for (final CharSequence charSequence: sequences) {

                if (null != charSequence) {
                    builder.append(charSequence);
                }
            }
        }

        return builder;
    } // builder.

    /**
     * Abbreviate for StringBuilder
     * @param objects (optional array of Object, the toString will be append to the builder)
     * @return StringBuilder
     */
    public static StringBuilder builder (final Object... objects) {

        final StringBuilder builder = new StringBuilder();

        if (null != objects) {

            for (final Object object: objects) {

                if (null != object) {
                    builder.append(object.toString());
                }
            }
        }

        return builder;
    } // builder.

    /**
     * Lowercases space-delimited tokens that do not match the regex, preserving spaces.
     */
    public static String lowercaseStringExceptMatchingTokens(final String query,
            final String regex) {
        if (query.isEmpty()) {
            return query;
        }

        final StringTokenizer tokenizer = new StringTokenizer(query, " ", true);
        final StringBuilder loweredString = new StringBuilder();
        final Matcher matcher = Pattern.compile(regex).matcher("");

        while (tokenizer.hasMoreElements()) {
            String token = tokenizer.nextToken();
            if (!matcher.reset(token).matches()) {
                token = token.toLowerCase();
            }
            loweredString.append(token);
        }

        return loweredString.toString();
    }

    /**
     * The value of a {@code "format"} member in a JSON search query, e.g. the {@code yyyy-MM} in
     * {@code "date_histogram": {"field": "moddate", "format": "yyyy-MM"}}. Group 1 is the value,
     * escaped characters included. The member name is matched in any case, because the query is
     * lowercased around it anyway.
     */
    private static final Pattern JSON_FORMAT_VALUE = Pattern.compile(
            "\"(?i:format)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    /**
     * Lowercases a JSON search query the way {@link #lowercaseStringExceptMatchingTokens(String, String)}
     * does, except the values of its {@code "format"} members, which are kept as written.
     *
     * <p>dotCMS lowercases search queries so mixed-case field names and values match the lowercased
     * index. A {@code format} value is a date or number pattern, where case is meaning: {@code MM} is
     * the month and {@code mm} the minute, {@code HH} a 24-hour and {@code hh} a 12-hour clock. A
     * lowercased {@code "format": "yyyy-MM"} prints {@code 2024-00} instead of {@code 2024-01} in a
     * {@code date_histogram}, and parses the dates of a {@code range} query wrongly. Every other part of
     * the query is lowercased as before.</p>
     *
     * @param query the JSON search query
     * @param regex the tokens to leave as written, as for {@link #lowercaseStringExceptMatchingTokens}
     * @return the lowercased query, with its {@code format} values unchanged
     */
    public static String lowercaseJsonQueryExceptFormats(final String query, final String regex) {
        if (query == null || query.isEmpty()) {
            return query;
        }
        final Matcher matcher = JSON_FORMAT_VALUE.matcher(query);
        final StringBuilder result = new StringBuilder(query.length());
        int lowercasedUpTo = 0;
        while (matcher.find()) {
            result.append(lowercaseStringExceptMatchingTokens(
                    query.substring(lowercasedUpTo, matcher.start(1)), regex));
            result.append(matcher.group(1));
            lowercasedUpTo = matcher.end(1);
        }
        result.append(lowercaseStringExceptMatchingTokens(query.substring(lowercasedUpTo), regex));
        return result.toString();
    }


    /**
     * this is just a reference to the FileUtil methos, 
     * added for findability
     * @param fileName
     * @return
     */
    public static String sanitizeFileName(final String fileName) {
      return FileUtil.sanitizeFileName(fileName);
      
    }

    private static final Pattern quotedLiteral = Pattern.compile("(?:^|\\s)*['\"]([a-zA-Z0-9-_]+)['\"](?:$|\\s)*", Pattern.MULTILINE);

    /**
     * This method is useful to isolate quoted literals hence `my-literal` or `12345abc` or `1se34s-23r45-eE8u76-223df` or even "this"
     * Anything enclosed within quotes (single and double) containing an alphanumeric char or dash will be matched.
     * if the enclosed text has a blank it is not considered a literal.
     * Meaning that neither `1234 456` nor `abc def`  will no be matched.
     * @param input a multiline string
     * @return list of matches found.
     */
    public static List<String> quotedLiteral(final String input) {
        final List<String> strings = new ArrayList<>();
        final Matcher matcher = quotedLiteral.matcher(input);
        while (matcher.find()) {
            strings.add(matcher.group(1));
        }
        return strings;
    }

    
    

    /**
     * Takes a string and makes it a Shorty, based on the minimum length passed in.  This method was
     * moved from the ShortyAPI so that is can be used in Unit testing without having to init our whole framework
     * @param shortStr
     * @param minLength
     * @return
     */
    public static String shortify(final String shortStr, final int minLength) {
      try {

        if (UtilMethods.isSet(shortStr)) {

          final String trimmedShortStr = shortStr.trim().replaceAll("-", "");
          final int    min             = Math.min(trimmedShortStr.length(), minLength);

          return (trimmedShortStr.startsWith(TempFileAPI.TEMP_RESOURCE_PREFIX)) ? trimmedShortStr : 
                  trimmedShortStr.substring(0, min);
        }

        return shortStr;
      } catch (Exception se) {
          throw new ShortyException("shorty " + shortStr + " is not a short id.  Short Ids should be "
                  + minLength + " alphanumeric chars in length", se);
      }
    }

    /**
     * Given a SLASH delimited string extract the base path
     *
     * @param path path
     * @return base path
     */
    public static String getBasePath(final String path) {
        final List<String> parts = Arrays.asList(getOrDefault(path, () -> "").split(StringPool.SLASH));
        return String.join(StringPool.SLASH, parts.isEmpty() ? parts : parts.subList(0, parts.size() - 1));
    }

    /**
     * Returns true if provided paths share the same base path.
     * AKA: if they are siblings.
     *
     * @param path one path to compare
     * @param otherPath other path to compare
     * @return tru if they are siblings, otherwise false
     */
    public static boolean shareSamePath(final String path, final String otherPath) {
        return getBasePath(path).equals(getBasePath(otherPath));
    }

   private static final Pattern pattern = Pattern.compile("\\s");

    /**
     * How can I find whitespace in a String?
     * @param in
     * @return
     */
   public static boolean hasWhiteSpaces(final String in){
      return pattern.matcher(in).find();
   }

    /**
     * Method to convert camel case convention into snake case
     * @param parameter
     * @return
     * E.g: input = inputString, output = input_string
     */
    public static String convertCamelToSnake(final String parameter)
    {
        if(parameter == null || parameter.equals(StringPool.BLANK))
            return StringPool.BLANK;

        if(parameter.length() == 1)
           return org.apache.commons.lang.StringUtils.lowerCase(parameter);

        final StringBuilder result = new StringBuilder();

        // Append first character(in lower case)
        char firstLetter = parameter.charAt(0);

        result.append(Character.toLowerCase(firstLetter));

        // Traverse the string
        for (int i = 1; i < parameter.length(); i++) {

            char currentCharacter = parameter.charAt(i);

            // Check if the character is upper case then append '_' and such character (in lower case) to the result string
            if (Character.isUpperCase(currentCharacter)) {
                result.append("_").append(Character.toLowerCase(currentCharacter));
            }

            // If the character is lower case then add such character into the result string
            else {
                result.append(currentCharacter);
            }
        }

        // return the result string
        return result.toString();
    }

    public static char[] toCharArray(final String value) {
        return toCharArray(value, null);
    }

    public static char[] toCharArraySafe(final String value) {
        return toCharArray(value, BLANK_CHARS);
    }

    public static char[] defensiveCopy(final char[] value) {
        return Optional.ofNullable(value).map(v -> Arrays.copyOf(v, v.length)).orElse(BLANK_CHARS);
    }

    /**
     * This method takes a string as input and returns the SHA-256 hash of the input string.
     *
     * @param text The input text to be hashed
     * @return The SHA-256 hash of the input text
     */
    public static String hashText(@NotNull final String text) {
        return Hashing.sha256()
                .hashString(text, StandardCharsets.UTF_8)
                .toString();
    }

    /**
     * Joins one-character length elements with other one-character length elements in an underscore-delimited string.
     * If a part and the next part are both one-character length, they are joined without an underscore.
     * Otherwise, the part is kept as is.
     *
     * @param input The underscore-delimited string to process.
     * @return The processed string where one-character length elements are joined with other one-character length elements.
     */
    public static String joinOneCharElements(final String input) {
        if (UtilMethods.isEmpty(input)) {
            return input;
        }

        final StringBuilder sb = new StringBuilder();
        Arrays.stream(input.split(StringPool.UNDERLINE))
                .forEach(element -> {
                    if (sb.length() == 0) {
                        sb.append(element);
                    } else if (element.length() > 1) {
                        sb.append(StringPool.UNDERLINE).append(element);
                    } else {
                        sb.append(element);
                    }
                });

        return sb.toString();
    }

    private static char[] toCharArray(final String value, final char[] defaultChars) {
        return Optional.ofNullable(value).map(String::toCharArray).orElse(defaultChars);
    }

    public static String format(final String template, final Map<String, String> values) {
        String result = template;

        for (Map.Entry<String, String> entry : values.entrySet()) {
            result = result.replace(":" + entry.getKey(), entry.getValue());
        }
        return result;
    }

    /**
     * Masks a sensitive value for safe logging: returns a fixed-width mask plus the final
     * character so the value can be sanity-checked against its source without exposing it
     * (e.g. {@code "s3cret"} → {@code "****t"}).
     *
     * <p>The fixed-width mask intentionally does not reveal the secret's real length. A
     * single-character secret is masked entirely so its only character is never leaked, and an
     * unset (null/empty) value is rendered as {@code "(not set)"}.</p>
     *
     * @param value the sensitive value (password, token, etc.); may be {@code null}
     * @return the masked representation, never {@code null}
     */
    public static String maskSecret(final String value) {
        if (!UtilMethods.isSet(value)) {
            return "(not set)";
        }
        if (value.length() == 1) {
            return "****";
        }
        return "****" + value.charAt(value.length() - 1);
    }
}