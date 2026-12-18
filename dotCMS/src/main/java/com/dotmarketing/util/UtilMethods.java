package com.dotmarketing.util;


import com.dotcms.repackage.com.csvreader.CsvReader;
import com.dotcms.repackage.org.apache.struts.Globals;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.beans.Inode;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.exception.WebAssetException;
import com.dotmarketing.factories.PublishFactory;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.containers.model.ContainerVersionInfo;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.ContentletVersionInfo;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.model.IHTMLPage;
import com.dotmarketing.portlets.links.model.Link;
import com.dotmarketing.portlets.links.model.LinkVersionInfo;
import com.dotmarketing.portlets.templates.model.TemplateVersionInfo;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Paths;
import java.util.Base64;
import org.apache.commons.beanutils.PropertyUtils;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.velocity.Template;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.app.VelocityEngine;
import org.apache.velocity.context.Context;
import org.apache.velocity.util.introspection.SecureIntrospectorImpl;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.beans.PropertyDescriptor;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.text.DecimalFormat;
import java.text.NumberFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Random;
import java.util.StringTokenizer;
import java.util.TimeZone;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.Set;

/**
 * Provides several widely used routines that handle, verify or format many data structures, such as
 * date/time handling and conversion, array handling, collection handling and verification, HTTP
 * Request operations, file operations, business logic operations, HTML and String formatting etc.
 * 
 * @author Will Ezell
 * @since April 23, 2002
 * 
 */
public class UtilMethods {

    public static String VERSION_PREVIEW = "preview";

    private static final java.text.SimpleDateFormat DATE_TO_INT_TIME = new java.text.SimpleDateFormat("Hmm");

    private static final java.text.SimpleDateFormat JDBC_TO_DATE = new java.text.SimpleDateFormat("yyyy-M-d H:mm:ss");

    private static final java.text.SimpleDateFormat DATE_TO_HTML_TIME = new java.text.SimpleDateFormat("h:mma");

    private static final java.text.SimpleDateFormat DATE_TO_JS_TIME = new java.text.SimpleDateFormat("H:mm");

    private static final java.text.SimpleDateFormat DATE_TO_JDBC = new java.text.SimpleDateFormat("yyyy-MM-dd H:mm:ss");

    private static final java.text.SimpleDateFormat DATE_TO_SHORT_JDBC = new java.text.SimpleDateFormat("yyyy-MM-dd");

    private static final java.text.SimpleDateFormat DATE_TO_YEAR = new java.text.SimpleDateFormat("yyyy");

    private static final java.text.SimpleDateFormat DATE_TO_HTML_DATE = new java.text.SimpleDateFormat("M/d/yyyy");

    private static final java.text.SimpleDateFormat DATE_TO_DAY_VIEW_DATE = new java.text.SimpleDateFormat("MMMM d");

    private static final java.text.SimpleDateFormat HTML_DATETIME_TO_DATE = new java.text.SimpleDateFormat("M/d/yyyy h:mm a");

    private static final java.text.SimpleDateFormat HTML_DATETIME24_TO_DATE = new java.text.SimpleDateFormat("M/d/yyyy H:mm");

    private static final java.text.SimpleDateFormat HTML_DB_TO_DATE = new java.text.SimpleDateFormat("yyyy-MM-dd H:mm:ss.S");

    private static final java.text.SimpleDateFormat HTML_DB_TO_DATE2 = DATE_TO_JDBC;	// More generic. It ignores millisecond component

    private static final java.text.SimpleDateFormat GOOGLE_DATETIME_TO_DATE = new java.text.SimpleDateFormat("yyyyMMddhhmmss");

    private static final java.text.SimpleDateFormat GOOGLE_DATETIME_TO_HTML = new java.text.SimpleDateFormat("dd/MM/yyyy");

    private static final java.text.SimpleDateFormat DATE_TO_CONTENT_EXPIRES_DATE = new java.text.SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss");

    private static final java.text.SimpleDateFormat DATE_TO_PRETTY_HTML_DATE = new java.text.SimpleDateFormat("EEE, MMMM d yyyy");

    private static final java.util.Map<String, String> _CC_MAPPINGS = new HashMap<>();

    private static final java.text.SimpleDateFormat PIDMS_TEXT_TO_DATE = new java.text.SimpleDateFormat("yyyy/MM/dd h:mm a");

    private static final java.text.SimpleDateFormat DATE_TO_LONG_PRETTY_HTML_DATE = new java.text.SimpleDateFormat("EEE, d MMM yyyy hh:mm a");

    private static final java.text.SimpleDateFormat DATE_TO_PRETTY_HTML_DATE_2 = new java.text.SimpleDateFormat("MMMM d, yyyy");
    
    private static final java.text.SimpleDateFormat DATE_TO_LUCENE_DATE = new java.text.SimpleDateFormat("yyyyMMdd*");

    private static final Pattern REGEX_FILENAME_INVALID_CHARS = Pattern.compile("(\\.\\.)|(WEB-INF)|(META-INF)|([\\!\\:\\;\\&\\?\\$\\*\\\"\\/\\[\\]\\=\\|\\,\\#\\{\\}\\\\])");

    static {
        _CC_MAPPINGS.put("AMEX", "American Express");
        _CC_MAPPINGS.put("VISA", "Master Card / Visa");
        _CC_MAPPINGS.put("CHPW-AMEX", "American Express");
        _CC_MAPPINGS.put("CHPW-VISA-MC", "Master Card / Visa");
    }

    static HashMap<String, String> daysOfWeek = null;

    private static final String UTILMETHODS_DEFAULT_ENCODING = "UTF-8";

    private static final Set<String> VECTOR_EXTENSIONS = Set.of("svg", "eps", "ai", "dxf");

    public static final java.util.Date pidmsToDate(String d) {
        java.text.ParsePosition pos = new java.text.ParsePosition(0);

        return PIDMS_TEXT_TO_DATE.parse(d, pos);
    }

    public static final String join(String[] strArray, String separator) {
        StringBuffer strBuff = new StringBuffer();

        for (int k = 0; k < strArray.length; k++) {
            strBuff.append((String) strArray[k]).append(separator);
        }

        return strBuff.toString();
    }
    
    public static final String join(String[] strArray, String separator, boolean empty) {    	
    	if(strArray.length == 0 && empty)
    		return "EMPTY";
        return join(strArray,separator);
    }

    public static final String join(List<String> strList, String separator) {
        StringBuilder strBuff = new StringBuilder();
        for (String str : strList)
            strBuff.append(str).append(separator);
        return strBuff.toString();
    }

    public static final String getCookieValue(javax.servlet.http.Cookie[] cookies, String cookieName) {
        if (cookies != null) {
            for (int i = 0; i < cookies.length; i++) {
                javax.servlet.http.Cookie cookie = cookies[i];

                if (cookieName.equals(cookie.getName())) {
                    return (cookie.getValue());
                }
            }
        }

        return null;
    }

    public static final Cookie getCookie(javax.servlet.http.Cookie[] cookies, String cookieName) {
        if (cookies != null) {
            for (int i = 0; i < cookies.length; i++) {
                javax.servlet.http.Cookie cookie = cookies[i];

                if (cookieName.equals(cookie.getName())) {
                    return cookie;
                }
            }
        }

        return null;
    }

    public static final boolean isDateInRange(Date date, Date fromDate, Date toDate) {

        Calendar cal = Calendar.getInstance();
        if (fromDate != null) {
            cal.setTime(fromDate);
            cal.set(Calendar.HOUR, 0);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            fromDate = cal.getTime();
        }

        if (toDate != null) {
            cal.setTime(toDate);
            cal.set(Calendar.HOUR, 23);
            cal.set(Calendar.MINUTE, 59);
            cal.set(Calendar.SECOND, 59);
            toDate = cal.getTime();
        }

        return (fromDate != null ? date.after(fromDate) : true) && (toDate != null ? date.before(toDate) : true);

    }

    public static final String dateToHTMLTimeRange(java.util.Date x, java.util.Date y) {
        String k = dateToHTMLTime(x);
        String l = dateToHTMLTime(y);

        if (k.equals(l)) {
            return k;
        } else {
            return k + "-" + l;
        }
    }

    /**
     * Checks if a file path corresponds to an image based on its extension.
     * If the input appears to be a URL, query parameters are removed before checking the extension.
     *
     * @param fileName The file path or name to check
     * @return true if the file has an image extension, false otherwise
     */
    public static boolean isImage(final String fileName) {
        if (UtilMethods.isEmpty(fileName)) {
            return false;
        }

        String cleanFileName = fileName;

        // Check if fileName appears to be a URL
        boolean isLikelyUrl = cleanFileName.matches("^(https?://|www\\.).+") ||
                (cleanFileName.contains("/") && cleanFileName.contains("."));

        // Remove query parameters only if it looks like a URL
        if (isLikelyUrl) {
            int queryIndex = cleanFileName.indexOf('?');
            if (queryIndex > 0) {
                cleanFileName = cleanFileName.substring(0, queryIndex);
            }

            // Also remove URL fragments as they're not part of the file
            int fragmentIndex = cleanFileName.indexOf('#');
            if (fragmentIndex > 0) {
                cleanFileName = cleanFileName.substring(0, fragmentIndex);
            }
        }

        final String imageName = cleanFileName.toLowerCase();
        for (final String ext : FileUtil.IMAGE_EXTENSIONS.get()) {
            if (imageName.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static final String getMonthFromNow() {
        java.util.GregorianCalendar cal = new java.util.GregorianCalendar();
        cal.roll(java.util.Calendar.MONTH, 1);

        return DATE_TO_CONTENT_EXPIRES_DATE.format(cal.getTime());
    }

    public static String escapeSingleQuotes(String fixme) {
        return RegEX.replaceAll(fixme, "\\\\'", "'");
    }

    public static String escapeDoubleQuotes(String fixme) {
        return RegEX.replaceAll(fixme, "\\\\\"", "\\\"");
    }

    public static final String getMonthName(int x) {
        if ((x < 1) || (x > 12)) {
            x = 1;
        }

        String[] arr = { "", "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December" };

        return arr[x];
    }

    public static final String getNextMonthName(int month) {
        if ((month < 1) || (month > 12)) {
            month = 1;
        }

        String[] arr = { "", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December", "January" };

        return arr[month];
    }

    public static final int getNextMonthNumber(int month) {
        return ((month < 1) || (month > 11)) ? (month = 1) : (month + 1);
    }

    public static final String getPreviousMonthName(int x) {
        if ((x < 1) || (x > 12)) {
            x = 1;
        }

        String[] arr = { "", "December", "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November" };

        return arr[x];
    }

    public static final int getPreviousMonthNumber(int month) {
        return ((month < 2) || (month > 12)) ? (month = 12) : (month - 1);
    }

    public static boolean isNotSet(String string) {
        return !isSet(string);
    }

    /**
     *
     * @param collection
     * @return
     */
    public static boolean isNotSet(final Collection<?> collection) {
        return null == collection || collection.isEmpty();
    }

    public static final boolean isEmpty(String x) {
        return !isSet(x);
    }
    public static final boolean isSet(String x) {
        if (x == null) {
            return false;
        }
        x = x.trim();
        if(x.length() ==4 && x.toLowerCase().equals("null")){
        	return false;
        }

        return (x.length() > 0);

    }

    /**
     * Can be used to run isSet on nested objects and
     * lets you voliate the Law of Demeter with impunity, e.g.
     * UtilMethods.isSet(contentlet.getContentType().fieldMap().get("fieldVar"))
     * Created to appease the sonarqube cyclic complexity gods.
     * @param supplier
     * @return
     */
    public static final boolean isSet(final Supplier<?> supplier) {
        try {
            Object obj=supplier.get();

            return obj instanceof String ? isSet((String)obj) : isSet(obj);
        }
        catch(NullPointerException e) {
            return false;
        }
    }
    public static final boolean isEmpty(final Supplier<?> supplier) {
        return !isSet(supplier);

    }


    public static boolean isNotSet(final char[] chars){
       return !isSet(chars);
    }

    /**
     * if you're telling your self what a dumb thing this is.. We could have used Strings instead.
     * Well that's precisely what we intent to avoid.
     * Strings are immutable and even if you null em their reference could stick around long enough to reveal their value in case of a Thread-dump attack.
     * That makes char array the data type of choice to handle secrets.
     * @param chars
     * @return
     */
    public static boolean isSet(final char[] chars){
       if(null == chars){
          return false;
       }
        final boolean isNull = chars.length == 4 &&
                Character.toLowerCase(chars[0]) == 'n' &&
                Character.toLowerCase(chars[1]) == 'u' &&
                Character.toLowerCase(chars[2]) == 'l' &&
                Character.toLowerCase(chars[3]) == 'l';
       if(isNull){
           return false;
       }
       return (chars.length > 0);
    }

    /**
     * If argument instance is set, returns it otherwise will invoke the supplier to get the default value
     * @param instance
     * @param supplier
     * @param <T>
     * @return T
     */
    public static <T> T get(final T instance, final Supplier<T> supplier) {

        return isSet(instance)? instance : supplier.get();
    }

    public static final boolean isSet(java.util.Date x) {
        return ((x != null) && (x.getTime() > 0));
    }

    public static final boolean isSet(Float x) {
        return (x != null);
    }

    /**
     * Returns a copy of a date, for a value that is put in a Velocity context but belongs to a task or a content
     * item, such as a workflow context's {@code $modDate}. Velocity that runs with nothing editable, such as a field's
     * value, can call {@code setTime} on a date it is handed, so the context must not hold the object's own date.
     *
     * @param date the date, may be {@code null}
     * @return a copy of the date, or {@code null}
     */
    public static Date detached(final Date date) {
        return date == null ? null : (Date) date.clone();
    }

    public static boolean isSet(Object x) {
        return (x != null);
    }

    public static boolean isNotSet(Object x) {
        return !isSet(x);
    }

    public static final boolean isSetCrumb(String x) {
        return (isSet(x) && !x.equals("index"));
    }

    public static final boolean isSetHTML(String x) {
        if (x == null) {
            return false;
        }

        x = x.toLowerCase();
        x = x.replaceAll("null", "");
        x = x.replaceAll("<[^>]*>", "");
        x = x.replace('\0', ' ');
        Logger.debug(UtilMethods.class, "X:" + x + ":X");

        return (x.trim().length() > 1);
    }

    /**
     * Determines if a collection of objects is different from {@code null} and is not empty.
     * 
     * @param collection - The {@link Collection} to check.
     * @return If the collection is not null and is not empty, returns {@code true}. Otherwise,
     *         returns {@code false}.
     */
    public static final boolean isSet(final Collection<?> collection) {
        return null != collection && !collection.isEmpty();
    }

    /**
     * Determines if a map of objects is different from {@code null} and is not empty.
     *
     * @param map - The {@link Collection} to check.
     * @return If the collection is not null and is not empty, returns {@code true}. Otherwise,
     *         returns {@code false}.
     */
    public static final boolean isSet(final Map<?,?> map) {
        return null != map && !map.isEmpty();
    }

    /**
     * Determines if an array of objects is different from {@code null} and is not empty.
     *
     * @param array - The {@link Object} array to check.
     * @return If the collection is not null and is not empty, returns {@code true}. Otherwise,
     *         returns {@code false}.
     */
    public static final boolean isSet(final Object[] array) {
        return null != array && array.length > 0;
    }

    public static final boolean isValidEmail(String email) {
        if (email == null) {
            return false;
        }

        return java.util.regex.Pattern.matches("^[\\w-\\.]{1,}\\@([\\da-zA-Z-]{1,}\\.){1,}[\\da-zA-Z-]{2,4}$", email);
    }

    public static final boolean isValidURL(String url) {
        if (url == null) {
            return false;
        }

        return java.util.regex.Pattern
                .matches(
                        "((http|ftp|https):\\/\\/w{3}[\\d]*.|(http|ftp|https):\\/\\/|w{3}[\\d]*.)([\\w\\d\\._\\-#\\(\\)\\[\\]\\\\,;:]+@[\\w\\d\\._\\-#\\(\\)\\[\\]\\\\,;:])?([a-z0-9]+.)*[a-z\\-0-9]+.([a-z]{2,3})?[a-z]{2,6}(:[0-9]+)?(\\/[\\/a-z0-9\\._\\-,]+)*[a-z0-9\\-_\\.\\s\\%]+(\\?[a-z0-9=%&\\.\\-,#]+)?",
                        url);
    }

    public static boolean isValidStrictURL(String urlString) {
        try {
            URI uri = new URI(urlString);
            return uri.getScheme() != null && uri.getHost() != null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    public static String fileName(URI uri) {
        if (uri == null) {
            return null;
        }

        try {
            return Paths.get(uri).getFileName().toString();
        } catch (Exception e) {
            // Fallback to manual extraction
            String path = uri.getPath();
            return path != null ? path.substring(path.lastIndexOf('/') + 1) : null;
        }
    }


    /**
     * Validates if a string follows dotCMS internal path notation: /folder/asset or /asset
     * Rules:
     * - Must start with /
     * - Can have multiple folder levels separated by /
     * - No empty segments (no //)
     * - No trailing / unless it's root
     * - Valid characters for folder/asset names
     */
    public static boolean isValidDotCMSPath(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }

        // Must start with /
        if (!path.startsWith("/")) {
            return false;
        }

        // Root path is valid
        if (path.equals("/")) {
            return true;
        }

        // Cannot end with / (except root)
        if (path.endsWith("/")) {
            return false;
        }

        // Cannot contain // (double slashes)
        if (path.contains("//")) {
            return false;
        }

        // Split and validate each segment
        String[] segments = path.split("/");

        // First segment is always empty (because of leading /)
        for (int i = 1; i < segments.length; i++) {
            String segment = segments[i];

            // No empty segments
            if (segment.isEmpty()) {
                return false;
            }

            // Validate segment characters (adjust regex as needed for dotCMS rules)
            if (!isValidPathSegment(segment)) {
                return false;
            }
        }

        return true;
    }

    /**
     * Validates individual path segment (folder or asset name)
     * Adjust this regex based on dotCMS naming rules
     */
    private static boolean isValidPathSegment(String segment) {
        // Basic validation - adjust based on dotCMS requirements
        // This allows alphanumeric, dots, dashes, underscores
        return segment.matches("^[a-zA-Z0-9._-]+$");
    }

    public static final boolean isValidEmail(Object email) {
        if (email == null) {
            return false;
        }

        return isValidEmail((String) email);
    }


    public static final String dateToDayViewDate(java.util.Date x) {
        if (x == null) {
            return "";
        }

        return DATE_TO_DAY_VIEW_DATE.format(x);
    }

    public static final String dateToHTMLDateTimeRange(java.util.Date x, java.util.Date y, TimeZone tz) {
        String i = dateToHTMLDate(x, tz);
        String j = dateToHTMLDate(y, tz);
        String k = dateToHTMLTime(x, tz);
        String l = dateToHTMLTime(y, tz);

        if (i.equals(j) && k.equals(l)) {
            return i + " &nbsp; " + k;
        } else if (i.equals(j)) {
            return i + " &nbsp; " + k + "-" + l;
        } else {
            return i + " - " + j;
        }
    }

    public static final String dateToHTMLDate(java.util.Date x) {
        if (x == null) {
            return "";
        }

        DATE_TO_HTML_DATE.setTimeZone(APILocator.systemTimeZone());
        return DATE_TO_HTML_DATE.format(x);
    }

    public static final String dateToHTMLDate(java.util.Date x, String format) {
        if (x == null) {
            return "";
        }
        java.text.SimpleDateFormat mySimpleFormat = new java.text.SimpleDateFormat(format);
        return mySimpleFormat.format(x);
    }

    public static final String dateToHTMLDate(java.util.Date x, TimeZone tz) {
        if (x == null) {
            return "";
        }
        java.text.SimpleDateFormat formatter = new java.text.SimpleDateFormat("M/d/yyyy");
        formatter.setTimeZone(tz);
        return formatter.format(x);
    }

    public static final String dateToHTMLDateRange(java.util.Date x, java.util.Date y) {
        String i = dateToHTMLDate(x);
        String j = dateToHTMLDate(y);

        if (i.equals(j)) {
            return i;
        } else {
            return i + " - " + j;
        }
    }

    public static final String dateToHTMLDateRange(java.util.Date x, java.util.Date y, TimeZone tz) {
        String i = dateToHTMLDate(x, tz);
        String j = dateToHTMLDate(y, tz);

        if (i.equals(j)) {
            return i;
        } else {
            return i + " - " + j;
        }
    }

    public static final String dateToHTMLDateTimeRange(java.util.Date x, java.util.Date y) {
        String i = dateToHTMLDate(x);
        String j = dateToHTMLDate(y);
        String k = dateToHTMLTime(x);
        String l = dateToHTMLTime(y);

        if (i.equals(j) && k.equals(l)) {
            return i + " &nbsp; " + k;
        } else if (i.equals(j)) {
            return i + " &nbsp; " + k + "-" + l;
        } else {
            return i + " - " + j;
        }
    }

    public static final String dateToHTMLTime(java.util.Date x) {
        if (x == null) {
            return "";
        }
        DATE_TO_HTML_TIME.setTimeZone(APILocator.systemTimeZone());
        return DATE_TO_HTML_TIME.format(x);
    }

    public static final String dateToHTMLTime(java.util.Date x, TimeZone tz) {
        if (x == null) {
            return "";
        }

        java.text.SimpleDateFormat formatter = new java.text.SimpleDateFormat("h:mm a");
        formatter.setTimeZone(tz);
        return formatter.format(x);
    }

    public static final int dateToIntTime(java.util.Date x) {
        return Integer.parseInt(DATE_TO_INT_TIME.format(x));
    }

    public static final String dateToJDBC(java.util.Date x) {
        return DATE_TO_JDBC.format(x);
    }

    public static final String dateToShortJDBC(java.util.Date x) {
        return DATE_TO_SHORT_JDBC.format(x);
    }

    public static final String dateToShortJDBCForQuery(java.util.Date x) {
    	if (DbConnectionFactory.isOracle()) {
    		return "TO_DATE('" + DATE_TO_SHORT_JDBC.format(x) + "','YYYY-MM-DD')";
    	} else {
    		return "'" + DATE_TO_SHORT_JDBC.format(x) + "'";
    	}
    }

    public static final String dateToJSTime(java.util.Date x) {
        return DATE_TO_JS_TIME.format(x);
    }

    public static final String dateToPrettyHTMLDate(java.util.Date x) {
        if (x == null) {
            return "";
        }

        return DATE_TO_PRETTY_HTML_DATE.format(x);
    }

    /**
     * Takes a date and return a string with the date formatted as DD/MM/YYYY
     *
     * @param x
     *            Date to format
     * @return
     */
    public static final String dateToGoogleDate(java.util.Date x) {
        if (x == null) {
            return "";
        }
        return GOOGLE_DATETIME_TO_HTML.format(x);
    }

    public static final String dateToPrettyHTMLDate(java.util.Date x, TimeZone tz) {
        if (x == null) {
            return "";
        }
        java.text.SimpleDateFormat formatter = new java.text.SimpleDateFormat("EEE, MMMM d yyyy");
        formatter.setTimeZone(tz);
        return formatter.format(x);
    }

    public static final String dateToYear(java.util.Date x) {
        return DATE_TO_YEAR.format(x);
    }

    public static final String dollarFormat(float f) {
        if (f == 0) {
            return "0.00";
        }

        java.text.DecimalFormat cf = new java.text.DecimalFormat("########.00");

        return cf.format(f);
    }

    public static final String formatter(String original, String from, String to) {
        return replace(original, from, to);
    }

    public static final StringBuffer formatterStringBuffer(StringBuffer original, String from, String to) {
        return replaceStringBuffer(original, from, to);
    }

    public static final StringBuffer replaceStringBuffer(StringBuffer original, String from, String to) {
        StringBuffer finished = new StringBuffer();

        if (original == null) {
            return finished;
        }

        // This method takes a string and replaces the line feed with an
        // html line feed
        int start = 0;
        int index = original.indexOf(from);

        while (index != -1) {
            finished.append(original.substring(start, index));
            finished.append(to);
            start = index + from.length();
            index = original.indexOf(from, start);
        }

        finished.append(original.substring(start));

        return finished;
    }

    public static final java.util.Date htmlDateTimeToDate(String d) {
        java.util.Date rDate = null;
        java.text.ParsePosition pos = new java.text.ParsePosition(0);
        TimeZone tz = APILocator.systemTimeZone();
        HTML_DATETIME_TO_DATE.setTimeZone(tz);
        rDate = HTML_DATETIME_TO_DATE.parse(d, pos);

        if (rDate == null) {
        	HTML_DATETIME24_TO_DATE.setTimeZone(tz);
            rDate = HTML_DATETIME24_TO_DATE.parse(d, pos);
        }

        if (rDate == null) {
        	HTML_DB_TO_DATE.setTimeZone(tz);
            rDate = HTML_DB_TO_DATE.parse(d, pos);
        }

        if (rDate == null) {
        	HTML_DB_TO_DATE2.setTimeZone(tz);
            rDate = HTML_DB_TO_DATE2.parse(d, pos);	// Try to parse a db date without millisecond component
        }

        if (rDate == null) {
            rDate = new java.util.Date();
        }

        return rDate;
    }

    public static final String htmlLineBreak(String original) {
        // This method takes a string and replaces the line feed with an
        // html line feed
        if (original == null) {
            return "";
        }

        return original.replaceAll("\r", "").replaceAll("\n\n", "<br/>&nbsp;<br/>").replaceAll("\n", "<br/>");
    }

    public static final java.util.Date htmlToDate(String d) {
        java.util.Date rDate = null;
        java.text.ParsePosition pos = new java.text.ParsePosition(0);
        DATE_TO_HTML_DATE.setLenient(true);
        rDate = (java.util.Date) DATE_TO_HTML_DATE.parse(d, pos);

        return rDate;
    }

    /**
     * Take a string and converts it to Date using the google mini search format
     *
     * @param d
     *            string date to converts
     * @return
     */
    public static final java.util.Date googleDateToDate(String d) {
        java.util.Date rDate = null;
        java.text.ParsePosition pos = new java.text.ParsePosition(0);
        GOOGLE_DATETIME_TO_DATE.setLenient(true);
        rDate = (java.util.Date) GOOGLE_DATETIME_TO_DATE.parse(d, pos);
        return rDate;
    }
    
    /**
     * Formats date text from short format (MM/dd/yyyy) to Lucene format
     * @param d date text on short format
     * @return date text on Lucene format
     * @deprecated When a query contains a date with format MM/dd/yyyy, it is not necessary to format dates,
     * Lucene accepts this format as well
     */
    public static final String shortDateToLuceneDate(String d) {
        java.util.Date rDate = null;
        java.text.ParsePosition pos = new java.text.ParsePosition(0);
        // parse short date
        java.text.SimpleDateFormat formatter = new java.text.SimpleDateFormat("MM/dd/yyyy");
        formatter.setLenient(true);
        rDate = (java.util.Date) formatter.parse(d, pos);
        // using lucene date
        return DATE_TO_LUCENE_DATE.format(rDate);
    }

    public static final java.util.Date htmlToDate(java.util.Date rDate) {
        return rDate;
    }

    public static final java.util.Date jdbcToDate(String d) {
        java.util.Date rDate = null;
        if (!isSet(d)) {
            return rDate;
        }
        java.text.ParsePosition pos = new java.text.ParsePosition(0);
        rDate = JDBC_TO_DATE.parse(d, pos);

        if (rDate == null) {
            rDate = new java.util.Date();
        }

        return rDate;
    }

    /*
     * Expecting a string like yyyy-MM-dd hh:mm:ss
     *
     */
    public static String jdbcDateToHtml(String jdbcdate) {
        if (!isSet(jdbcdate)) {
            return "";
        }

        if (jdbcdate.indexOf("/") > 0) {
            return jdbcdate;
        }

        StringBuffer out = new StringBuffer("");

        if ((jdbcdate.indexOf("-") > 0) && (jdbcdate.lastIndexOf("-") > jdbcdate.indexOf("-"))) {
            // dirty but let's make suer we have 2 dashes
            String[] parts = jdbcdate.split("-");
            String day = parts[2];

            if (day.indexOf(" ") > 0) {
                day = day.substring(0, day.indexOf(" "));
            }

            out.append(parts[1]);
            out.append("/");
            out.append(day);
            out.append("/");
            out.append(parts[0]);
        }

        return out.toString();
    }

    public static final String obfuscateEmail(String email) {
        // This method takes a string and replaces the line feed with an
        // html line feed
        if (email == null) {
            return "";
        }

        StringTokenizer st = new StringTokenizer(email, "@");

        if (st.countTokens() < 2) {
            return "";
        }

        StringBuffer sb = new StringBuffer();
        sb.append("<script>document.write('" + st.nextToken() + "');");
        sb.append("document.write('@');");
        sb.append("document.write('" + st.nextToken() + "');</script>");

        return sb.toString();
    }

    /**
     * Use
     * @deprecated Use obfuscateEmail and create the <a> in your html
     * @param email
     * @return
     */
    public static final String obfuscateEmailHref(String email) {
        // This method takes a string and replaces the line feed with an
        // html line feed
        if (email == null) {
            return "";
        }

        StringTokenizer st = new StringTokenizer(email, "@");

        if (st.countTokens() < 2) {
            return "";
        }

        StringBuffer sb = new StringBuffer();
        sb.append("<script>document.write('<a href=\"mailto:" + st.nextToken() + "');");
        sb.append("document.write('@');");
        sb.append("document.write('" + st.nextToken() + "\">');</script>");

        return sb.toString();
    }

    public static final String obfuscateEmailHrefClass(String email, String className) {
        // This method takes a string and replaces the line feed with an
        // html line feed
        if (email == null) {
            return "";
        }

        StringTokenizer st = new StringTokenizer(email, "@");

        if (st.countTokens() < 2) {
            return "";
        }

        StringBuffer sb = new StringBuffer();
        sb.append("<script>document.write('<a href=\"mailto:" + st.nextToken() + "');");
        sb.append("document.write('@');");
        sb.append("document.write('" + st.nextToken() + "\" class=\"" + className + "\">');</script>");

        return sb.toString();
    }

    public static String prettyString(String text) {
        if (text == null)
            return "";
        return text;
    }


    public static String prettyMemory(long memory) {
        return prettyByteify(memory);
    }






    public static String prettyString(String text, String alternateText) {
        if (text == null)
            return alternateText;
        return text;
    }

    public static String prettyShortenString(String text, int maxLength) {
        if (text == null) {
            return "";

        }
        StringBuffer sb = new StringBuffer();
        StringTokenizer st = new StringTokenizer(text, " ,-\n&()=;_", true);

        while (st.hasMoreTokens()) {
            String token = st.nextToken();

            if ((sb.length() + token.length()) > maxLength) {
                sb.append("...");

                break;
            }

            sb.append(token);
        }

        return sb.toString();
    }

    public static final String replace(String original, String from, String to) {
        if (original == null) {
            return "";
        }

        // This method takes a string and replaces the line feed with an
        // html line feed
        StringBuffer finished = new StringBuffer();
        int start = 0;
        int index = original.indexOf(from);

        while (index != -1) {
            finished.append(original.substring(start, index));
            finished.append(to);
            start = index + from.length();
            index = original.indexOf(from, start);
        }

        finished.append(original.substring(start));

        return finished.toString();
    }

    public static final String shortenString(String s, int l) {
        s = webifyString(s);

        return (s.length() < l) ? s : (s.substring(0, l) + "...");
    }

    public static final boolean similarStrings(String a, String b) {
        if (a == null) {
            a = "";
        }

        if (b == null) {
            b = "";
        }

        a = ((a.length() < 15) ? a : a.substring(0, 15)).replaceAll("\\W", "");
        b = ((b.length() < 15) ? b : b.substring(0, 15)).replaceAll("\\W", "");

        return a.equals(b);
    }

    public static final String webifyString(String x) {
        if ((x == null) || x.trim().equals("") || x.trim().equals("null")) {
            return "";
        } else {
            x = x.replaceAll("\"", "&quot;");
        }

        return x.trim();
    }

    public static final String xmlifyString(String x) {
        if ((x == null) || x.trim().equals("") || x.trim().equals("null")) {
            return "";
        } else {
            x = x.replaceAll("&", "and");
            x = x.replaceAll("<", "");
            x = x.replaceAll(">", "");
            x = x.replaceAll("\"", "");
            x = x.replaceAll("'", "");
        }

        return x.trim();
    }

    public static final String wrapLines(String original, int wrap) {
        // This method takes a string and replaces the line feed with an
        // html line feed
        if (original == null) {
            return "";
        }

        StringBuffer sb = new StringBuffer();
        String[] words = original.split(" ");
        int charCount = 0;

        for (int i = 0; i < words.length; i++) {
            if (words[i].indexOf("\r\n\r\n") > -1) {
                sb.append("<BR>&nbsp;<BR>");
            }

            sb.append(words[i] + " ");
            charCount = charCount + words[i].length() + 1;

            if (charCount > wrap) {
                sb.append("<BR>");
                charCount = 0;
            }
        }

        return sb.toString();
    }

    /**
     * This method returns the extension of the file 
     * */
    public static String getFileExtension(String fileName) {
    	String result = "";
        try {
            if (fileName.lastIndexOf(StringPool.PERIOD) != -1) {
                return fileName.substring(fileName.lastIndexOf(StringPool.PERIOD) + 1).toLowerCase();
            } else {
                return result;
            }
        } catch (Exception e) {
            return "ukn";
        }
    }
    /**
     * This method returns the extension of the file ignoring the case of the extension
     * */
    public static String getFileExtensionIgnoreCase(String fileName){
        String result = "";
        try {
            if (fileName.lastIndexOf(StringPool.PERIOD) != -1) {
                return fileName.substring(fileName.lastIndexOf(StringPool.PERIOD) + 1);
            } else {
                return result;
            }
        } catch (Exception e) {
            return "ukn";
        }
    }

    public static String getFileName(String x) {
        try {
            if (x.lastIndexOf("/") > -1 || x.lastIndexOf("\\") > -1) {
                int idx = (x.lastIndexOf("/") > x.lastIndexOf("\\") ? x.lastIndexOf("/") : x.lastIndexOf("\\")) + 1;
                x = x.substring(idx, x.length());
            }
            if (x.lastIndexOf(".") != -1) {
                int begin = 0;
                if (x.lastIndexOf("/") != -1) {
                    begin = x.lastIndexOf("/") + 1;
                }
                return x.substring(begin, x.lastIndexOf("."));
            } else {
                return x;
            }
        } catch (Exception e) {
            return "";
        }
    }

    public static java.util.List getTimeList(int start, int duration) {
        java.util.Calendar cal = new java.util.GregorianCalendar();
        List<String> out = new ArrayList<>();
        cal.set(java.util.Calendar.HOUR, start);
        cal.set(java.util.Calendar.MINUTE, 0);

        if (start >= 12) {
            cal.set(java.util.Calendar.AM_PM, java.util.Calendar.PM);
        } else {
            cal.set(java.util.Calendar.AM_PM, java.util.Calendar.AM);
        }

        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("hh:mm a");

        for (int i = 0; i < ((duration * 4) + 1); i++) {
            out.add(format.format(cal.getTime()));
            cal.add(java.util.Calendar.MINUTE, 15);
        }

        return out;
    }

    public static StringBuffer getURL(String URI) throws java.net.ConnectException{
        StringBuffer html = new StringBuffer();
        html.append("");

        try {
			 final java.net.URL pointer = new java.net.URL(URI);

			 // Security: $UtilMethods.getURL is reachable from the Velocity template context by any
			 // design-layer (template/container) user. Restrict to http(s) so it cannot read local
			 // files (file:, jar:, …), and refuse non-routable targets so it cannot SSRF to
			 // loopback / link-local (cloud metadata) / private hosts. See dotCMS/private-issues#668.
			 final String scheme = pointer.getProtocol() == null ? "" : pointer.getProtocol().toLowerCase();
			 if (!"http".equals(scheme) && !"https".equals(scheme)) {
				 SecurityLogger.logInfo(UtilMethods.class,
						 "Blocked getURL: disallowed scheme '" + scheme + "' for " + URI);
				 return html;
			 }
			 // Reject if ANY resolved address is non-routable — checking every A/AAAA record (not
			 // just the first) closes the multi-record bypass. isNonRoutable covers what
			 // CircuitBreakerUrl's IPUtils default blacklist misses: all of 127/8 loopback, 0.0.0.0,
			 // the whole 169.254/16 link-local range (incl. the ECS creds endpoint 169.254.170.2),
			 // IPv6 (::1, fe80::/10, fd00::/7 ULA), and IPv4 CGNAT 100.64/10. See private-issues#668.
			 try {
				 for (final InetAddress target : InetAddress.getAllByName(pointer.getHost())) {
					 if (isNonRoutable(target)) {
						 SecurityLogger.logInfo(UtilMethods.class,
								 "Blocked getURL: internal/non-routable host '" + pointer.getHost() + "' for " + URI);
						 return html;
					 }
				 }
			 } catch (java.net.UnknownHostException uhe) {
				 return html;
			 }

			 // Reuse the shared, hardened HTTP client ($import uses the same path): circuit breaker,
			 // timeout, IPUtils private-subnet gate, and redirects disabled so a 3xx cannot bounce to
			 // an internal host after the check above.
			 final String body = com.dotcms.http.CircuitBreakerUrl.builder()
					 .setUrl(URI)
					 .setTimeout(Config.getIntProperty("URL_CONNECTION_TIMEOUT", 10000))
					 .setAllowRedirects(false)
					 .build()
					 .doString();
			 if (UtilMethods.isSet(body)) {
				 html.append(body);
			 }
		 } catch (Exception e) {
			 Logger.debug(UtilMethods.class, e, () -> "Browser class failed to get page: " + URI + " - " + e);
			 Logger.warn(UtilMethods.class, "Browser class failed to get page: " + URI + " - " + e);
		 }

        return html;
    }

    /**
     * SSRF guard for user-supplied URLs: an address is non-routable (must never be reachable
     * via getURL) if it is loopback / any-local / link-local / site-local / multicast per the
     * JDK predicates, or — cases those predicates miss — an IPv6 unique-local address
     * (fd00::/7) or an IPv4 carrier-grade-NAT address (100.64.0.0/10, RFC 6598).
     */
    private static boolean isNonRoutable(final InetAddress addr) {
        if (addr.isLoopbackAddress() || addr.isAnyLocalAddress() || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress() || addr.isMulticastAddress()) {
            return true;
        }
        final byte[] b = addr.getAddress();
        if (b.length == 16 && (b[0] & 0xFE) == 0xFC) {
            return true; // IPv6 unique-local fc00::/7 (fd00::/8)
        }
        return b.length == 4 && (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 0x40; // IPv4 CGNAT 100.64/10
    }

    public static String capitalize(String s) {
        if (s == null) {
            return "";
        }

        if (s.indexOf(".") > -1) {
            s = s.substring(0, s.lastIndexOf("."));
        }

        char[] chars = s.toLowerCase().toCharArray();

        boolean capitalNext = true;

        for (int i = 0; i < chars.length; i++) {
            char x = chars[i];

            if (capitalNext) {
                x = Character.toUpperCase(chars[i]);
                capitalNext = false;
            }

            if (!Character.isLetterOrDigit(x)) {
                x = ' ';
                capitalNext = true;
            }

            chars[i] = x;
        }

        return new String(chars);
    }

    public static String capitalize(Object s) {
        try {
            return capitalize(s.toString());
        } catch (Exception e) {
            return "";
        }
    }

    public static String csvifyString(String x) {
        return webifyString(x).replace(',', ' ');
    }

    public static String htmlifyString(String x) {
        return webifyString(x).replaceAll("<", "&lt;").replaceAll(">", "&gt;");
    }

    /**
     * This method will take a url and make sure it has the protocol (http://)
     * portion set. Pass it www.dotcms.org and it will return
     * http://www.dotcms.org. Pass it http://www.dotcms.org and it will return
     * http://www.dotcms.org
     *
     * @param x
     *            The string to check to make sure it starts with http
     * @return The string with http:// prepended if needed
     */
    public static String httpifyString(String x) {
        if (x == null) {
            return null;
        }

        String testString = x.trim().toLowerCase();

        if (testString.startsWith("http://") || testString.startsWith("https://") || testString.startsWith("mailto:")
                || testString.startsWith("ftp://")) {
            return x;
        } else {
            return ("http://" + x);
        }
    }

    public static String javaScriptify(String x) {
        if (x == null) {
            return "";
        } else {
            x = x.replaceAll("'", "\\\\'" ).replaceAll("\r", "\\\\r").replaceAll("\n", "\\\\n").replaceAll("\"", "\\\\\"");
            return x;
        }
    }


    public static String javaScriptifyVariable(String x) {
        if (x == null) {
            return "";
        } else {
            x = x.replaceAll("[^A-Za-z0-9_]", "");
            return x;
        }
    }

    public static String truncatify(String x) {
    	if(!isSet(x)){
    		return "";
    	}
        if (x.length() > 15) {
            java.util.StringTokenizer st2 = new java.util.StringTokenizer(x, "_- ;,.", true);
            StringBuffer buffer = new StringBuffer();

            while (st2.hasMoreTokens()) {
                buffer.append(st2.nextToken());

                if (buffer.length() > 15) {
                    if (st2.hasMoreTokens()) {
                        buffer.append("...");
                    }

                    break;
                }
            }

            return buffer.toString();
        } else {
            return x;
        }
    }

    public static String truncatify(String x, int len) {
    	if(!isSet(x)){
    		return "";
    	}
        if (x.length() > len) {
            java.util.StringTokenizer st2 = new java.util.StringTokenizer(x, "_- ;,.", true);
            StringBuffer buffer = new StringBuffer();

            while (st2.hasMoreTokens()) {
                buffer.append(st2.nextToken());

                if (buffer.length() > len) {
                    if (st2.hasMoreTokens()) {
                        buffer.append("...");
                    }

                    break;
                }
            }

            return buffer.toString();
        } else {
            return x;
        }
    }

    public static String prettyByteify(long memory) {
    	Double x = Double.valueOf(memory);
    	NumberFormat nf = new DecimalFormat("#.0");
        String myBytes = null;
        if (x > (1024 * 1024 * 1024)) {
        	myBytes = nf.format(((x / (1024 * 1024 * 1024)) )) + " G";
        }
        else if (x > (1024 * 1024)) {
            myBytes = nf.format(((x / (1024 * 1024)) )) + " M";
        } else if (x > 1024) {
            myBytes = nf.format(((x / (1024)) )) + " K";
        } else if (x > 1) {
            myBytes =nf.format( x ) + " B";
        }
        else  {
            myBytes ="0 b";
        }
        return myBytes;
    }



    private static final String FILE_SYSTEM_PATH_DISALLOWED_CHARS = "\\!:;&?$*\"[]=|,%<>~";

    /**
     * Validates a path or file name relative to the web application root.
     *
     * @param path The path to validate.
     *
     * @return The same path, or {@code null} if it is not set, has a parent-directory segment
     * ({@code ..}) or a {@code WEB-INF} or {@code META-INF} segment, or contains any of
     * {@code \ ! : ; & ? $ * " [ ] = | , % < > ~} or control characters.
     */
    public static String cleanFileSystemPathURI(final String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        for (final String segment : path.split("/")) {
            if (isProtectedPathSegment(segment)) {
                return null;
            }
        }
        for (int i = 0; i < path.length(); i++) {
            final char character = path.charAt(i);
            if (Character.isISOControl(character) || FILE_SYSTEM_PATH_DISALLOWED_CHARS.indexOf(character) != -1) {
                return null;
            }
        }
        return path;
    }



    /**
     * Tells whether one segment of a path is a parent-directory reference or names the
     * {@code WEB-INF} or {@code META-INF} folder. Trailing dots and spaces are ignored, as some
     * file systems drop them, and the comparison ignores case.
     *
     * @param segment a single path segment, without separators
     *
     * @return {@code true} if the segment must not be used in a path
     */
    private static boolean isProtectedPathSegment(final String segment) {
        if ("..".equals(segment)) {
            return true;
        }
        final String name = segment.replaceAll("[. ]+$", "").toUpperCase(Locale.ROOT);
        return "WEB-INF".equals(name) || "META-INF".equals(name);
    }

    public static String validateFileName(String fileName) throws IllegalArgumentException{

        if (!isSet(fileName) || REGEX_FILENAME_INVALID_CHARS.matcher(fileName).find()) {

        	throw new IllegalArgumentException("Invalid Filename passed in: " + fileName);

        } else {
            return fileName;
        }

    }

    public static String getValidFileName(String fileName) throws IllegalArgumentException{

        if (!isSet(fileName)) {

            throw new IllegalArgumentException("Invalid Filename passed in: " + fileName);

        } else {
            StringBuffer buffer = new StringBuffer();

            Matcher matcher = REGEX_FILENAME_INVALID_CHARS.matcher(fileName);
            while (matcher.find()) {
                String match = matcher.group(0);

                Stream<String> targetChars = match.chars().mapToObj(c -> String.format("0x%X", c));

                String replacement = String.join("_", targetChars.toArray(String[]::new));

                matcher.appendReplacement(buffer, replacement);
            }

            return matcher.appendTail(buffer).toString();
        }

    }

    public static String getPageChannel(String uri) {
        java.util.StringTokenizer st = new java.util.StringTokenizer(String.valueOf(uri), "/");
        String pageChannel = null;

        if (st.hasMoreTokens()) {
            pageChannel = st.nextToken();
        }

        return pageChannel;
    }

    public static String espaceForVelocity(String text) {
          if (isSet(text)) {
            text = replace(text, "\"", "${esc.q}");
            text = replace(text, "##", "${esc.h}${esc.h}");
            text = replace(text, "\\", "&#92;"); //this fixes issue 10529
            return text.trim();
        }


        return "";
    }

    public static String escapeHTMLCodeFromJSON(String json) {
        json = json.replace("&#58;",":")
                .replace("&#44;",",")
                .replace("&#36;","$");
        return json;
    }



    // Used by the code generated in the contentletmapservices
    public static String evaluateVelocity(String vtl, Context ctx) {
        try {
            StringWriter sw = new StringWriter();
            //Was put in to fix DOTCMS-995 but it caused DOTCMS-1210.
//            I actually think it should be fine passed the ctx which is a chained context here
            VelocityEngine ve = VelocityUtil.getEngine();
            boolean success = ve.evaluate(ctx, sw, "RenderTool.eval()", vtl);
            if (success)
                return sw.toString();
            else
                return null;
        } catch (Exception e) {
            Logger.debug(UtilMethods.class, e, () -> "Error evaluating velocity code: " + vtl);
            return "Syntax Error: " + UtilMethods.htmlLineBreak(e.getMessage());
        }
    }

    public static Context pushVelocityContext(Context ctx) {
//    	/Was put in to fix DOTCMS-995 but it caused DOTCMS-1210.
//      I actually think it should be fine passed the ctx which is a chained context here
    	return ctx;
    }
    public static Context popVelocityContext(VelocityContext vctx) {
    	return vctx.getChainedContext();
    }

    public static String escapeUnicodeCharsForHTML(String valueSt) {

        // inverted exclamation mark ���
        valueSt = valueSt.replaceAll("\u00A1", "&iexcl;");
        // cent sign ���
        valueSt = valueSt.replaceAll("\u00A2", "&cent;");
        // pound sign ���
        valueSt = valueSt.replaceAll("\u00A3", "&pound;");
        // currency sign ���
        valueSt = valueSt.replaceAll("\u00A4", "&curren;");
        // yen sign ���
        valueSt = valueSt.replaceAll("\u00A5", "&yen;");
        // broken bar ���
        valueSt = valueSt.replaceAll("\u00A6", "&brvbar;");
        // section sign ���
        valueSt = valueSt.replaceAll("\u00A7", "&sect;");
        // diaeresis ���
        valueSt = valueSt.replaceAll("\u00A8", "&uml;");
        // copyright sign ���
        valueSt = valueSt.replaceAll("\u00A9", "&copy;");
        // feminine ordinal indicator ���
        valueSt = valueSt.replaceAll("\u00AA", "&ordf;");
        // left-pointing double angle quotation mark ���
        valueSt = valueSt.replaceAll("\u00AB", "&laquo;");
        // not sign ���
        valueSt = valueSt.replaceAll("\u00AC", "&not;");
        // soft hyphen ���
        valueSt = valueSt.replaceAll("\u00AD", "&shy;");
        // registered sign ���
        valueSt = valueSt.replaceAll("\u00AE", "&reg;");
        // macron ���
        valueSt = valueSt.replaceAll("\u00AF", "&macr;");
        // degree sign ���
        valueSt = valueSt.replaceAll("\u00B0", "&deg;");
        // plus-minus sign ���
        valueSt = valueSt.replaceAll("\u00B1", "&plusmn;");
        // superscript two ���
        valueSt = valueSt.replaceAll("\u00B2", "&sup2;");
        // superscript three ���
        valueSt = valueSt.replaceAll("\u00B3", "&sup3;");
        // acute accent ���
        valueSt = valueSt.replaceAll("\u00B4", "&acute;");
        // micro sign ���
        valueSt = valueSt.replaceAll("\u00B5", "&micro;");
        // pilcrow sign ���
        valueSt = valueSt.replaceAll("\u00B6", "&para;");
        // middle dot ���
        valueSt = valueSt.replaceAll("\u00B7", "&middot;");
        // cedilla ���
        valueSt = valueSt.replaceAll("\u00B8", "&cedil;");
        // superscript one ���
        valueSt = valueSt.replaceAll("\u00B9", "&sup1;");
        // masculine ordinal indicator ���
        valueSt = valueSt.replaceAll("\u00BA", "&ordm;");
        // right-pointing double angle quotation mark ���
        valueSt = valueSt.replaceAll("\u00BB", "&raquo;");
        // vulgar fraction one quarter ���
        valueSt = valueSt.replaceAll("\u00BC", "&frac14;");
        // vulgar fraction one half ���
        valueSt = valueSt.replaceAll("\u00BD", "&frac12;");
        // vulgar fraction three quarters ���
        valueSt = valueSt.replaceAll("\u00BE", "&frac34;");
        // inverted question mark ���
        valueSt = valueSt.replaceAll("\u00BF", "&iquest;");
        // latin capital letter A with grave ���
        valueSt = valueSt.replaceAll("\u00C0", "&Agrave;");
        // latin capital letter A with acute ���
        valueSt = valueSt.replaceAll("\u00C1", "&Aacute;");
        // latin capital letter A with circumflex ���
        valueSt = valueSt.replaceAll("\u00C2", "&Acirc;");
        // latin capital letter A with tilde ���
        valueSt = valueSt.replaceAll("\u00C3", "&Atilde;");
        // latin capital letter A with diaeresis ���
        valueSt = valueSt.replaceAll("\u00C4", "&Auml;");
        // latin capital letter A with ring above ���
        valueSt = valueSt.replaceAll("\u00C5", "&Aring;");
        // latin capital letter AE ���
        valueSt = valueSt.replaceAll("\u00C6", "&AElig;");
        // latin capital letter C with cedilla ���
        valueSt = valueSt.replaceAll("\u00C7", "&Ccedil;");
        // latin capital letter E with grave ���
        valueSt = valueSt.replaceAll("\u00C8", "&Egrave;");
        // latin capital letter E with acute ���
        valueSt = valueSt.replaceAll("\u00C9", "&Eacute;");
        // latin capital letter E with circumflex ���
        valueSt = valueSt.replaceAll("\u00CA", "&Ecirc;");
        // latin capital letter E with diaeresis ���
        valueSt = valueSt.replaceAll("\u00CB", "&Euml;");
        // latin capital letter I with grave ���
        valueSt = valueSt.replaceAll("\u00CC", "&Igrave;");
        // latin capital letter I with acute ���
        valueSt = valueSt.replaceAll("\u00CD", "&Iacute;");
        // latin capital letter I with circumflex ���
        valueSt = valueSt.replaceAll("\u00CE", "&Icirc;");
        // latin capital letter I with diaeresis ���
        valueSt = valueSt.replaceAll("\u00CF", "&Iuml;");
        // latin capital letter ETH ���
        valueSt = valueSt.replaceAll("\u00D0", "&ETH;");
        // latin capital letter N with tilde ���
        valueSt = valueSt.replaceAll("\u00D1", "&Ntilde;");
        // latin capital letter O with grave ���
        valueSt = valueSt.replaceAll("\u00D2", "&Ograve;");
        // latin capital letter O with acute ���
        valueSt = valueSt.replaceAll("\u00D3", "&Oacute;");
        // latin capital letter O with circumflex ���
        valueSt = valueSt.replaceAll("\u00D4", "&Ocirc;");
        // latin capital letter O with tilde ���
        valueSt = valueSt.replaceAll("\u00D5", "&Otilde;");
        // latin capital letter O with diaeresis ���
        valueSt = valueSt.replaceAll("\u00D6", "&Ouml;");
        // multiplication sign ���
        valueSt = valueSt.replaceAll("\u00D7", "&times;");
        // latin capital letter O with stroke ���
        valueSt = valueSt.replaceAll("\u00D8", "&Oslash;");
        // latin capital letter U with grave ���
        valueSt = valueSt.replaceAll("\u00D9", "&Ugrave;");
        // latin capital letter U with acute ���
        valueSt = valueSt.replaceAll("\u00DA", "&Uacute;");
        // latin capital letter U with circumflex ���
        valueSt = valueSt.replaceAll("\u00DB", "&Ucirc;");
        // latin capital letter U with diaeresis ���
        valueSt = valueSt.replaceAll("\u00DC", "&Uuml;");
        // latin capital letter Y with acute ���
        valueSt = valueSt.replaceAll("\u00DD", "&Yacute;");
        // latin capital letter THORN ���
        valueSt = valueSt.replaceAll("\u00DE", "&THORN;");
        // latin small letter sharp s ���
        valueSt = valueSt.replaceAll("\u00DF", "&szlig;");
        // latin small letter a with grave ���
        valueSt = valueSt.replaceAll("\u00E0", "&agrave;");
        // latin small letter a with acute ���
        valueSt = valueSt.replaceAll("\u00E1", "&aacute;");
        // latin small letter a with circumflex ���
        valueSt = valueSt.replaceAll("\u00E2", "&acirc;");
        // latin small letter a with tilde ���
        valueSt = valueSt.replaceAll("\u00E3", "&atilde;");
        // latin small letter a with diaeresis ���
        valueSt = valueSt.replaceAll("\u00E4", "&auml;");
        // latin small letter a with ring above ���
        valueSt = valueSt.replaceAll("\u00E5", "&aring;");
        // latin small letter ae ���
        valueSt = valueSt.replaceAll("\u00E6", "&aelig;");
        // latin small letter c with cedilla ���
        valueSt = valueSt.replaceAll("\u00E7", "&ccedil;");
        // latin small letter e with grave ���
        valueSt = valueSt.replaceAll("\u00E8", "&egrave;");
        // latin small letter e with acute ���
        valueSt = valueSt.replaceAll("\u00E9", "&eacute;");
        // latin small letter e with circumflex ���
        valueSt = valueSt.replaceAll("\u00EA", "&ecirc;");
        // latin small letter e with diaeresis ���
        valueSt = valueSt.replaceAll("\u00EB", "&euml;");
        // latin small letter i with grave ���
        valueSt = valueSt.replaceAll("\u00EC", "&igrave;");
        // latin small letter i with acute ���
        valueSt = valueSt.replaceAll("\u00ED", "&iacute;");
        // latin small letter i with circumflex ���
        valueSt = valueSt.replaceAll("\u00EE", "&icirc;");
        // latin small letter i with diaeresis ���
        valueSt = valueSt.replaceAll("\u00EF", "&iuml;");
        // latin small letter eth ���
        valueSt = valueSt.replaceAll("\u00F0", "&eth;");
        // latin small letter n with tilde ���
        valueSt = valueSt.replaceAll("\u00F1", "&ntilde;");
        // latin small letter o with grave ���
        valueSt = valueSt.replaceAll("\u00F2", "&ograve;");
        // latin small letter o with acute ���
        valueSt = valueSt.replaceAll("\u00F3", "&oacute;");
        // latin small letter o with circumflex ���
        valueSt = valueSt.replaceAll("\u00F4", "&ocirc;");
        // latin small letter o with tilde ���
        valueSt = valueSt.replaceAll("\u00F5", "&otilde;");
        // latin small letter o with diaeresis ���
        valueSt = valueSt.replaceAll("\u00F6", "&ouml;");
        // division sign ���
        valueSt = valueSt.replaceAll("\u00F7", "&divide;");
        // latin small letter o with stroke, ���
        valueSt = valueSt.replaceAll("\u00F8", "&oslash;");
        // latin small letter u with grave ���
        valueSt = valueSt.replaceAll("\u00F9", "&ugrave;");
        // latin small letter u with acute ���
        valueSt = valueSt.replaceAll("\u00FA", "&uacute;");
        // latin small letter u with circumflex ���
        valueSt = valueSt.replaceAll("\u00FB", "&ucirc;");
        // latin small letter u with diaeresis ���
        valueSt = valueSt.replaceAll("\u00FC", "&uuml;");
        // latin small letter y with acute ���
        valueSt = valueSt.replaceAll("\u00FD", "&yacute;");
        // latin small letter thorn ���
        valueSt = valueSt.replaceAll("\u00FE", "&thorn;");
        // latin small letter y with diaeresis ���
        valueSt = valueSt.replaceAll("\u00FF", "&yuml;");

        // non standards but supported by IE and Mozilla

        // non-standard, use &sbquo; ���
        valueSt = valueSt.replaceAll("\u201A", "&sbquo;");
        // non-standard, use &fnof; ���
        valueSt = valueSt.replaceAll("\u0192", "&fnof;");
        // non-standard, use &bdquo; ���
        valueSt = valueSt.replaceAll("\u201E", "&dbquo;");
        // non-standard, use &hellip; ���
        valueSt = valueSt.replaceAll("\u2026", "&hellip;");
        // non-standard, use &dagger; ���
        valueSt = valueSt.replaceAll("\u2020", "&dagger;");
        // non-standard, use &Dagger ���
        valueSt = valueSt.replaceAll("\u2021", "&Dagger;");
        // non-standard, use &Scaron; ���
        valueSt = valueSt.replaceAll("\u0160", "&Scaron;");
        // non-standard, use &OElig; ���
        valueSt = valueSt.replaceAll("\u0152", "&OElig;");
        // unused ?
        valueSt = valueSt.replaceAll("\u008D", "");
        // non-standard ���
        valueSt = valueSt.replaceAll("\u008E", "");
        // unused ?
        valueSt = valueSt.replaceAll("\u008F", "");
        // unused ?
        valueSt = valueSt.replaceAll("\u0090", "");
        // non-standard, use &lsquo; ���
        valueSt = valueSt.replaceAll("\u2018", "&lsquo;");
        // non-standard, use &rsquo; ���
        valueSt = valueSt.replaceAll("\u2019", "&rsquo;");
        // non-standard, use &ldquo; ���
        valueSt = valueSt.replaceAll("\u201C", "&ldquo;");
        // non-standard, use &rdquo; ���
        valueSt = valueSt.replaceAll("\u201D", "&rdquo;");
        // non-standard, use &bull; ���
        valueSt = valueSt.replaceAll("\u2022", "&bull;");
        // non-standard, use &ndash; ���
        valueSt = valueSt.replaceAll("\u2013", "&ndash;");
        // non-standard, use &mdash; ���
        valueSt = valueSt.replaceAll("\u2014", "&mdash;");
        // non-standard, use &tilde; ���
        valueSt = valueSt.replaceAll("\u007E", "&tilde;");
        // non-standard, use &trade; ���
        valueSt = valueSt.replaceAll("\u2122", "&trade;");
        // non-standard, use &scaron; ���
        valueSt = valueSt.replaceAll("\u0161", "&scaron;");
        // non-standard, use &oelig; ���
        valueSt = valueSt.replaceAll("\u0153", "&oelig;");
        // unused ?
        valueSt = valueSt.replaceAll("\u009D", "");
        // unused ���
        valueSt = valueSt.replaceAll("\u009E", "");
        // non-standard, use &Yuml; ���
        valueSt = valueSt.replaceAll("\u0178", "&Yuml;");

        return valueSt;
    }

    public static String escapeHTMLSpecialChars(String valueSt) {
    	if(valueSt ==null){
    		return null;
    	}
        // Standard chars
    	valueSt = valueSt.replaceAll("&amp;", "_DOTCMS_AMP_");
		valueSt = valueSt.replaceAll("&", "&amp;");
		valueSt = valueSt.replaceAll("_DOTCMS_AMP_", "&amp;");

		valueSt = valueSt.replaceAll("&lt;", "_DOTCMS_LT_");
		valueSt = valueSt.replaceAll("<", "&lt;");
		valueSt = valueSt.replaceAll("_DOTCMS_LT_","&lt;");

		valueSt = valueSt.replaceAll("&gt;", "_DOTCMS_GT_");
		valueSt = valueSt.replaceAll(">", "&gt;");
		valueSt = valueSt.replaceAll("_DOTCMS_GT_","&gt;");

        // inverted exclamation mark
		if(valueSt.indexOf("\\u") > -1){
			valueSt = escapeUnicodeCharsForHTML(valueSt);
		}

        return valueSt;
    }

    public static String fixBreaks(String fixme) {
        if (isSet(fixme)) {
            fixme = replace(fixme, "${return}", "\n");
            return fixme;
        }
        return "";
    }

    /**
     * Escape quotation marks so they work in javascript fields
     */
    public static String escapeQuotes(String fixme) {
        String doubleQuote = "\"";

        String singleQuote = "'";
        String escapedSingleQuote = "\\'";

        if (fixme != null) {
            fixme = fixme.trim();

            try {
                // first replace double quotes with single quotes
                fixme = fixme.replaceAll(doubleQuote, doubleQuote);

                // now escape all the single quotes
                fixme = fixme.replaceAll(singleQuote, escapedSingleQuote);

                return fixme;
            } catch (Exception e) {
                Logger.error(UtilMethods.class, "Could not parse string [" + fixme + "] for escaping quotes: " + e.toString(), e);
                return "";
            }
        } else {
            return "";
        }
    }

    /**
     * Escape quotation marks so they work in javascript fields
     */
    public static String sqlify(String fixme) {
        String singleQuote = "'";
        String escapedSingleQuote = "''";

        if (fixme != null) {
            fixme = fixme.trim();

            try {
                // now escape all the single quotes
                fixme = fixme.replaceAll(singleQuote, escapedSingleQuote);

                return fixme;
            } catch (Exception e) {
                Logger.error(UtilMethods.class, "Could not parse string [" + fixme + "] for escaping single quotes: " + e.toString(), e);
                return "";
            }
        } else {
            return "";
        }
    }

    public static boolean inString(String haystack, String needle) {
        if ((haystack == null) || (needle == null)) {
            return false;
        }

        return haystack.startsWith(needle);
    }

    public static String dayify(String x) {
        StringBuffer sb = new StringBuffer();

        if (daysOfWeek == null) {
            daysOfWeek = new HashMap<>();
            daysOfWeek.put("M", "Monday");
            daysOfWeek.put("T", "Tuesday");
            daysOfWeek.put("W", "Wednesday");
            daysOfWeek.put("R", "Thursday");
            daysOfWeek.put("F", "Friday");
            daysOfWeek.put("S", "Saturday");
            daysOfWeek.put("&", "Sunday");
        }

        if (x.indexOf("ARR") > -1) {
            return "to be arranged";
        }

        char[] chrs = x.toCharArray();

        for (int i = 0; i < chrs.length; i++) {
            if (daysOfWeek.get(String.valueOf(chrs[i])) != null) {
                if (sb.length() > 0)
                    sb.append(", ");
                sb.append(daysOfWeek.get(String.valueOf(chrs[i])));
            }
        }

        return sb.toString();
    }

    static final String[] MONTH_NAME = { "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec" };

    public static String getShortMonthName(int month) {
        try {
            return MONTH_NAME[month];
        } catch (Exception e) {
            return "";
        }
    }

    public static String getShortMonthName(String month) {
        try {
            return MONTH_NAME[Integer.parseInt(month)];
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean isUrlLive(String url, Host host) throws Exception {
        return isUrlLive(url, host.getIdentifier());
    }

    public static boolean isUrlLive(String url, String hostId) throws Exception {
      
      Identifier id = APILocator.getIdentifierAPI().find(APILocator.getHostAPI().find(hostId, APILocator.systemUser(), true), url);
      Optional<ContentletVersionInfo> cinfo = APILocator.getVersionableAPI().getContentletVersionInfo( id.getId(), APILocator.getLanguageAPI().getDefaultLanguage().getId() );

      return (cinfo.isPresent() && cinfo.get().getLiveInode() !=null);
    }

    public static boolean isUrlPreview(String url, Host host) throws Exception {
      return isUrlPreview(url, host.getIdentifier());
    }

    public static boolean isUrlPreview(String url, String hostId) throws Exception {
      Identifier id = APILocator.getIdentifierAPI().find(APILocator.getHostAPI().find(hostId, APILocator.systemUser(), true), url);
      Optional<ContentletVersionInfo> cinfo = APILocator.getVersionableAPI().getContentletVersionInfo( id.getId(), APILocator.getLanguageAPI().getDefaultLanguage().getId() );
      return (cinfo.isPresent() && cinfo.get().getWorkingInode() !=null);
    }

    public static String stripUnicode(String x) {
        return (x == null) ? x : x.replaceAll("([^\000-\177������������������������������������������])", " ");

    }

    public static String obfuscateCreditCard(String ccnum) {
        return obfuscateString(ccnum,4);
    }

    public static String obfuscateString(String toOfuscate,int size) {
        if (toOfuscate != null && toOfuscate.length() > size)
        {
        	int ofuscateSize = toOfuscate.length() - size;
        	toOfuscate = toOfuscate.substring(ofuscateSize,toOfuscate.length());
        	StringBuffer sb = new StringBuffer();
        	for(int i = 0; i < ofuscateSize; i++)
        	{
        		sb.append("*");
        	}
        	toOfuscate = sb.toString() + toOfuscate;
            return toOfuscate;
        }
        return "";
    }

    /**
     * Special split function, to split csv files exported from access
     *
     * @param text
     *
     * @param delim
     *            The columns delimiter
     * @param textQualifier
     *            The text qualifier string
     * @return A list of list with the list of lines splitted on columns
     * @throws IOException
     */
    public static String[] specialSplit(String text, String delim, String textQualifier) throws IOException {

        ArrayList<String> tokens = new ArrayList<>();
        StringTokenizer tok = new StringTokenizer(text, delim, true);
        boolean delimFound = false;
        String lastToken = "";
        try {
            while (true) {
                String nt = tok.nextToken(delim);
                lastToken = nt;
                if (nt.equals(textQualifier)) {
                    delimFound = false;
                    continue;
                }
                if (nt.equals(",") && delimFound) {
                    tokens.add("");
                    continue;
                } else if (nt.equals(",")) {
                    delimFound = true;
                    continue;
                } else {
                    delimFound = false;
                }
                if (nt.trim().startsWith(textQualifier) && (!nt.trim().endsWith(textQualifier))) {
                    boolean endFound = false;
                    while (!endFound) {
                        try {
                            nt += tok.nextToken(textQualifier);
                            if (nt.trim().endsWith("\""))
                                endFound = true;
                        } catch (NoSuchElementException e) {

                        }
                    }
                }
                nt = nt.trim();
                if (nt.startsWith(textQualifier))
                    nt = nt.substring(textQualifier.length(), nt.length());
                if (nt.endsWith(textQualifier))
                    nt = nt.substring(0, nt.length() - textQualifier.length());
                nt = nt.trim();
                tokens.add(nt);
            }
        } catch (NoSuchElementException e) {
            if (lastToken.equals(delim))
                tokens.add("");
        }
        String[] values = (String[]) tokens.toArray(new String[0]);

        return values;
    }

    /**
     * Extracts the character set that has been configured by the
     * admin, for this installation of dotCMS
     * e.g. "text/html;charset=UTF-8" => "UTF-8"
     * @return the configured character set
     *
     * @author Dimitris Zavaliadis
     * @version 1.0
     */
    public static String getCharsetConfiguration() {
    	// CHARSET key in properties file specifies both content tableName and charset
    	String charsetWithContentType = Config.getStringProperty("CHARSET", "UTF-8");

    	if (isSet(charsetWithContentType)) {
    		// We are only interested in charset
    		if(charsetWithContentType.indexOf("charset") > 0) {
    			return charsetWithContentType.substring(
    	    			charsetWithContentType.indexOf("=") + 1).trim();
    		}
        }
    	// Default to UTF-8
    	return UTILMETHODS_DEFAULT_ENCODING;
    }

    public static final String dateToLongPrettyHTMLDate(java.util.Date x) {
        if (x == null) {
            return "";
        }
        return DATE_TO_LONG_PRETTY_HTML_DATE.format(x);
    }

    public static final boolean hasValue(String selectedValues, String value) {
        if (UtilMethods.isSet(selectedValues)) {
            String[] values = selectedValues.split(",");
            for (String val : values) {
                if (val.trim().equals(value))
                    return true;
            }
        }
        return false;
    }

    public static final String convertToNumbers(String st) {
        String result = "";
        for (int i = 0; i < st.length(); i++) {
            if (Character.isDigit(st.charAt(i)))
                result += st.charAt(i);
        }
        return result;
    }

    public static final String convertToFolderName(String st) {
        return st.replaceAll("\\/", "_");
    }

    public static String encodeURL(String url) {
        try {
            return URLEncoder.encode(url, getCharsetConfiguration());
        } catch (Exception e) {
        }
        return "";
    }

    public static String decodeURL(String url) {
        try {
            return URLDecoder.decode(url, getCharsetConfiguration());
        } catch (Exception e) {
        }
        return "";
    }

    /**
     * It is mainly suitable for converting i18n URIs which will be used in html anchors/simple actions.
     * <p>
     * <em><strong>Note:</strong> It only keeps unchanged the following characters: "/" (Solidus) and ":" (Colon). Also, it
     * does not work exactly as java.net.URLEncoder.encode(java.lang.String uri, java.lang.String enc) nor Javascript's encodeURIComponent.</em>
     *
     * @param uri
     * @return A new percent-encoded string.
     * @since 1.6
     * @author Carlos Rivas
     * @see URLEncoder#encode(java.lang.String, java.lang.String)
     */
    public static String encodeURIComponent(String uri) {
    	String result = uri;
        try {
        	result = URLEncoder.encode(result, getCharsetConfiguration());
        	result = result.replaceAll("%2F", "/").replaceAll("%3A", ":");
            return result;
        } catch (Exception e) {
        	Logger.error(UtilMethods.class, "encodeURIComponent failed for URI: " + uri);
        }
        return uri;
    }

    // Liferay users utility methods
    public static String getUserFullName(String userId) {
    	User usr = null;
		try {
			usr = APILocator.getUserAPI().loadUserById(userId,APILocator.getUserAPI().getSystemUser(),false);
		} catch (Exception e1) {
			Logger.debug(UtilMethods.class,e1.getMessage(), e1);
		}
        if (usr == null)
            return userId;
        if (!isSet(usr.getFirstName()) && !isSet(usr.getLastName()))
        	if(usr.getEmailAddress() != null)
        		return usr.getEmailAddress();
        	else
        		return usr.getUserId();
        return usr.getFullName();
    }

    public static String getUserEmailAddress(String userId) {
    	User usr = null;
		try {
			usr = APILocator.getUserAPI().loadUserById(userId,APILocator.getUserAPI().getSystemUser(),false);
		} catch (Exception e1) {
			Logger.error(UtilMethods.class,e1.getMessage(), e1);
		}
        if (usr == null)
            return "none";
        return usr.getEmailAddress();
    }

    public static String getValidDirectoryName(String phrase) {
        if (phrase == null) {
            return null;
        }
        StringBuffer sb = new StringBuffer();
        char[] chars = phrase.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            char x = chars[i];

            if ((x > 64 && x < 91) || (x > 96 && x < 123) || (x > 47 && x < 58)) {
                sb.append(x);
            }
            if (x == 32) {
                sb.append('_');
            }

        }
        return sb.toString().toLowerCase();
    }

    public static boolean isInt(String intString) {
        try {
            Integer.parseInt(intString);
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    public static Date addDate(Date date, int amount, int field) {
        GregorianCalendar gc = new GregorianCalendar();
        gc.setTime(date);
        gc.add(field, amount);
        return gc.getTime();
    }

    public static Date addDays(Date date, int amount) {
        int field = GregorianCalendar.DAY_OF_MONTH;
        GregorianCalendar gc = new GregorianCalendar();
        gc.setTime(date);
        gc.add(field, amount);
        return gc.getTime();
    }

    public static String elapsedTimeToString(long milliseconds) {

        String time = "";

        long seconds = milliseconds / 1000;
        if (seconds > 0) {
            String sec;
            sec = "" + (seconds % 60) + "s";
            String min;
            if (seconds > 60) {
                min = "" + (seconds / 60 % 60) + "m";
            } else {
                min = "";
            }
            String hours;
            if (seconds / 60 > 60) {
                hours = "" + (seconds / 60 / 60) + "h";
            } else {
                hours = "";
            }

            time = "" + hours + " " + min + " " + sec;

        } else {
            time = "0 s";
        }
        return time;
    }

    /**
     * Special split function, to split csv files exported from access, excel,
     * ...
     *
     * @param reader
     * @param delim
     * @param textQualifier
     * @return
     * @throws IOException
     */
    public static List<String[]> specialSplit(Reader reader, char delim, char textQualifier) throws IOException {
		List<String[]> records = new ArrayList<>();
		CsvReader csvReader = new CsvReader (reader);
		csvReader.setDelimiter(delim);
		csvReader.setTextQualifier(textQualifier);
		csvReader.readHeaders();
		records.add(csvReader.getHeaders());
		while(csvReader.readRecord()) {
			records.add(csvReader.getValues());
		}
		return records;
    }

    public static Folder getParentFolder(String childPath, Host host) {
    	Folder folder = new Folder();
    	try {
			Folder childFolder = APILocator.getFolderAPI().findFolderByPath(childPath, host,APILocator.getUserAPI().getSystemUser(),false);
			folder = APILocator.getFolderAPI().findParentFolder(childFolder,APILocator.getUserAPI().getSystemUser(),false);
		} catch (Exception e) {
			Logger.error(UtilMethods.class,e.getMessage(), e);
		}
		return folder;
    }

    /**
     * Compares if two dates (yyyy/MM/dd)) have equals values
     *
     * @param date1
     *            Actual date
     * @param date2
     *            Date to be Compared
     * @return int 0 if but dates are equals, less than 0 if date1 is before
     *         date2, and more than 0 if date1 id after date2
     */
    public static int compareDates(Date date1, Date date2) {

        if (date1 == null && date2 == null)
            return 0;

        if (date1 == null)
            return -1;
        if (date2 == null)
            return 1;

        GregorianCalendar cal1 = new GregorianCalendar();
        cal1.setTime(date1);
        cal1.set(GregorianCalendar.HOUR_OF_DAY, 0);
        cal1.set(GregorianCalendar.MINUTE, 0);
        cal1.set(GregorianCalendar.SECOND, 0);
        cal1.set(GregorianCalendar.MILLISECOND, 0);

        GregorianCalendar cal2 = new GregorianCalendar();
        cal2.setTime(date2);
        cal2.set(GregorianCalendar.HOUR_OF_DAY, 0);
        cal2.set(GregorianCalendar.MINUTE, 0);
        cal2.set(GregorianCalendar.SECOND, 0);
        cal2.set(GregorianCalendar.MILLISECOND, 0);
        Logger.debug(UtilMethods.class, () -> "cal1:" + cal1.getTime().toString() + " - cal2:" + cal2.getTime().toString());
        return cal1.compareTo(cal2);
    }


    /**
     * This method takes two strings as input and tries to
     * parse and format them to the correct format needed
     * by compareDates(Date,Date), this way we are not bound
     * to use Date data types only.
     * @param stringDate1
     *        String representation of the actual date
     * @param stringDate2
     *        String representation of the date to be compared
     * @return see compareDates(Date, Date)
     */

    public static int compareDates(String stringDate1, String stringDate2){

        SimpleDateFormat simpleFormat = new SimpleDateFormat("yyyy/MM/dd");
        Date date1 = null;
        Date date2 = null;
        try{
              date1 = simpleFormat.parse(stringDate1);
              date2 = simpleFormat.parse(stringDate2);
        }catch(ParseException e){

        }

    	return(compareDates(date1,date2));

    }

    /**
     * Get the modelu of x % y
     *
     * @param x
     *            dividend
     * @param y
     *            divisor
     * @return module
     */
    public static int mod(Integer x, Integer y) {

        return x % y;
    }

    public static final String dateToPrettyHTMLDate2(java.util.Date x) {
        if (x == null) {
            return "";
        }

        return DATE_TO_PRETTY_HTML_DATE_2.format(x);
    }

    public static final String dateToLongHTMLDateRange(java.util.Date x, java.util.Date y) {

        String i = dateToPrettyHTMLDate2(x);
        String j = dateToPrettyHTMLDate2(y);

        if (i.equals(j)) {
            return i;
        } else {
            return i + " - " + j;
        }
    }

    public static boolean isLong(String longString) {
        try {
            Long.parseLong(longString);
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    public static String toPriceFormat(double price) {
        int decimals = 2;
        if (Math.abs(price) == 0) {
            price = Math.abs(price);
        }
        return toXNumberFormat(price, decimals);
    }

    public static String toPriceFormat(float price) {
        if (Math.abs(price) == 0) {
            price = Math.abs(price);
        }
        return toPriceFormat((double) price);
    }

    public static String toXNumberFormat(double number, int decimals) {
        try {
            NumberFormat nf = NumberFormat.getInstance();
            nf.setMinimumFractionDigits(decimals);
            nf.setMaximumFractionDigits(decimals);
            String numberS = nf.format(number);
            return numberS;
        } catch (Exception ex) {
            Logger.debug(UtilMethods.class, ex.toString());
            return "NAN";
        }
    }

    public static String getShippingTypeName(int shippingType) {

        String typeName = "";
        switch (shippingType) {
        case 0:
            typeName = "Ground";
            break;
        case 1:
            typeName = "Second Day";
            break;
        case 2:
            typeName = "Next Day";
            break;

        }

        return typeName;
    }

    public static String getPaymentTypeName(int paymentType) {

        String typeName = "";
        switch (paymentType) {
        case 1:
            typeName = "Credit Card";
            break;
        case 2:
            typeName = "Check";
            break;
        case 3:
            typeName = "Purchase Order";
            break;
        }
        return typeName;
    }

    public static String getUserEmail(User user) {
        String email = "";
        if (user != null) {
            email = user.getEmailAddress();
        }
        return email;
    }

    public static String toPercentageFormat(double weight) {
        int decimals = 3;
        return toXNumberFormat(weight, decimals);
    }

    public static String toPercentageFormat(float weight) {
        return toWeightFormat((double) weight);
    }

    public static String toWeightFormat(double weight) {
        int decimals = 3;
        return toXNumberFormat(weight, decimals);
    }

    public static String toWeightFormat(float weight) {
        return toWeightFormat((double) weight);
    }

    public static String getActualYear() {
        GregorianCalendar calendar = new GregorianCalendar();
        return String.valueOf(calendar.get(GregorianCalendar.YEAR));
    }

    public static String getEventDateRange(Date date1, Date date2) {
        if (date1 == null)
            return "";
        if (date2 == null)
            date2 = date1;

        String dateRet = "";
        GregorianCalendar cal = new GregorianCalendar();
        GregorianCalendar cal2 = new GregorianCalendar();
        cal.setTime(date1);
        cal2.setTime(date2);
        if (cal.get(GregorianCalendar.MONTH) == cal2.get(GregorianCalendar.MONTH)
                && cal.get(GregorianCalendar.YEAR) == cal2.get(GregorianCalendar.YEAR)) {
            dateRet += new SimpleDateFormat("MMMM").format(date1) + " ";
            if (cal.get(GregorianCalendar.DATE) == cal2.get(GregorianCalendar.DATE)) {
                dateRet += cal.get(GregorianCalendar.DATE) + " ";
            } else {
                dateRet += cal.get(GregorianCalendar.DATE) + " - " + cal2.get(GregorianCalendar.DATE) + " ";
            }
            dateRet += cal.get(GregorianCalendar.YEAR);
        } else {
            if (cal.get(GregorianCalendar.YEAR) == cal2.get(GregorianCalendar.YEAR)) {
                dateRet += new SimpleDateFormat("MMMM").format(date1) + " ";
                dateRet += cal.get(GregorianCalendar.DATE) + " - ";
                dateRet += new SimpleDateFormat("MMMM").format(date2) + " ";
                dateRet += cal2.get(GregorianCalendar.DATE) + " ";
                dateRet += cal.get(GregorianCalendar.YEAR);
            } else {
                dateRet += new SimpleDateFormat("MMMM").format(date1) + " ";
                dateRet += cal.get(GregorianCalendar.DATE) + " ";
                dateRet += cal.get(GregorianCalendar.YEAR) + " - ";
                dateRet += new SimpleDateFormat("MMMM").format(date2) + " ";
                dateRet += cal2.get(GregorianCalendar.DATE) + " ";
                dateRet += cal2.get(GregorianCalendar.YEAR);
            }
        }
        return dateRet;
    }

    public static final String htmlDateToHTMLTime(java.util.Date x) {
        if (x == null) {
            return "";
        }
        HTML_DATETIME_TO_DATE.setTimeZone(APILocator.systemTimeZone());
        return HTML_DATETIME_TO_DATE.format(x);
    }

    public static List<Object> randomList(List<Object> list) {
        return randomList(list, list.size());
    }

    public static List<Object> randomList(List<Object> list, int number) {
    	List<Object> randomList = new ArrayList<>();

    	if(list.size() > 0) {
	    	int done = 0;
	    	int i = 0;

	    	// Randomize the list
	    	Collections.shuffle(list);

	    	// Build the random list with number elements
	    	while(done < number) {
	    		// number can be > list.size()
	    		if(i >= list.size()) {
	    			// in this case resuffle the list and start over
	    			Collections.shuffle(list);
	    			i = 0;
	    		}

	    		randomList.add(list.get(i));

	    		done++;
	    		i++;
	    	}
    	}

        return randomList;
    }

    public String toString(Object obj) {
        return obj.toString();
    }

    public String toString(int num) {
        return Integer.toString(num);
    }

    public String toString(long num) {
        return Long.toString(num);
    }

    /**
     * Tells whether a template may not read a property, by the same rule the Velocity introspector applies to its
     * getter.
     *
     * @param obj the object the property belongs to
     * @param desc the property
     * @return {@code true} if a template may not read the property
     */
    private static boolean isTemplateRestricted(final Object obj, final PropertyDescriptor desc) {
        return desc.getReadMethod() != null && SecureIntrospectorImpl.isCompanyKeyAccessor(obj.getClass(),
                desc.getReadMethod().getName());
    }

    /**
     * Builds a map of an object's simple properties (integers, longs, strings, floats, doubles, dates, chars and
     * booleans). Templates call it, so it leaves out the properties a template may not read, such as the company
     * key.
     *
     * @param obj the object to read
     * @return the object's simple properties, by name
     */
    public static Map<String, Object> toMap(Object obj) {

        HashMap<String, Object> map = new HashMap<>();

        // Getting object properties
        PropertyDescriptor[] descs = PropertyUtils.getPropertyDescriptors(obj);
        try {
            for (PropertyDescriptor desc : descs) {
                Class propertyType = desc.getPropertyType();
                if (propertyType != null
                        && (propertyType.equals(Integer.class) || propertyType.equals(int.class) || propertyType.equals(Long.class)
                                || propertyType.equals(long.class) || propertyType.equals(String.class) || propertyType.equals(Float.class)
                                || propertyType.equals(float.class) || propertyType.equals(Double.class) || propertyType.equals(double.class)
                                || propertyType.equals(Character.class) || propertyType.equals(char.class) || propertyType.equals(Date.class)
                                || propertyType.equals(boolean.class) || propertyType.equals(Boolean.class))
                        && !isTemplateRestricted(obj, desc)) {
                    try {
                        map.put(desc.getName(), PropertyUtils.getSimpleProperty(obj, desc.getName()));
                    } catch (Exception e) {
                        Logger.error(UtilMethods.class, "An error as ocurred trying to copy the properpy: " + desc.getName() + " from the object: " + obj, e);
                    }
                }
            }
        } catch (Exception e) {
            Logger.error(UtilMethods.class,"Unable to read object properties", e);
        }

        return map;
    }

    /**
     * This method create a list of element for the
     * getLuceneDocumentForContentlet to facilitate the search of multiple
     * elements the contentlet search
     *
     * @param stringList
     * @return a list of elements for the getLuceneDocumentForContentlet
     */
    public static String listToString(String stringList) {
        StringBuffer result = new StringBuffer();
        StringTokenizer token = new StringTokenizer(stringList, ",");
        while (token.hasMoreElements()) {
            result.append(token.nextToken() + " ");
        }
        return result.toString();
    }

    /**
     * Generate a ramdom number between 0 and maxRanger number
     *
     * @param maxRange
     * @return int
     */
    public static int getRandomNumber(int maxRange) {

        Random r = new Random();
        int randInt = Math.abs(r.nextInt()) % (maxRange + 1);
        return randInt;

    }

    /**
     * get the velocity template from the liveUrl, if the file is not publish,
     * automatically is published
     *
     * @param liveUrl
     * @return Velocity Template
     * @throws DotDataException
     * @throws DotSecurityException
     */
    public static Template getVelocityTemplate(String liveUrl) throws WebAssetException, DotDataException, DotSecurityException {

        try {
            VelocityEngine ve = VelocityUtil.getEngine();
            Template template = ve.getTemplate(liveUrl);
            return template;
        } catch (Exception e) {
            /* Get the htmlpage a publish */
            String idStr = liveUrl.substring(liveUrl.indexOf("/") + 1, liveUrl.indexOf("."));
            IHTMLPage htmlPage = (IHTMLPage) APILocator.getVersionableAPI().findLiveVersion(APILocator.getIdentifierAPI().find(idStr), APILocator.getUserAPI().getSystemUser(),false);
            if(htmlPage != null && InodeUtils.isSet(htmlPage.getInode())){
            	PublishFactory.publishHTMLPage(htmlPage, null, APILocator.getUserAPI().getSystemUser(), false);
            	return getVelocityTemplate(liveUrl);
            }


        }
        return null;
    }

    /**
     * Return is a date is equals or before the actual date
     *
     * @return
     */
    public static Date getCurrentDate() {

        try {
            GregorianCalendar cal = new GregorianCalendar();
            return cal.getTime();

        } catch (Exception e) {

        }
        return null;
    }

    public static String truncFull(String x, int len) {
        len -= 3;
        if (x.length() >= len) {
            x = x.substring(0, len);
            x += "...";
        }
        return x;
    }

    public static String concat(String string1, String string2) {
        return string1 + string2;
    }

    public static String toCamelCase(String fieldName) {
        if (fieldName == null)
            return null;
        boolean upperCase = false;
        String newString = "";
        for (int i = 0; i < fieldName.length(); i++) {
            Character c = fieldName.charAt(i);
            if (upperCase) {
                c = Character.toUpperCase(c);
            } else {
                c = Character.toLowerCase(c);
            }
            if (c == ' ') {
                upperCase = true;
            } else {
                upperCase = false;
                newString += c;
            }
        }
        newString = newString.replaceAll("[^a-zA-Z0-9]+", "");
        return newString;
    }

    public static Date now() {
        return new Date();
    }

    public static String xmlEscape(String description) {
        return XMLUtils.xmlEscape(description);
    }

    /**
     * An optimized routine for concatenating String objects together.
     *
     * @param objects
     *            variable arity list of Objects. Java 1.5 auto-boxing allows
     *            this method to accept primitive values to be concatenated
     *            together. Empty String will be used in place of null values.
     * @return String
     */
    public static String concatenate(Object... objects) {
        StringBuffer string = new StringBuffer(50);
        for (int i = 0; i < objects.length; i++) {
            string.append((objects[i] != null) ? objects[i] : "");
        }
        return string.toString();
    }

    /**
     * An optimized routine for concatenating String objects together.
     *
     * @param objects
     *            variable arity list of Objects. Java 1.5 auto-boxing allows
     *            this method to accept primitive values to be concatenated
     *            together. The text "null" will be used in place of null
     *            values.
     * @return String
     */
    public static String concatenateWithNulls(Object... objects) {
        StringBuffer string = new StringBuffer(50);
        for (int i = 0; i < objects.length; i++) {
            string.append((objects[i] != null) ? objects[i] : "null");
        }
        return string.toString();
    }

    /**
     * @param integer
     *            Integer to be analyzed
     * @param fallThroughValue
     *            default value in case of NullPointerException or
     *            NumberFormatException
     * @return the int value of an Integer. If the Integer cannot be parsed,
     *         fallThroughValue is returned.
     */
    public static int getInt(Integer integer, int fallThroughValue) {
        try {
            return integer.intValue();
        } catch (Exception ex) {
            return fallThroughValue;
        }
    }

    /**
     *
     * @param <E>
     * @param arli
     * @return
     */
    public static <E> String toCommaDelimitedString(List<E> arli) {
        StringBuffer result = new StringBuffer();
        for (E e : arli) {
            if (result.length() > 0) {
                result.append(", ");
            }
            result.append(e.toString());
        }
        return result.toString();
    }

    public static final int COMPARE_LESS_THAN = -1;
    public static final int COMPARE_EQUAL_TO = 0;
    public static final int COMPARE_GREATER_THAN = 1;

    /**
     * returns the simple class name of the object
     * (&quot;edu.bju.asq.action.LoginAction&quot converts to
     * &quot;LoginAction&quot;) null input object returns UnknownClass
     */
    public static String getClassName(Object source) {
        String className = "UnknownClass";
        if (source != null) {
            if (source instanceof Class) {
                className = ((Class) source).getName();
            } else {
                className = source.getClass().getName();
            }
            if (className != null && className.indexOf('.') >= 0) {
                className = className.substring(className.lastIndexOf('.') + 1);
            }
        }
        return className;
    }

    public static String makeXmlSafe(String unsafeString) {
        return makeHtmlSafe(unsafeString, true);
    }

    public static String makeHtmlSafe(String unsafeString) {
        return makeHtmlSafe(unsafeString, true);
    }

    /**
     * new lines stay as single character '\n's -- they are not translated into
     * <br>
     * s
     */
    public static String makeHtmlSafeDontConvertNewLines(String unsafeString) {
        return makeHtmlSafe(unsafeString, false);
    }

    private static String makeHtmlSafe(String unsafeString, boolean convertNewLines) {
        if (unsafeString == null) {
            return "";
        }

        StringBuffer safeText = null;
        char[] text = unsafeString.toCharArray();
        safeText = new StringBuffer(unsafeString.length() + 50);

        for (int i = 0; i < text.length; i++) {
            switch (text[i]) {
            case '<':
                safeText.append("&lt;");
                break;
            case '>':
                safeText.append("&gt;");
                break;
            case '&':
                safeText.append("&amp;");
                break;
            case '"':
                safeText.append("&quot;");
                break;
            case '\'':
                safeText.append("&#39;");
                break;
            case 0x1a:
                break;
            case '\n':
                safeText.append(convertNewLines ? "<br>" : "\n");
                break;
            case '\r':
                if (!convertNewLines) {
                    safeText.append(text[i]);
                }
                break;
            default:
                if (text[i] < 128) {
                    safeText.append(text[i]);
                }
            }
        }

        return safeText.toString();
    }

    /**
     * removes Microsoft Word's unusual characters and replaces them with their
     * simple equivalents
     */
    public static String simplifyExtendedAsciiCharacters(String unsafeString) {
        if (unsafeString == null) {
            return "";
        }

        boolean someCharactersChanged = false;

        StringBuffer safeText = null;
        char[] text = unsafeString.toCharArray();
        safeText = new StringBuffer(unsafeString.length() + 50);

        StringBuffer attributedInput = new StringBuffer();

        for (int i = 0; i < text.length; i++) {
            attributedInput.append(text[i]);
            if ((text[i] < ' ' || text[i] > '~')) {
                attributedInput.append("[x");
                attributedInput.append(Integer.toHexString(text[i]));
                attributedInput.append(']');
            }

            // if the character is not a "substitute" character, add it to the
            // string
            if (text[i] != 0x1a) {
                if (text[i] < 128) {
                    safeText.append(text[i]);
                } else {
                    someCharactersChanged = true;
                    switch (text[i]) {
                    // single quote "single quote ?[91]hello?[92]"
                    case 0x91:
                        safeText.append('\'');
                        break;
                    case 0x92:
                        safeText.append('\'');
                        break;
                    // double quote "quote ?[93]hello?[94]"
                    case 0x93:
                        safeText.append('\"');
                        break;
                    case 0x94:
                        safeText.append('\"');
                        break;
                    // short dash "short ?[96] dash"
                    case 0x96:
                        safeText.append('-');
                        break;
                    // long dash "long?[97]dash"
                    case 0x97:
                        safeText.append('-');
                        break;
                    // elipsis "hello?[85]goodbye"
                    case 0x85:
                        safeText.append("...");
                        break;
                    default:
                        safeText.append('?');
                        // log(
                    }
                }
            }
        }

        if (someCharactersChanged) {
            String attributedInputString = attributedInput.toString();
            attributedInputString = attributedInputString.replace('\r', 'r');
            attributedInputString = attributedInputString.replace('\n', 'n');
            String safeTextString = safeText.toString();
            safeTextString = safeTextString.replace('\r', 'r');
            safeTextString = safeTextString.replace('\n', 'n');

        }
        return (someCharactersChanged) ? safeText.toString() : unsafeString;
    }

    public static String makePdfSafe(String unsafeString) {
        if (unsafeString == null) {
            return "";
        }

        // refer to
        // http://msdn.microsoft.com/library/default.asp?url=/library/en-us/xmlsdk/htm/xsl_whitespace_4o1f.asp
        // for more information if needed
        StringBuffer safeText = null;
        char[] text = unsafeString.toCharArray();
        safeText = new StringBuffer(unsafeString.length() + 50);

        for (int i = 0; i < text.length; i++) {
            switch (text[i]) {
            case '<':
                safeText.append("&lt;");
                break;
            case '>':
                safeText.append("&gt;");
                break;
            case '&':
                safeText.append("&amp;");
                break;
            case '"':
                safeText.append("&quot;");
                break;
            case '\n':
                safeText.append("&#10;");
                break;
            case '\r':
                break;
            case '\t':
                safeText.append("&#9;");
                break;
            default:
                if (text[i] >= 0x20) {
                    safeText.append(text[i]);
                }
            }
        }
        return safeText.toString();
    }

    // used when sending a database string to a javascript string
    public static String makeJavaSafe(String unsafeString) {
        if (unsafeString == null) {
            return "";
        }

        StringBuffer safeText = null;
        char[] text = unsafeString.toCharArray();
        safeText = new StringBuffer(unsafeString.length() + 50);

        for (int i = 0; i < text.length; i++) {
            switch (text[i]) {
            case '\'':
                safeText.append("\\\'");
                break;
            case '\\':
                safeText.append("\\\\");
                break;
            case '"':
                safeText.append("\\\"");
                break;
            case '\n':
                safeText.append("\\n");
                break;
            case '\r':
                break;
            default:
                safeText.append(text[i]);
            }
        }

        return safeText.toString();
    }

    // used when sending a database string to a javascript string
    public static String makeUnixSafe(String unsafeString) {
        if (unsafeString == null) {
            return "";
        }

        StringBuffer safeText = null;
        char[] text = unsafeString.toCharArray();
        safeText = new StringBuffer(unsafeString.length() + 50);

        for (int i = 0; i < text.length; i++) {
            if (text[i] != '\r') {
                safeText.append(text[i]);
            }
        }

        return safeText.toString();
    }

    public static String removeCharacters(String unsafeString, String charactersToRemove) {
        if (unsafeString != null) {
            StringTokenizer safeTokens = new StringTokenizer(unsafeString, charactersToRemove);
            // if there is more than one token, then an offending character was
            // found and must be removed
            if (safeTokens.countTokens() > 1) {
                StringBuffer safeResult = new StringBuffer(unsafeString.length());
                while (safeTokens.hasMoreTokens()) {
                    safeResult.append(safeTokens.nextToken());
                }
                return safeResult.toString();
            } else {
                return unsafeString;
            }
        } else {
            return "";
        }
    }

    /**
     * padToLength("bob", 6) -> "bob " padToLength("bob", 6, "&nbsp;") ->
     * "bob&nbsp;&nbsp;&nbsp;" padToLengthL("bob", 6) -> " bob"
     * padToLengthL("bob", 6, "&nbsp;") -> "&nbsp;&nbsp;&nbsp;bob"
     *
     * padToLengthL("bob", 8, ".") -> ".....bob"
     */
    public static String padToLength(String baseString, int finalLength) {
        if (baseString == null) {
            baseString = "";
        }
        while (baseString.length() < finalLength) {
            baseString += ' ';
        }
        return baseString;
    }

    public static String padToLength(String baseString, int finalLength, String padString) {
        if (baseString == null) {
            baseString = "";
        }
        if (padString == null) {
            padString = "";
        }

        String append = "";
        for (int numCharsToAdd = finalLength - baseString.length(); numCharsToAdd > 0; numCharsToAdd--) {
            append += padString;
        }
        return baseString + append;
    }

    public static String padToLengthL(String baseString, int finalLength) {
        if (baseString == null) {
            baseString = "";
        }
        String prepend = "";
        for (int numCharsToAdd = finalLength - baseString.length(); numCharsToAdd > 0; numCharsToAdd--) {
            prepend += ' ';
        }
        return prepend + baseString;
    }

    public static String padToLengthL(String baseString, int finalLength, String padString) {
        if (baseString == null) {
            baseString = "";
        }
        if (padString == null) {
            padString = "";
        }
        String prepend = "";
        for (int numCharsToAdd = finalLength - baseString.length(); numCharsToAdd > 0; numCharsToAdd--) {
            prepend += padString;
        }
        return prepend + baseString;
    }

    /**
     * Takes a string of text and trims it to the maxNumberOfChars (null input
     * string yields an empty string). Example: String sample = "I like dogs and
     * cats" shortenText(sample, 14, true) // gives "I like dogs..." instead of
     * "I like dogs an"
     *
     * maxNumberOfChars does not count the three periods if includeEllipsis
     * always leaves at least ten of the original characters
     */
    public static String shortstring(String text, int maxNumberOfChars, boolean includeEllipsis) {
        if (text == null) {
            return "";
        }

        String sampledText;
        boolean mustChop = (text.length() > maxNumberOfChars);

        // if the string is originally too long, chop it to last complete word,
        // and include ellipsis
        if (mustChop) {
            // string is too long, must chop
            // get raw string up to endIndex
            sampledText = text.substring(0, maxNumberOfChars);
            // chop off incomplete word (always leave at least ten chars)
            int indexOfLastSpace = sampledText.lastIndexOf(' ');
            if (indexOfLastSpace > 10) {
                sampledText = sampledText.substring(0, indexOfLastSpace);
            }
            sampledText += ((includeEllipsis) ? "..." : "");
        } else {
            sampledText = text;
        }
        return sampledText;
    }

    @SuppressWarnings("unchecked")
    public static ArrayList arrayToArrayList(Object[] oldArray) {
        ArrayList newArray = null;
        if (oldArray != null) {
            newArray = new ArrayList(oldArray.length);
            for (int i = 0; i < oldArray.length; i++) {
                newArray.add(i, oldArray[i]);
            }
        } else {
            newArray = new ArrayList(0);
        }
        return newArray;
    }

    /**
     * formats an array { 1, 2, 3 } as &quot 1 2 3 &quot
     */
    public static String arrayToString(long[] array) {
        if (array == null || array.length == 0) {
            return "";
        }
        StringBuffer string = new StringBuffer();
        for (int i = 0; i < array.length; i++) {
            string.append(' ');
            string.append(array[i]);
        }
        if (array.length > 0) {
            string.append(' ');
        }
        return string.toString();
    }

    public static String arrayToString(ArrayList array) {
        if (array != null) {
            return arrayToString(array.toArray());
        } else {
            return arrayToString(new Object[0]);
        }
    }

    /**
     * formats an array { 1, 2, 3 } as &quot thingy1, thingy,
     * edu.bju.app.entity@123456 &quot
     */
    public static String arrayToString(Object[] array) {
        if (array == null || array.length == 0) {
            return "";
        }
        StringBuffer string = new StringBuffer();
        // print the first element
        string.append(' ');
        string.append(array[0]);

        // print all subsequent elements
        for (int i = 1; i < array.length; i++) {
            string.append(", ");
            string.append(array[i]);
        }

        // print termination character
        if (array.length > 0) {
            string.append(' ');
        }
        return string.toString();
    }

    /**
     * formats an enumeration as &quot thingy1, thingy,
     * edu.bju.app.entity@123456 &quot
     */
    public static String arrayToString(Enumeration array) {
        if (array == null || !array.hasMoreElements()) {
            return "";
        }
        StringBuffer string = new StringBuffer();
        // print the first element
        string.append(' ');
        string.append(array.nextElement());

        // print all subsequent elements
        while (array.hasMoreElements()) {
            string.append(", ");
            string.append(array.nextElement());
        }

        // print termination character
        string.append(' ');

        return string.toString();
    }

    public static final int compare(int first, int second) {
        if (first < second) {
            return COMPARE_LESS_THAN;
        } else if (first == second) {
            return COMPARE_EQUAL_TO;
        } else {
            return COMPARE_GREATER_THAN;
        }
    }

    public static final int compare(long first, long second) {
        if (first < second) {
            return COMPARE_LESS_THAN;
        } else if (first == second) {
            return COMPARE_EQUAL_TO;
        } else {
            return COMPARE_GREATER_THAN;
        }
    }

    @SuppressWarnings("unchecked")
    public static final int compare(Comparable first, Comparable second) {
        if (first != null) {
            return first.compareTo(second);
        } else {
            return (second == null) ? COMPARE_EQUAL_TO : COMPARE_GREATER_THAN;
        }
    }

    public static final int compareIgnoreCase(String first, String second) {
        if (first != null) {
            return first.compareToIgnoreCase(second);
        } else {
            return (second == null) ? COMPARE_EQUAL_TO : COMPARE_GREATER_THAN;
        }
    }

    /**
     * "null safe" comparison of the two objects.
     *
     * @param first
     * @param second
     * @return True if objects are both null or first.equals(second); false
     *         otherwise.
     */
    public static final boolean equal(Object first, Object second) {
        // if the first is not null,
        // then they are equal if the first.equals(second)
        if (first != null) {
            return first.equals(second);

            // if the first is null,
            // then they are equal if the second is also null
        } else {
            return second == null;
        }
    }

    public static final boolean notEqual(Object first, Object second) {
        return !equal(first, second);
    }

    public static final boolean different(Object first, Object second) {
        return !equal(first, second);
    }

    public static boolean isNumeric(String str) {
        boolean isNumeric = true;
        char c;
        for (int i = 0; i < str.length() && isNumeric; i++) {
            c = str.substring(i).charAt(0);
            isNumeric = Character.isDigit(c) || c == '-';
        }
        return isNumeric;
    }

    public static String formatId(long bjuId) {
        String id = Long.toString(bjuId);
        while (id.length() < 6) {
            id = "0" + id;
        }
        return id;
    }

    public static int random(int maxValue) {
        return (int) (Math.random() * maxValue);
    }

    public static int random(int minValue, int maxValue) {
        int range = (maxValue - minValue) + 1;
        return ((int) (Math.random() * range)) + minValue;
    }

    /**
     * takes a string <possibleLong> and attempts to parse it. if it is not
     * parseable the <backupValue> will be returned
     */
    public static long parseLong(String possibleLong, long backupValue) {
        long returnValue = 0;
        try {
            if (possibleLong != null && possibleLong.trim().length() > 0) {
                returnValue = Long.parseLong(possibleLong);
            }
            return returnValue;

        } catch (Exception e) {
            return backupValue;
        }
    }

    /**
     * takes a string <possibleDate> and attempts to parse it using the given
     * format. if it is not parseable null will be returned
     */
    public static Date parseDate(String possibleDate, String format) {
        Date returnValue = null;
        try {
            SimpleDateFormat datef = new SimpleDateFormat(format);
            if (possibleDate != null) {
                returnValue = datef.parse(possibleDate);
            }
            return returnValue;

        } catch (Exception e) {
            return null;
        }
    }

    /**
     * takes a string <possibleDouble> and attempts to parse it. if it is not
     * parseable the <backupValue> will be returned
     */
    public static double parseDouble(String possibleDouble, double backupValue) {
        double returnValue = 0;
        try {
            if (possibleDouble != null && possibleDouble.trim().length() > 0) {
                returnValue = Double.parseDouble(possibleDouble);
            }
            return returnValue;

        } catch (Exception e) {

            return backupValue;
        }
    }

    /**
     * Accepts any format string (that includes digits) and creates a double out
     * of it (primarily used for currency).
     *
     * @param num
     *            the string to be parsed.
     * @return the double value represented by the string argument.
     */
    public static double parseDirtyDouble(String num) {
        double value = -1.0;

        if (num != null && num.length() > 0) {
            StringBuffer cleanNum = new StringBuffer(num.length());
            char[] chars = num.toCharArray();
            for (int i = 0; i < chars.length; i++) {
                if ((chars[i] >= '0' && chars[i] <= '9') || chars[i] == '.' || chars[i] == '-') {
                    cleanNum.append(chars[i]);
                }
            }

            if (cleanNum.length() > 0) {
                value = Double.parseDouble(cleanNum.toString());
            }
        }
        return value;
    }

    /**
     * Multiplies two numbers of types double, float, long or integer (the
     * number objects do not have to be of the same tableName)
     */
    public static Number multiply(Number num1, Number num2) {
        Number product = null;
        if (num1 instanceof Double || num2 instanceof Double) {
            product = Double.valueOf(((num1 instanceof Double) ? ((Double)num1).doubleValue() : (num1 instanceof Float) ? ((Float)num1).floatValue()
                    : (num1 instanceof Long) ? ((Long)num1).longValue() : (num1 instanceof Integer) ? ((Integer)num1).intValue() : -1)
                    * ((num2 instanceof Double) ? ((Double)num2).doubleValue() : (num2 instanceof Float) ? ((Float)num2).floatValue()
                    : (num2 instanceof Long) ? ((Long)num2).longValue() : (num2 instanceof Integer) ? ((Integer)num2).intValue() : -1));

        } else if (num1 instanceof Float || num2 instanceof Float) {
            product = Float.valueOf(((num1 instanceof Float) ? ((Float)num1).floatValue() : (num1 instanceof Long) ? ((Long)num1).longValue()
                    : (num1 instanceof Integer) ? ((Integer)num1).intValue() : -1)
                    * ((num2 instanceof Float) ? ((Float)num2).floatValue() : (num2 instanceof Long) ? ((Long)num2).longValue()
                    : (num2 instanceof Integer) ? ((Integer)num2).intValue() : -1));

        } else if (num1 instanceof Long || num2 instanceof Long) {
            product = Long.valueOf(((num1 instanceof Long) ? ((Long)num1).longValue() : (num1 instanceof Integer) ? ((Integer)num1).intValue() : -1)
                    * ((num2 instanceof Long) ? ((Long)num2).longValue() : (num2 instanceof Integer) ? ((Integer)num2).intValue() : -1));

        } else if (num1 instanceof Integer || num2 instanceof Integer) {
            product = Integer.valueOf(((num1 instanceof Integer) ? ((Integer)num1).intValue() : -1)
                    * ((num2 instanceof Integer) ? ((Integer)num2).intValue() : -1));

        }
        return product;
    }

    /**
     * pluralize(1, hour) => hour pluralize(2, hour) => 2 hours
     */
    public static String pluralize(long num, String word) {
        return (num == 1 ? word : num + " " + word + "s");
    }

    public static Object[] expandArray(Object[] small, int numNewSlots) {
        if (small != null && numNewSlots > 0) {
            Object[] large = new Object[small.length + numNewSlots];
            for (int i = 0; i < small.length; i++) {
                large[i] = small[i];
            }
            return large;
        } else if (small == null) {
            return new Object[1];
        } else {
            return small;
        }
    }

    public static long[] expandArray(long[] small, int numNewSlots) {
        if (small != null && numNewSlots > 0) {
            long[] large = new long[small.length + numNewSlots];
            for (int i = 0; i < small.length; i++) {
                large[i] = small[i];
            }
            return large;
        } else if (small == null) {
            return new long[1];
        } else {
            return small;
        }
    }

    /**
     * Builds a map of the elements of a list, keyed by what the named method returns for each element. Templates call
     * it, so a method a template may not call, such as the one that returns the company key, is refused.
     *
     * @param arli the elements to put in the map
     * @param methodToInvoke the name of the method, with no parameters, whose result keys each element
     * @param T the type the method must return
     * @return the elements, keyed by the method's result
     * @throws IllegalArgumentException if a template may not call the method
     * @throws Exception if the method cannot be found or called, or returns another type
     */
    @SuppressWarnings("unchecked")
    public static <T, E> HashMap<T, E> convertListToHashMap(List<E> arli, String methodToInvoke, Class T) throws Exception {
        HashMap<T, E> hashi = new HashMap<>();
        for (E e : arli) {
            if (SecureIntrospectorImpl.isCompanyKeyAccessor(e.getClass(), methodToInvoke)) {
                throw new IllegalArgumentException("The method '" + methodToInvoke + "' cannot be called from a template");
            }
            Method m = e.getClass().getMethod(methodToInvoke);
            if (m.getReturnType() != T) {
                throw new ClassCastException();
            }
            T t = (T) m.invoke(e);
            hashi.put(t, e);
        }
        return hashi;
    }

    /*
     * this method lets you to get a word enclosed in double quotes, method
     * created in order to be called from velocity code @author martin amaris
     * @param word word to be enclosed on double quote @return returns a word
     * enclosed on double quote
     */
    public static String doubleQuoteIt(String word) {
        return "\"" + word + "\"";
    }

    public static String getTemporaryDirPath() {
        String tempdir = System.getProperty("java.io.tmpdir");
        if (tempdir == null)
            tempdir = "temp";
        if (!tempdir.endsWith(File.separator))
            tempdir = tempdir + File.separator;
        File tempDirFile = new File(tempdir);
        if (!tempDirFile.exists())
            tempDirFile.mkdirs();
        else if (tempDirFile.exists() && tempDirFile.isFile()) {
            tempDirFile.delete();
            tempDirFile.mkdirs();
        }
        return tempdir;
    }

    public static Company getDefaultCompany()
    {
    	return CompanyUtils.getDefaultCompany();
    }

    public static String getDotCMSStackTrace() {
    	StringBuilder strB = new StringBuilder ();
    	return strB.toString();

    }

    public static boolean contains(String string1, String string2){
    	return(string1.contains(string2));
    }


    public static boolean compareVersions(String v1, String v2){

        v1 = v1.toLowerCase();
        v2 = v2.toLowerCase();

        v1 = v1.replace( VERSION_PREVIEW, ".0." );
        v2 = v2.replace( VERSION_PREVIEW, ".0." );

    	String[] v1Arr = v1.split("\\.");
    	String[] v2Arr = v2.split("\\.");
    	boolean isMajor = false;
    	String version1Str = "";
    	String version2Str = "";
    	if(v1Arr.length > v2Arr.length){
    		version1Str = v1.replaceAll("\\.", "");
    		version2Str = v2.replaceAll("\\.", "");
    		for(int i=v2Arr.length; i<v1Arr.length;i++){
    			version2Str+="0";
    		}
    		if(Long.parseLong(version1Str)>Long.parseLong(version2Str)){
    			isMajor = true;
    		}
    	}else if(v2Arr.length > v1Arr.length){
    		version1Str = v1.replaceAll("\\.", "");
    		version2Str = v2.replaceAll("\\.", "");
    		for(int i=v1Arr.length; i<v2Arr.length;i++){
    			version1Str+="0";
    		}
    		if(Long.parseLong(version1Str)>Long.parseLong(version2Str)){
    			isMajor = true;
    		}
    	}else{
    		long version1 = Long.parseLong(v1.replaceAll("\\.",""));
    		long version2 = Long.parseLong(v2.replaceAll("\\.",""));
    		if(version1>version2){
    			isMajor = true;
    		}
    	}
    	return isMajor;
    }

    public static String getStringFromReader(Reader rd) throws IOException {
    	StringBuilder sb = new StringBuilder();
    	int cp;
    	while ((cp = rd.read()) != -1) {
    		sb.append((char) cp);
    	}
    	return sb.toString();
    }

    public static Class getVersionInfoType(String type) {
        if(type.equals("links"))
            return LinkVersionInfo.class;
        else if(type.equals("contentlet"))
            return ContentletVersionInfo.class;
        else if(type.equals("containers"))
            return ContainerVersionInfo.class;
        else if(type.equals("template"))
            return TemplateVersionInfo.class;
        else return null;
    }
    
    public static Class getVersionableClass(String tableName) {
        if(tableName.equals("links"))
            return Link.class;
        else if(tableName.equals("contentlet"))
            return Contentlet.class;
        else if(tableName.equals(Inode.Type.CONTAINERS.getTableName()))
            return Container.class;
        else if(tableName.equals("template"))
            return com.dotmarketing.portlets.templates.model.Template.class;
        else return null;
    }

    public static void removeBrowserCache(HttpServletResponse response) {
        response.setContentType("text/plain; charset=utf-8");
        response.setCharacterEncoding("utf-8");
        response.setHeader("Cache-Control", "public, no-store, no-cache, max-age=0");
        response.setHeader("Pragma", "no-cache");
        response.setDateHeader("Expires", System.currentTimeMillis());
    }
    
    public static Map<String,Object> getParameterMap(HttpServletRequest req) {
        Map<String,Object> map=new HashMap<>();
        Enumeration<String> names = req.getParameterNames();
        while(names.hasMoreElements()) {
            String ee=names.nextElement();
            map.put(ee, req.getParameter(ee));
        }
        return map;
    }

    public static boolean isPortFree(int pp) {
        try (Socket ignored = new Socket("localhost", pp)) {
            return false;
        } catch (IOException ignored) {
            return true;
        }

    }
    /**
     * Validate if the Elastic search tcp port is free or its being used
     * @param host Host name or IP address
     * @param port Port number
     * @return boolean
     */
    public static boolean isESPortFree(String host,int port) {
    	try {
    		ServerSocket socket = new ServerSocket(port,1,InetAddress.getByName(host));
    		socket.close();
    	    return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Get the stacktrace as String from an Exception.
     * @param throwable Exception to get the stacktrace
     * @return boolean
     */
    public static String getStackTrace(final Throwable throwable) {
        final StringWriter sw = new StringWriter();
        final PrintWriter pw = new PrintWriter(sw, true);
        throwable.printStackTrace(pw);
        return sw.getBuffer().toString();
    }

    public static void closeDbSilently() {
        try {
            HibernateUtil.closeSession();
        } catch (Exception e) {

        } finally {
            try {

                DbConnectionFactory.closeConnection();
            } catch (Exception e) {

            }
        }
    }

    public static boolean isAdminMode(HttpServletRequest request, HttpServletResponse response){

        // set the preview mode
        boolean adminMode =   PageMode.get(request).isAdmin;

        if (adminMode) {
            HttpSession session = request.getSession();

            // struts crappy messages have to be retrived from session

            request.setAttribute(Globals.ERROR_KEY, session.getAttribute(Globals.ERROR_KEY));
            session.removeAttribute(Globals.ERROR_KEY);
            request.setAttribute(Globals.MESSAGE_KEY, session.getAttribute(Globals.MESSAGE_KEY));
            session.removeAttribute(Globals.MESSAGE_KEY);


            if (request.getParameter("livePage") != null && request.getParameter("livePage").equals("1")) {
                PageMode.setPageMode(request, PageMode.LIVE);
            }

            if (request.getParameter("previewPage") != null && request.getParameter("previewPage").equals("1")) {
                PageMode.setPageMode(request, PageMode.EDIT_MODE);
            }

            if (request.getParameter("previewPage") != null && request.getParameter("previewPage").equals("2")) {
                PageMode.setPageMode(request, PageMode.PREVIEW_MODE);
            }
        }
        return adminMode;
    }

    /**
     * Removes leading and trailing whitespaces from a char array
     * @param myArray char[] to go over
     * @return
     */
    public static char[] trimCharArray(final char[] myArray){
        if (myArray == null || myArray.length == 0){
            return myArray;
        }

        final int leftPosition = getTrimLeftPosition(myArray);
        final int rightPosition = getTrimRightPosition(myArray);
        return Arrays.copyOfRange(myArray, leftPosition, rightPosition + 1);
    }

    /**
     * Finds the last position (from left to right) where a whitespace is found in a char array
     * before the first non-whitespace character
     * @param value char[] to go over
     * @return
     */
    private static int getTrimLeftPosition(final char[] value){
        int position = 0;
        if(value == null){
            return position;
        }

        while(position < value.length && value[position] == ' ') {
            position++;
        }

        return position;
    }

    /**
     * Finds the last position (from right to left) where a whitespace is found in a char array
     * before the first non-whitespace character
     * @param value char[] to go over
     * @return
     */
    private static int getTrimRightPosition(final char[] value){
        int position = value.length - 1;
        if(value == null){
            return position;
        }

        while(position >= 0 && value[position] == ' ') {
            position--;
        }

        return position;
    }

    /**
     * If <code>toEvaluate</code> is set then return it, otherwise return <code>defaultValue</code>
     * 
     * @param toEvaluate
     * @param defaultValue
     * @param <T>
     * @return
     */
    public static <T> T isSetOrGet(final T toEvaluate, final T defaultValue){
        return UtilMethods.isSet(toEvaluate) ? toEvaluate : defaultValue;
    }


    /**
     * Finds if the length of the given value is valid
     *
     * @param value
     * @param maxLength
     * @param <T>
     * @return
     */
    public static <T extends CharSequence> boolean exceedsMaxLength(final T value, final int maxLength) {
        return value != null && value.length() > maxLength;
    }

    /**
     * Extracts the user id from a User object or returns null if the object is null
     *
     * @param user User object
     * @return User id or null
     */
    public static String extractUserIdOrNull(final User user) {
        return Optional.ofNullable(user).map(User::getUserId).orElse(null);
    }

    /**
     * Determines whether the given file extension corresponds to a vector image format.
     *
     * @param fileExtension The extension of the file to be checked.
     * @return true if the file extension indicates a vector image format; false otherwise.
     */
    public static boolean isVectorImage(String fileExtension) {
        return VECTOR_EXTENSIONS.contains(fileExtension);
    }

    /**
    *  Check if the given string is a valid Lucene query
    *  The method uses the Apache Lucene library to parse the query and check for any syntax error, if it throws an exception that means the query is invalid
    *  Additionally the method includes a check to ensure that a simple term query (just a simple string) is not considered valid
    *  @param query String to be checked
    */
    public static boolean isLuceneQuery(String query) {
        try {
            final QueryParser parser = new QueryParser("defaultField", new StandardAnalyzer());
            // Allow wildcards in the query
            parser.setAllowLeadingWildcard(true);
            final Query parsedQuery = parser.parse(query);

            // A valid Lucene query should not be a simple term query that exactly matches the input string
            if (parsedQuery instanceof TermQuery) {
                Term term = ((TermQuery) parsedQuery).getTerm();
                return !(term.field().equals("defaultField") && term.text().equalsIgnoreCase(query));
            }
            
            return true;
        } catch (org.apache.lucene.queryparser.classic.ParseException e) {
            return false; // If parsing fails, it's not a valid Lucene query
        }
    }


   public static String base64Encode(String incomingString){
      if(incomingString == null){
         return null;
      }
      return Base64.getEncoder().encodeToString(incomingString.getBytes());
   }

   public static String base64Decode(String incomingString){
      if(incomingString == null){
         return null;
      }
      return new String(Base64.getDecoder().decode(incomingString));
   }

}
