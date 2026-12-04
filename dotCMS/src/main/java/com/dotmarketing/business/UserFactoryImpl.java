package com.dotmarketing.business;

import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.dotcms.util.transform.TransformerLocator;
import com.google.common.annotations.VisibleForTesting;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.util.SQLUtil;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.DateUtil;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import com.liferay.portal.util.PropsUtil;
import com.liferay.util.StringPool;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;


/**
 * Implementation class for the {@link UserFactory} class.
 *
 * @author Nollymar Longa
 * @since Mar 16th, 2021
 */
public class UserFactoryImpl implements UserFactory {

    private static final String USERID_COLUMN = "userid";
    private static final String AND_DELETE_IN_PROGRESS = " AND delete_in_progress = ";

    /**
     * Sort fields accepted by {@link #getUsersByName(String, List, int, int, UserAPI.FilteringParams)}, keyed by the
     * exact API field name the Users portlet sends, mapped to the {@code ORDER BY} expression template for the
     * {@code user_} table ({@code %1$s} is the direction). This map is deliberately local to the user query rather
     * than an addition to the shared {@link SQLUtil} whitelist, which sixteen unrelated factories consult: the API
     * names are not column names ({@code firstName} vs {@code firstname}) and must not leak into other tables' SQL.
     * <ul>
     *     <li>{@code firstName} breaks ties on {@code lastname} so same-named users keep a stable order.</li>
     *     <li>{@code lastLoginDate} uses {@code NULLS LAST} in both directions: PostgreSQL sorts NULL first on
     *     DESC, which would put never-logged-in users at the top of the portlet's default view.</li>
     * </ul>
     * Fields not in this map fall through to {@link SQLUtil#sanitizeSortBy(String)} exactly as before.
     */
    private static final Map<String, String> SORTABLE_USER_FIELDS = Map.of(
            "firstName", "firstname %1$s, lastname %1$s",
            "emailAddress", "emailaddress %1$s",
            "lastLoginDate", "lastlogindate %1$s NULLS LAST");

    private final UserCache userCache;

    private static final ObjectMapper mapper = DotObjectMapperProvider.getInstance()
            .getDefaultObjectMapper();

    /**
     * Default class constructor.
     */
    public UserFactoryImpl() {
        userCache = CacheLocator.getUserCache();
    }

    @Override
    public User loadDefaultUser(final Company company) throws DotDataException, NoSuchUserException {
        try {
            return loadUserById(company.getCompanyId() + "." + User.DEFAULT);
        } catch (NoSuchUserException e) {
            Logger.debug(this, "Default user not found attempting to create by updating company");
            try {
                return save(getDefaultUser(company));
            } catch (Exception e1) {
                throw new DotDataException("Unable to create default user from company", e1);
            }
        }
    }

    /**
     * Creates a new instance of the default User
     * @param company
     * @return
     */
    private User getDefaultUser(Company company) {
        final User defaultUser = new User();
        final Date now = new Date();
        defaultUser.setUserId(company.getCompanyId() + "." + User.DEFAULT);
        defaultUser.setCompanyId(User.DEFAULT);
        defaultUser.setCreateDate(now);
        defaultUser.setPassword("password");
        defaultUser.setFirstName(StringPool.BLANK);
        defaultUser.setMiddleName(StringPool.BLANK);
        defaultUser.setLastName(StringPool.BLANK);
        defaultUser.setMale(true);
        defaultUser.setBirthday(now);
        defaultUser.setEmailAddress(User.DEFAULT + "@" + company.getMx());

        defaultUser.setLanguageId(null);
        defaultUser.setTimeZoneId(DateUtil.UTC);
        defaultUser.setDottedSkins(false);
        defaultUser.setRoundedSkins(false);
        defaultUser.setGreeting("Welcome!");
        defaultUser.setResolution(
                PropsUtil.get(PropsUtil.DEFAULT_GUEST_LAYOUT_RESOLUTION));
        defaultUser.setRefreshRate(
                PropsUtil.get(PropsUtil.DEFAULT_USER_LAYOUT_REFRESH_RATE));
        defaultUser.setLoginDate(now);
        defaultUser.setFailedLoginAttempts(0);
        defaultUser.setAgreedToTermsOfUse(false);
        defaultUser.setActive(true);
        return defaultUser;
    }

    /**
     * Counts how many times {@link #loadUserById(String)} has actually queried the database
     * (i.e. every cache miss), so tests can observe the thundering-herd fix for issue #37186
     * (SC-001). No production code reads this — it exists purely to make DB round trips
     * observable in unit/integration tests, since no query-counting harness existed before.
     */
    @VisibleForTesting
    static final AtomicLong dbLookupCount = new AtomicLong(0);

    @VisibleForTesting
    static void incrementDbLookupCount() {
        dbLookupCount.incrementAndGet();
    }

    /**
     * Public (not package-private) despite {@code @VisibleForTesting}: the integration test for
     * this counter lives in the separate {@code dotcms-integration} module, in package
     * {@code com.dotcms.browser}, so package-private visibility would not reach it.
     */
    @VisibleForTesting
    public static long getDbLookupCountForTesting() {
        return dbLookupCount.get();
    }

    @VisibleForTesting
    public static void resetDbLookupCountForTesting() {
        dbLookupCount.set(0);
    }

    /**
     * Returns the user with the given id, from the user cache when it holds the record and from
     * the data source otherwise. The id is trimmed before the cache is read or filled, as the data
     * source lookup ignores surrounding spaces too, so one record never has more than one cache
     * entry whatever spelling a caller used, and every eviction made under the stored id reaches
     * it.
     *
     * @param userId the id of the user to load
     * @return the {@link User} record
     * @throws DotDataException   when the data source cannot be read
     * @throws NoSuchUserException when no user has that id
     */
    @Override
    public User loadUserById(final String userId) throws DotDataException, NoSuchUserException {
        final String key = null != userId ? userId.trim() : null;
        User user = userCache.get(key);
        if (!UtilMethods.isSet(user)) {

            if (user == null) {
                user = readFromDataSource(key);
                incrementDbLookupCount();
                if (user == null) {
                    throw new NoSuchUserException(userId);
                }
                userCache.add(key, user);
            }
        }
        return user;
    }

    /**
     * Reads the user's row from the data source, without looking at or filling the cache.
     *
     * @return the stored {@link User}, or {@code null} when no row has that id
     */
    private User readFromDataSource(final String userId) throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("select * from user_ where userid=?")
                .addParam(userId.trim().toLowerCase())
                .loadObjectResults();
        return rows.isEmpty() ? null : TransformerLocator.createUserTransformer(rows).findFirst();
    }

    @Override
    public Optional<User> loadStoredUser(final String userId) throws DotDataException {
        if (!UtilMethods.isSet(userId)) {
            return Optional.empty();
        }
        return Optional.ofNullable(readFromDataSource(userId));
    }

    @Override
    public User loadByUserEmail(final String email)
            throws DotDataException {
        final DotConnect dotConnect = new DotConnect();

        final StringBuffer query = new StringBuffer();
        query.append(
                "select * FROM user_ WHERE ");
        query.append("emailAddress = ?");
        query.append(AND_DELETE_IN_PROGRESS);
        query.append(DbConnectionFactory.getDBFalse());
        query.append(" ORDER BY ");
        query.append("firstName ASC").append(", ");
        query.append("middleName ASC").append(", ");
        query.append("lastName ASC");

        dotConnect.setSQL(query.toString());
        dotConnect.addParam(email.trim().toLowerCase());

        return UtilMethods.isSet(dotConnect.loadObjectResults()) ? TransformerLocator
                .createUserTransformer(dotConnect.loadObjectResults()).findFirst() : null;

    }

    @Override
    public List<User> findAllUsers(final int begin, final int end) throws DotDataException {
        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL("select * from user_ where companyid <> '" + User.DEFAULT
                + "' " + AND_DELETE_IN_PROGRESS + DbConnectionFactory.getDBFalse()
                + " order by firstname, lastname");
        dotConnect.setStartRow(begin);
        dotConnect.setMaxRows(end -  begin);
        return TransformerLocator.createUserTransformer(dotConnect.loadObjectResults()).asList();

    }

    @Override
    public long getCountUsersByName(String filter, final List<Role> roles) {
        return getCountUsersByName(filter, roles, new UserAPI.FilteringParams.Builder().build());
    }

    /**
     * Counts the users matching the same criteria as {@link #getUsersByName(String, List, int, int,
     * UserAPI.FilteringParams)}: name filter, Roles, the include flags and the account status in
     * {@link UserAPI.FilteringParams#active()}, so the total always agrees with the listed rows.
     *
     * @param filter          Text the user ID, names or email must contain, or empty for all.
     * @param roles           Roles the users must hold any of, or empty for no Role filter.
     * @param filteringParams The remaining criteria.
     *
     * @return The number of matching users.
     */
    @Override
    public long getCountUsersByName(final String filter, final List<Role> roles,
                                    final UserAPI.FilteringParams filteringParams) {
        final StringBuilder baseSql = new StringBuilder("select count(*) as count from user_ where ");
        baseSql.append(!filteringParams.includeDefaultUser() ? "companyid <> ? AND " : StringPool.BLANK);
        baseSql.append(" userid <> 'system' ");
        baseSql.append(!filteringParams.includeAnonymousUser() ? " AND userid <> 'anonymous' " : StringPool.BLANK);
        appendRoleFilter(baseSql, roles);

        final String sanitizeFilter = SQLUtil.sanitizeParameter(filter);
        final boolean isFilteredByName = UtilMethods.isSet(sanitizeFilter);
        if (isFilteredByName) {
            appendUserFilter(baseSql);
        }
        appendActiveFilter(baseSql, filteringParams.active());

        baseSql.append(AND_DELETE_IN_PROGRESS);
        baseSql.append(DbConnectionFactory.getDBFalse());

        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL(baseSql.toString());
        Logger.debug(UserFactoryImpl.class,
                "::getCountUsersByName -> query: " + dotConnect.getSQL());

        if (!filteringParams.includeDefaultUser()) {
            dotConnect.addParam(User.DEFAULT);
        }
        addRoleFilterParams(dotConnect, roles);
        if (isFilteredByName) {
            addUserFilterParams(dotConnect, sanitizeFilter);
        }

        return dotConnect.getInt("count");
    }

    /**
     * Returns the SQL expressions that the user-search filter is matched against: user ID, first
     * name, last name, email address, and the "first last" full name. Both the predicate and its
     * bound parameters are derived from this list so they always stay in sync.
     */
    private static List<String> userFilterExpressions() {
        final String userFullName = DotConnect.concat(new String[]{"firstname", "' '", "lastname"});
        return List.of("lower(userid)", "lower(firstname)", "lower(lastname)",
                "lower(emailaddress)", "lower(" + userFullName + ")");
    }

    /**
     * Appends the parameterized predicate matching the user-search filter against every expression
     * in {@link #userFilterExpressions()}. Callers must bind the filter value at the same SQL
     * position via {@link #addUserFilterParams(DotConnect, String)}.
     */
    private static void appendUserFilter(final StringBuilder sql) {
        sql.append(userFilterExpressions().stream()
                .map(expression -> expression + " like ?")
                .collect(Collectors.joining(" or ", " and (", ")")));
    }

    /**
     * Binds one case-insensitive, partial-match parameter per expression appended by
     * {@link #appendUserFilter(StringBuilder)}.
     */
    private static void addUserFilterParams(final DotConnect dotConnect, final String filter) {
        final String likeParam = "%" + filter.toLowerCase() + "%";
        userFilterExpressions().forEach(expression -> dotConnect.addParam(likeParam));
    }

    /**
     * Appends the condition restricting results to one account status. The value is chosen by the
     * caller's code, never taken from user text, so it is written as the database's boolean literal
     * (like the {@code delete_in_progress} condition) and needs no bound parameter. A NULL
     * {@code active_} counts as inactive, the way the user loads and the list shows it, so the active
     * and inactive results always add up to the unfiltered list.
     *
     * @param sql    The query being built.
     * @param active {@code true} for active users only, {@code false} for inactive users only, or
     *               {@code null} to append nothing.
     */
    private static void appendActiveFilter(final StringBuilder sql, final Boolean active) {
        if (null == active) {
            return;
        }
        if (active) {
            sql.append(" AND active_ = ").append(DbConnectionFactory.getDBTrue());
        } else {
            sql.append(" AND (active_ = ").append(DbConnectionFactory.getDBFalse()).append(" OR active_ IS NULL)");
        }
    }

    /**
     * Appends the parameterized {@code EXISTS} sub-query restricting results to users that hold
     * any of the specified Roles, matched by role id so roles without a roleKey are supported.
     * Callers must bind one parameter per Role at the same SQL position via
     * {@link #addRoleFilterParams(DotConnect, List)}.
     */
    private static void appendRoleFilter(final StringBuilder sql, final List<Role> roles) {
        if (!UtilMethods.isSet(roles)) {
            return;
        }
        final String placeholders = roles.stream().map(role -> "?")
                .collect(Collectors.joining(StringPool.COMMA));
        sql.append(" and exists ( select ur.user_id from users_cms_roles ur where ur.role_id in (")
                .append(placeholders)
                .append(") and ur.user_id = user_.userId )");
    }

    /**
     * Binds the Role ids expected by the placeholders appended via
     * {@link #appendRoleFilter(StringBuilder, List)}, resolving each id defensively through
     * {@link #resolveRoleId(Role)}.
     */
    private static void addRoleFilterParams(final DotConnect dotConnect, final List<Role> roles) {
        if (!UtilMethods.isSet(roles)) {
            return;
        }
        roles.forEach(role -> dotConnect.addParam(resolveRoleId(role)));
    }

    /**
     * Returns the role's id, falling back to a lookup by roleKey for Role instances that were
     * not loaded through the API and carry only a key. A role that does not resolve returns
     * null, which matches no users (the same behavior the previous role_key binding had for
     * unresolvable roles). A lookup infrastructure failure propagates instead of masquerading
     * as an empty result.
     */
    private static String resolveRoleId(final Role role) {
        if (UtilMethods.isSet(role.getId())) {
            return role.getId();
        }
        if (UtilMethods.isSet(role.getRoleKey())) {
            try {
                final Role loaded = APILocator.getRoleAPI().loadRoleByKey(role.getRoleKey());
                if (null != loaded && UtilMethods.isSet(loaded.getId())) {
                    return loaded.getId();
                }
            } catch (final DotDataException e) {
                throw new DotRuntimeException(
                        "Unable to resolve role id for roleKey: " + role.getRoleKey(), e);
            }
        }
        return null;
    }

    /**
     * Builds the {@code ORDER BY} clause (without the keyword) for {@link #getUsersByName(String, List, int, int,
     * UserAPI.FilteringParams)}:
     * <ol>
     *     <li>No {@code orderBy}: the default expression in the requested direction (historically full name
     *     ascending, since the direction defaults to ASC).</li>
     *     <li>A key of {@link #SORTABLE_USER_FIELDS}: its template with the direction substituted; the shared
     *     sanitizer is not consulted.</li>
     *     <li>Anything else: {@link SQLUtil#sanitizeSortBy(String)} as before. A rejected term falls back to the
     *     default expression. The direction is applied exactly once: a term the sanitizer returns with its own
     *     direction -- a trailing {@code desc} or the leading-dash descending shorthand -- is honored as is, so
     *     {@code mod_date desc} no longer becomes {@code mod_date desc asc} and {@code -mod_date} becomes
     *     {@code mod_date desc} instead of the invalid {@code -mod_date asc}.</li>
     * </ol>
     *
     * @param filteringParams   The filtering params carrying {@code orderBy} and {@code orderDirection}.
     * @param defaultExpression The expression used when no valid sort field is provided.
     *
     * @return The clause to append after {@code order by}.
     */
    private static String buildOrderByClause(final UserAPI.FilteringParams filteringParams,
                                             final String defaultExpression) {
        final String direction = normalizeDirection(filteringParams.orderDirection());
        final String defaultClause = defaultExpression + StringPool.SPACE + direction;
        final String orderBy = filteringParams.orderBy();
        if (!UtilMethods.isSet(orderBy)) {
            return defaultClause;
        }
        final String template = SORTABLE_USER_FIELDS.get(orderBy.trim());
        if (null != template) {
            return String.format(template, direction);
        }
        final String sanitized = SQLUtil.sanitizeSortBy(orderBy);
        if (!UtilMethods.isSet(sanitized)) {
            return defaultClause;
        }
        // sanitizeSortBy encodes a caller-supplied direction in two shapes, and either wins over the direction
        // param: a leading "-" (descending shorthand, e.g. "-mod_date") or a trailing " desc". It never returns a
        // trailing " asc". Anything else gets the param applied exactly once.
        if (sanitized.startsWith("-")) {
            return sanitized.substring(1) + StringPool.SPACE + SQLUtil.DESC;
        }
        if (sanitized.toLowerCase().endsWith(SQLUtil._DESC)) {
            return sanitized;
        }
        return sanitized + StringPool.SPACE + direction;
    }

    /**
     * Reduces any direction spelling ({@code "DESC"}, {@code " desc"}, {@code null}) to {@link SQLUtil#ASC} or
     * {@link SQLUtil#DESC}; anything that is not {@code desc} is ascending.
     */
    private static String normalizeDirection(final String direction) {
        return UtilMethods.isSet(direction) && SQLUtil.DESC.equalsIgnoreCase(direction.trim())
                ? SQLUtil.DESC : SQLUtil.ASC;
    }

    @Override
    public List<User> getUsersByName(final String filter, final List<Role> roles, final int start,
            final int limit) throws DotDataException {
        return getUsersByName(filter, roles, start, limit, new UserAPI.FilteringParams.Builder().build());
    }

    /**
     * Returns a page of users matching the name filter, the Roles, the include flags and the account
     * status in {@link UserAPI.FilteringParams#active()}, in the order the filtering params ask for.
     * {@link #getCountUsersByName(String, List, UserAPI.FilteringParams)} applies the same criteria.
     *
     * @param filter          Text the user ID, names or email must contain, or empty for all.
     * @param roles           Roles the users must hold any of, or empty for no Role filter.
     * @param start           First row to return, or {@code -1} for the first.
     * @param limit           Maximum number of rows, or {@code -1} for no limit.
     * @param filteringParams The remaining criteria.
     *
     * @return The matching users.
     *
     * @throws DotDataException If the users cannot be read.
     */
    @Override
    public List<User> getUsersByName(final String filter, final List<Role> roles, final int start,
                                     final int limit, final UserAPI.FilteringParams filteringParams) throws DotDataException {
        final StringBuilder baseSql = new StringBuilder("select user_.userId from user_ where ");
        baseSql.append(!filteringParams.includeDefaultUser() ? "companyid <> ? AND " : StringPool.BLANK);
        baseSql.append(" userid <> 'system' ");
        baseSql.append(!filteringParams.includeAnonymousUser() ? " AND userid <> 'anonymous' " : StringPool.BLANK);

        appendRoleFilter(baseSql, roles);
        final String userFullName = DotConnect.concat(new String[]{"firstname", "' '", "lastname"});
        final String sanitizeFilter = SQLUtil.sanitizeParameter(filter);
        boolean isFilteredByName = UtilMethods.isSet(sanitizeFilter);
        if (isFilteredByName) {
            appendUserFilter(baseSql);
        }
        appendActiveFilter(baseSql, filteringParams.active());
        baseSql.append(AND_DELETE_IN_PROGRESS).append(DbConnectionFactory.getDBFalse());

        baseSql.append(" order by ").append(buildOrderByClause(filteringParams, userFullName));

        final String sql = baseSql.toString();
        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL(sql);
        Logger.debug(UserFactoryImpl.class, "::getUsersByName -> query: " + dotConnect.getSQL());
        if (!filteringParams.includeDefaultUser()) {
            dotConnect.addParam(User.DEFAULT);
        }
        addRoleFilterParams(dotConnect, roles);
        if (isFilteredByName) {
            addUserFilterParams(dotConnect, sanitizeFilter);
        }
        if (start > -1) {
            dotConnect.setStartRow(start);
        }
        if (limit > -1) {
            dotConnect.setMaxRows(limit);
        }
        final List<Map<String, Object>> results = dotConnect.loadObjectResults();
        final List<User> users = new ArrayList<>();
        for (final Map<String, Object> userData : results) {
            final String userId = userData.get(USERID_COLUMN).toString();
            final User user = this.loadUserById(userId);
            users.add(user);
            this.userCache.add(user.getUserId(), user);
        }
        return users;
    }

    @Override
    public User save(final User user) throws DotDataException, DuplicateUserException {
        if (user.getUserId() == null) {
            throw new DotRuntimeException("Can't save a user without a userId");
        } else{
            user.setModificationDate(new Date());
            final String emailAddress = user.getEmailAddress();
            if (UtilMethods.isSet(emailAddress)) {
                user.setEmailAddress(emailAddress.trim().toLowerCase());
            }

            try {
                final User oldUser = loadUserById(user.getUserId());
                if (UtilMethods.isSet(oldUser)) {
                    userCache.remove(user.getUserId());
                    return updateUser(user, oldUser);
                }
            }catch(NoSuchUserException e){
                return createUser(user);
            }
        }
        return user;
    }

    /**
     * Writes only the {@code skinid} column, which holds the user's login token id. A login JWT is
     * accepted only while its id ({@code jti}) equals this value, so a value no earlier token
     * carries rejects every login JWT issued before the call. {@link #save(User)} leaves the
     * column alone, so saving a {@link User} loaded before this call cannot put the old value back.
     * <p>
     * The user is evicted from the cache twice, under the same normalized id: right away, and again
     * once the surrounding transaction commits. Until the commit, other connections still read the
     * old value and a request on any node can cache it again; the second eviction drops that entry.
     * With no transaction open, the second eviction runs immediately.
     *
     * @throws DotDataException if {@code userId} is blank or the update fails
     */
    @Override
    public void updateRememberMeToken(final String userId, final String rememberMeToken)
            throws DotDataException {
        if (!UtilMethods.isSet(userId)) {
            throw new DotDataException("Can't change the login token id of a user without a userId");
        }
        final String id = userId.trim().toLowerCase();
        new DotConnect().setSQL("update user_ set skinid = ? where userid = ?")
                .addParam(rememberMeToken)
                .addParam(id)
                .loadResult();
        userCache.remove(id);
        HibernateUtil.addSyncCommitListener(() -> userCache.remove(id));
    }

    @Override
    public boolean clearIcqId(final String userId, final String expectedValue)
            throws DotDataException {
        if (!UtilMethods.isSet(userId)) {
            throw new DotDataException("Can't update a user without a userId");
        }
        final String id = userId.trim().toLowerCase();
        final int updated = new DotConnect().executeUpdate(
                "update user_ set icqid = '' where userid = ? and icqid = ?", id, expectedValue);
        userCache.remove(id);
        HibernateUtil.addSyncCommitListener(() -> userCache.remove(id));
        return updated > 0;
    }

    /**
     * Runs one atomic increment, so concurrent failed logins each add one. The user is evicted from the cache
     * right away and again once the surrounding transaction commits, as in
     * {@link #updateRememberMeToken(String, String)}.
     */
    @Override
    public int incrementFailedLoginAttempts(final String userId) throws DotDataException {
        final String id = storedUserId(userId);
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("update user_ set failedloginattempts = coalesce(failedloginattempts, 0) + 1"
                        + " where userid = ? returning failedloginattempts")
                .addParam(id)
                .loadObjectResults();
        evictNowAndOnCommit(id);
        return rows.isEmpty() ? 0 : ((Number) rows.get(0).get("failedloginattempts")).intValue();
    }

    /**
     * The user is evicted from the cache right away and again once the surrounding transaction commits, as in
     * {@link #updateRememberMeToken(String, String)}.
     */
    @Override
    public void resetFailedLoginAttempts(final String userId) throws DotDataException {
        final String id = storedUserId(userId);
        new DotConnect().executeUpdate("update user_ set failedloginattempts = 0 where userid = ?", id);
        evictNowAndOnCommit(id);
    }

    /**
     * The user is evicted from the cache right away and again once the surrounding transaction commits, as in
     * {@link #updateRememberMeToken(String, String)}.
     */
    @Override
    public void requirePasswordReset(final String userId) throws DotDataException {
        final String id = storedUserId(userId);
        // Bound through addParam: executeUpdate(sql, true, id) would take the true as its logException argument
        new DotConnect().setSQL("update user_ set passwordreset = ? where userid = ?")
                .addParam(true)
                .addParam(id)
                .loadResult();
        evictNowAndOnCommit(id);
    }

    /**
     * @return the user id trimmed and lower-cased, the way ids are stored
     * @throws DotDataException if {@code userId} is blank
     */
    private static String storedUserId(final String userId) throws DotDataException {
        if (!UtilMethods.isSet(userId)) {
            throw new DotDataException("Can't update a user without a userId");
        }
        return userId.trim().toLowerCase();
    }

    /**
     * Evicts the user from the cache now, and again once the surrounding transaction commits (right away when none
     * is open), so no node keeps a copy read before the commit.
     */
    private void evictNowAndOnCommit(final String id) throws DotDataException {
        userCache.remove(id);
        HibernateUtil.addSyncCommitListener(() -> userCache.remove(id));
    }

    private User createUser(final User user) throws DotDataException {

        final DotConnect dotConnect = new DotConnect();

        final StringBuilder query = new StringBuilder();

        query.append("INSERT INTO user_ (")
                .append("userid, companyid, createdate, mod_date, password_, passwordencrypted, ")
                .append("passwordexpirationdate, passwordreset, firstname, middlename, lastname, ")
                .append("nickname, male, birthday, emailaddress, smsid, aimid, icqid, msnid, ymid, ")
                .append("favoriteactivity, favoritebibleverse, favoritefood, favoritemovie, ")
                .append("favoritemusic, languageid, timezoneid, skinid, dottedskins, roundedskins, ")
                .append("greeting, resolution, refreshrate, layoutids, comments, logindate, loginip, ")
                .append("lastlogindate, lastloginip, failedloginattempts, agreedtotermsofuse, active_, ")
                .append("delete_in_progress, delete_date, additional_info) ")
                .append("VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ")
                .append("?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ")
                .append(DbConnectionFactory.isPostgres()? "? ::jsonb)": "?)");;

        dotConnect.setSQL(query.toString());
        dotConnect.addParam(user.getUserId().trim().toLowerCase());

        try {
            setDotConnectParamsForSave(dotConnect, user, true);
        } catch (JsonProcessingException e) {
            throw new DotDataException(e.getMessage(), e);
        }
        try {
            dotConnect.loadResult();
        } catch (DotDataException e) {
            Logger.debug(this, "An exception occurred while creating a user");
            throw new DotDataException("Creating a user has failed while executing the SQL due to "+ e.getMessage(), e);
        }
        return user;
    }

    private User updateUser(final User user, final User oldUser) throws DotDataException {

        if (!oldUser.getEmailAddress().equals(user.getEmailAddress())) {
            User emailUser = null;
            try {
                emailUser = loadByUserEmail(user.getEmailAddress());
            } catch (Exception e) {
            }
            if (emailUser != null) {
                throw new DuplicateUserException("User already exists with this email");
            }
        }
        user.setModified(true);

        final DotConnect dotConnect = new DotConnect();

        final StringBuilder query = new StringBuilder();
        query.append("update user_ set companyid=?, createdate=?, mod_date=?, password_=?, ")
                .append("passwordencrypted=?, passwordexpirationdate=?, passwordreset=?, firstname=?, ")
                .append("middlename=?, lastname=?, nickname=?, male=?, birthday=?, emailaddress=?, ")
                .append("smsid=?, aimid=?, icqid=?, msnid=?, ymid=?, favoriteactivity=?, ")
                .append("favoritebibleverse=?, favoritefood=?, favoritemovie=?, favoritemusic=?, ")
                .append("languageid=?, timezoneid=?, dottedskins=?, roundedskins=?, ")
                .append("greeting=?, resolution=?, refreshrate=?, layoutids=?, comments=?, ")
                .append("logindate=?, loginip=?, lastlogindate=?, lastloginip=?, ")
                .append("failedloginattempts=?, agreedtotermsofuse=?, active_=?, ")
                .append("delete_in_progress=?, delete_date=?, ")
                .append(DbConnectionFactory.isPostgres()? "additional_info=? ::jsonb ": "additional_info=? ")
                .append("where userid = ?");

        dotConnect.setSQL(query.toString());

        try {
            setDotConnectParamsForSave(dotConnect, user, false);
        } catch (JsonProcessingException e) {
            throw new DotDataException(e.getMessage(), e);
        }

        dotConnect.addParam(user.getUserId().trim().toLowerCase());
        try {
            dotConnect.loadResult();
        } catch (DotDataException e) {
            Logger.debug(this, "An exception occurred while updating a user");
            throw new DotDataException("Updating a user has failed while executing the SQL due to "+ e.getMessage(), e);
        }

        return user;
    }

    /**
     * Adds the user's column values, in the column order of the insert and update statements.
     *
     * @param dotConnect          the statement to add the values to
     * @param user                the user whose values are written
     * @param withRememberMeToken whether to include {@code skinid}, the login token id; only the
     *                            insert writes it, later changes go through
     *                            {@link #updateRememberMeToken(String, String)}
     */
    private void setDotConnectParamsForSave(final DotConnect dotConnect, final User user,
            final boolean withRememberMeToken) throws JsonProcessingException {

        dotConnect.addParam(user.getCompanyId()).addParam(user.getCreateDate())
                .addParam(user.getModificationDate()).addParam(user.getPassword()).addParam(user.getPasswordEncrypted())
                .addParam(user.getPasswordExpirationDate()).addParam(user.getPasswordReset())
                .addParam(user.getFirstName()).addParam(user.getMiddleName()).addParam(user.getLastName())
                .addParam(user.getNickName()).addParam(user.getMale()).addParam(user.getBirthday())
                .addParam(user.getEmailAddress()).addParam(user.getSmsId()).addParam(user.getAimId())
                .addParam(user.getIcqId()).addParam(user.getMsnId()).addParam(user.getYmId())
                .addParam(user.getFavoriteActivity()).addParam(user.getFavoriteBibleVerse())
                .addParam(user.getFavoriteFood()).addParam(user.getFavoriteMovie())
                .addParam(user.getFavoriteMusic()).addParam(user.getLanguageId()).addParam(user.getTimeZoneId());
        if (withRememberMeToken) {
            dotConnect.addParam(user.getRememberMeToken());
        }
        dotConnect.addParam(user.getDottedSkins()).addParam(user.getRoundedSkins())
                .addParam(user.getGreeting()).addParam(user.getResolution()).addParam(user.getRefreshRate())
                .addParam(user.getLayoutIds()).addParam(user.getComments()).addParam(user.getLoginDate())
                .addParam(user.getLoginIP()).addParam(user.getLastLoginDate()).addParam(user.getLastLoginIP())
                .addParam(user.getFailedLoginAttempts()).addParam(user.getAgreedToTermsOfUse())
                .addParam(user.getActive()).addParam(user.getDeleteInProgress()).addParam(user.getDeleteDate())
                .addParam(user.getAdditionalInfo()!=null ? mapper.writeValueAsString(user.getAdditionalInfo()): "{}");
    }

    @Override
    public boolean userExistsWithEmail(final String email) throws DotDataException {

        User user;
        try {
            user = loadByUserEmail(email);
        } catch (Exception e) {
            throw new DotDataException(e.getMessage(), e);
        }
        if (UtilMethods.isSet(user)) {
            userCache.add(user.getUserId(), user);
            return true;
        }
        return false;
    }

    @Override
    public long getCountUsersByNameOrEmail(String filter) {
        filter = (UtilMethods.isSet(filter) ? filter.toLowerCase() : "");
        filter = SQLUtil.sanitizeParameter(filter);
        StringBuilder sql = new StringBuilder("select count(*) as count from user_ where ");
        sql.append("(lower(firstName) like '%");
        sql.append(filter);
        sql.append("%' or lower(lastName) like '%");
        sql.append(filter);
        sql.append("%' or ");
        sql.append("lower(emailAddress) like '%");
        sql.append(filter);
        sql.append("%' or ");
        sql.append(DotConnect.concat(new String[]{"lower(firstName)", "' '", "lower(lastName)"}));
        sql.append(" like '%");
        sql.append(filter);
        sql.append("%')");
        sql.append(AND_DELETE_IN_PROGRESS);
        sql.append(DbConnectionFactory.getDBFalse());

        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL(sql.toString());
        return dotConnect.getInt("count");
    }

    @Override
    public List<User> getUsersByNameOrEmail(String filter, int page, final int pageSize)
            throws DotDataException {
        final List users = new ArrayList(pageSize);
        if (page == 0) {
            page = 1;
        }
        final int bottom = ((page - 1) * pageSize);
        final int top = (page * pageSize);
        filter = (UtilMethods.isSet(filter) ? filter.toLowerCase() : "");
        filter = SQLUtil.sanitizeParameter(filter);
        StringBuilder sql = new StringBuilder(
                "select userid from user_ where (lower(userid) like '%");
        sql.append(filter);
        sql.append("%' or lower(firstName) like '%");
        sql.append(filter);
        sql.append("%' or lower(lastName) like '%");
        sql.append(filter);
        sql.append("%' or lower(emailAddress) like '%");
        sql.append(filter);
        sql.append("%' ");
        sql.append(" or ");
        sql.append(DotConnect.concat(new String[]{"lower(firstName)", "' '", "lower(lastName)"}));
        sql.append(" like '%");
        sql.append(filter);
        sql.append("%') AND userid <> 'system' ");
        sql.append(AND_DELETE_IN_PROGRESS);
        sql.append(DbConnectionFactory.getDBFalse());
        sql.append(" order by firstName asc,lastname asc");

        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL(sql.toString());
        dotConnect.setMaxRows(top);
        List results = dotConnect.getResults();

        final int lenght = results.size();
        for (int i = 0; i < lenght; i++) {
            if (i >= bottom) {
                if (i < top) {
                    final Map hash = (HashMap) results.get(i);
                    String userId = (String) hash.get(USERID_COLUMN);
                    users.add(loadUserById(userId));
                } else {
                    break;
                }
            }
        }
        return users;
    }

    @Override
    public long getCountUsersByNameOrEmailOrUserID(String filter) throws DotDataException {
        return getCountUsersByNameOrEmailOrUserID(filter, true);
    }

    @Override
    public long getCountUsersByNameOrEmailOrUserID(String filter, boolean includeAnonymous)
            throws DotDataException {
        return getCountUsersByNameOrEmailOrUserID(filter, true, true);
    }


    @Override
    public long getCountUsersByNameOrEmailOrUserID(String filter, boolean includeAnonymous,
            boolean includeDefault) throws DotDataException {
        return getCountUsersByNameOrEmailOrUserID(filter, true, true, null);
    }


    @Override
    public long getCountUsersByNameOrEmailOrUserID(String filter, final boolean includeAnonymous,
            final boolean includeDefault, final String roleId)
            throws DotDataException {
        filter = (UtilMethods.isSet(filter) ? "%" + filter.toLowerCase() + "%" : null);

        final DotConnect dotConnect = new DotConnect();
        final StringBuilder sql = new StringBuilder("select count(*) as count from user_ ");
        if (roleId != null) {
            sql.append(", users_cms_roles ");
        }

        sql.append(" where 1=1 ");
        if (filter != null) {
            sql.append(
                    " AND (lower(userid) like ? or lower(firstName) like ? or lower(lastName) like ? or lower(emailAddress) like ?) ");
        }
        sql.append(" AND userid <> 'system' ");
        sql.append(((!includeAnonymous) ? "AND userid <> 'anonymous'" : " "));
        sql.append(((!includeDefault) ? "AND userid <> 'dotcms.org.default'" : " "));
        sql.append(AND_DELETE_IN_PROGRESS);
        sql.append(DbConnectionFactory.getDBFalse());
        if (roleId != null) {
            sql.append(" AND role_id = ? ");
            sql.append(" AND users_cms_roles.user_id=user_.userid ");

        }

        dotConnect.setSQL(sql.toString());
        if (filter != null) {
            dotConnect.addParam(filter);
            dotConnect.addParam(filter);
            dotConnect.addParam(filter);
            dotConnect.addParam(filter);
        }
        if (roleId != null) {
            dotConnect.addParam(roleId);
        }

        return dotConnect.getInt("count");
    }

    @Override
    public List<User> getUsersByNameOrEmailOrUserID(String filter, int page, int pageSize)
            throws DotDataException {
        return getUsersByNameOrEmailOrUserID(filter, page, pageSize, true);
    }

    @Override
    public List<User> getUsersByNameOrEmailOrUserID(String filter, int page, int pageSize,
            boolean includeAnonymous) throws DotDataException {
        return getUsersByNameOrEmailOrUserID(filter, page, pageSize, includeAnonymous, true);
    }

    @Override
    public List<User> getUsersByNameOrEmailOrUserID(String filter, int page,
            int pageSize, boolean includeAnonymous, boolean includeDefault)
            throws DotDataException {
        return getUsersByNameOrEmailOrUserID(filter, page, pageSize, includeAnonymous,
                includeDefault, null);

    }

    @Override
    public List<User> getUsersByNameOrEmailOrUserID(String filter, int page,
            final int pageSize, final boolean includeAnonymous, final boolean includeDefault, final String roleId)
            throws DotDataException {

        final List<User> users = new ArrayList<>(pageSize);

        if (page == 0) {
            page = 1;
        }
        final int bottom = ((page - 1) * pageSize);
        final int top = (page * pageSize);
        filter = (UtilMethods.isSet(filter) ? "%" + filter.toLowerCase() + "%" : null);

        final DotConnect dotConnect = new DotConnect();
        final StringBuilder sql = new StringBuilder("select userid from user_ ");
        if (roleId != null) {
            sql.append(", users_cms_roles ");
        }

        sql.append(" where 1=1 ");
        if (filter != null) {
            sql.append(
                    " AND (lower(userid) like ? or lower(firstName) like ? or lower(lastName) like ? or lower(emailAddress) like ?) ");
        }
        sql.append(" AND userid <> 'system' ");
        sql.append(((!includeAnonymous) ? " AND userid <> 'anonymous'" : " "));
        sql.append(((!includeDefault) ? " AND userid <> 'dotcms.org.default'" : " "));
        sql.append(AND_DELETE_IN_PROGRESS);
        sql.append(DbConnectionFactory.getDBFalse());
        if (roleId != null) {
            sql.append(" AND role_id = ? ");
            sql.append(" AND users_cms_roles.user_id=user_.userid ");
        }

        sql.append(" order by firstName asc,lastname asc");
        dotConnect.setSQL(sql.toString());
        if (filter != null) {
            dotConnect.addParam(filter);
            dotConnect.addParam(filter);
            dotConnect.addParam(filter);
            dotConnect.addParam(filter);
        }
        if (roleId != null) {
            dotConnect.addParam(roleId);
        }

        dotConnect.setMaxRows(top);

        final List<?> results = dotConnect.loadResults();
        final int lenght = results.size();
        for (int i = 0; i < lenght; i++) {
            if (i >= bottom) {
                if (i < top) {
                    final Map<String, Object> hash = (HashMap) results.get(i);
                    final String userId = (String) hash.get(USERID_COLUMN);
                    users.add(loadUserById(userId));
                } else {
                    break;
                }
            }
        }
        return users;
    }


    @Override
    public List<User> getUnDeletedUsers() throws DotDataException {

        final List<User> users = new ArrayList();
        final Calendar calendar = Calendar.getInstance();
        final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

        //By default, the filter searches by registers whose delete_date value is less equals than 24 hours
        calendar.add(Calendar.HOUR, Config.getIntProperty("CLEAN_UNDELETED_USERS_INTERVAL", -25));

        final StringBuilder sql = new StringBuilder("select userid from user_ where ");

        sql.append("delete_in_progress = ");
        sql.append(DbConnectionFactory.getDBTrue());

        if (DbConnectionFactory.isOracle()) {
            sql.append(" and delete_date<=to_date('");
            sql.append(format.format(calendar.getTime()));
            sql.append("', 'YYYY-MM-DD HH24:MI:SS')");
        } else {
            sql.append(" and delete_date<='");
            sql.append(format.format(calendar.getTime()));
            sql.append("'");
        }

        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL(sql.toString());

        final List results = dotConnect.loadResults();

        for (int i = 0; i < results.size(); i++) {
            HashMap hash = (HashMap) results.get(i);
            String userId = (String) hash.get(USERID_COLUMN);
            users.add(loadUserById(userId));
        }
        return users;
    }

    @Override
    public List<String> getUsersIdsByCreationDate(final Date filterDate, int start, int limit)
            throws DotDataException {

        final DotConnect dotConnect = new DotConnect();
        //Build the sql query
        final StringBuffer
                query =
                new StringBuffer(
                        "SELECT user_.userId FROM user_ WHERE companyid <> ? AND userid <> 'system' ");
        if (UtilMethods.isSet(filterDate)) {
            query.append(" AND createdate >= ?");
        }

        query.append(AND_DELETE_IN_PROGRESS);
        query.append(DbConnectionFactory.getDBFalse());

        query.append(" ORDER BY firstName ASC, lastname ASC");
        dotConnect.setSQL(query.toString());
        Logger.debug(UserFactoryImpl.class,
                "::getUsersByCreationDate -> query: " + dotConnect.getSQL());

        //Add the required params
        dotConnect.addParam(User.DEFAULT);
        if (UtilMethods.isSet(filterDate)) {
            dotConnect.addParam(filterDate);
        }

        //Load the results
        if (start > -1) {
            dotConnect.setStartRow(start);
        }
        if (limit > -1) {
            dotConnect.setMaxRows(limit);
        }

        final List<Map<String, Object>> results = dotConnect.loadResults();

        final List<String> ids = new ArrayList<>();
        for (final Map<String, Object> hash : results) {
            final String userId = (String) hash.get(USERID_COLUMN);
            ids.add(userId);
        }
        return ids;
    }

    @Override
    public String getUserIdByToken(final String token) throws DotDataException {

        final DotConnect dotConnect = new DotConnect();
        //Build the sql query
        final StringBuffer
                query =
                new StringBuffer(
                        "SELECT user_.userId FROM user_ WHERE icqid = ? ");

        dotConnect.setSQL(query.toString());

        //Add the required params
        dotConnect.addParam(token);


        final List<Map<String, Object>> results = dotConnect.loadResults();

        if(results.isEmpty()) {
            return null;
        }else {
            return (String) results.get(0).get(USERID_COLUMN);
        }
    }

    @Override
    public void delete(final User userToDelete) throws DotDataException {
        userCache.remove(userToDelete.getUserId());
        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL("delete from user_ where userid = ?");
        dotConnect.addParam(userToDelete.getUserId());
        dotConnect.loadResult();
        // Login lockout state (see com.dotcms.auth.LoginLockout) belongs to the user and goes with them
        new DotConnect().setSQL("delete from login_lockout where user_id = ?")
                .addParam(userToDelete.getUserId()).loadResult();
    }
}
