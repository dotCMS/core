package com.dotcms.graphql.datafetcher;

import static com.dotcms.graphql.business.GraphqlAPIImpl.TYPES_AND_FIELDS_VALID_NAME_REGEX;
import static com.dotcms.graphql.util.TypeUtil.BASE_TYPE_SUFFIX;

import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.graphql.DotGraphQLContext;
import com.dotcms.graphql.util.TypeUtil;
import com.dotcms.util.ContentSearchLimit;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.transform.DotContentletTransformer;
import com.dotmarketing.portlets.contentlet.transform.DotTransformerBuilder;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.PaginatedContentList;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.GraphQLFieldDefinition;
import java.util.List;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;

public class ContentletDataFetcher implements DataFetcher<List<Contentlet>> {

    /**
     * Runs the content search behind the {@code search} field and the content type collection
     * fields, for the user in the GraphQL context. The requested {@code limit} (100 when not given)
     * is capped by {@link ContentSearchLimit}. A back-end user who is not an administrator searches
     * in the page mode of the request, as with the REST content endpoints: in the default mode only
     * the content the user may see through its own roles, and in live mode only live versions.
     *
     * @param environment the GraphQL environment holding the query arguments and the context
     * @return the matching {@link Contentlet}s, transformed for GraphQL
     * @throws Exception if the search fails
     */
    @Override
    public List<Contentlet> get(final DataFetchingEnvironment environment) throws Exception {
        try {
            final User user = ((DotGraphQLContext) environment.getContext()).getUser();

            // A caller that cannot name its own variant reads the default one: its variant terms
            // are replaced by the default one here, so a query that named a variant answers with
            // the default version of that content rather than answering empty.
            String query = WebAPILocator.getVariantWebAPI().scopeQueryToDefaultVariant(
                    UtilMethods.isSet((String) environment.getArgument("query"))
                            ? environment.getArgument("query")
                            : "",
                    user);

            final var isPageSet = environment.getArgument("page") != null;

            final Integer requestedLimit = environment.getArgument("limit") != null ?
                    environment.getArgument("limit") : 100;
            final int limit = ContentSearchLimit.cap(requestedLimit);
            final String sortBy = environment.getArgument("sortBy");
            Integer offset = environment.getArgument("offset") != null ?
                    environment.getArgument("offset") : 0;
            Integer page = environment.getArgument("page") != null ?
                    environment.getArgument("page") : 1;

            final String queriedFieldName = environment.getField().getName();

            if(!queriedFieldName.equals("search")) {
                final boolean isBaseType = isBaseType(environment.getFieldDefinition());

                if(isBaseType) {
                    String typeName = TypeUtil.singularizeBaseTypeCollectionName(queriedFieldName);
                    query = "+baseType:" + BaseContentType.getBaseContentType(typeName.toUpperCase()).ordinal() + " " + query;
                } else {
                    query = "+contentType:" + TypeUtil.singularizeCollectionName(queriedFieldName) + " " + query;
                }
            }

            // A back-end user who is not an administrator follows the page mode of the request,
            // as the REST content endpoints do: the anonymous role's grants count only in a mode
            // that respects them, and such a mode shows live versions only. Every other caller
            // keeps the front-end rules, under which the search layer already shows live
            // versions only, and an administrator is not filtered at all.
            boolean respectFrontendRoles = true;
            if (isBackEndUserNotAdmin(user)) {
                final PageMode mode = pageModeOf(
                        ((DotGraphQLContext) environment.getContext()).getHttpServletRequest());
                respectFrontendRoles = mode.respectAnonPerms;
                if (mode.showLive) {
                    // Prepended, so a trailing backslash in the caller's query cannot reach it
                    query = "+live:true " + query;
                }
            }

            Logger.debug(this, "Fetching contentlets for query: " + query);

            final PaginatedContentList<Contentlet> searchResults;
            if (isPageSet) {
                searchResults = APILocator.getContentletAPI().searchPaginatedByPage(
                        query, limit, page, sortBy, user, respectFrontendRoles
                );
            } else {
                searchResults = APILocator.getContentletAPI().searchPaginated(
                        query, limit, offset, sortBy, user, respectFrontendRoles
                );
            }

            // filter out content whose content types don't stick to GraphQL naming convention
            final List<Contentlet> filteredContentletList = searchResults.stream()
                .filter(contentlet -> contentlet.getContentType().variable().matches(TYPES_AND_FIELDS_VALID_NAME_REGEX))
                .collect(Collectors.toList());

            ((DotGraphQLContext) environment.getContext()).addFieldCount(queriedFieldName,
                    filteredContentletList.size());

            // Set pagination data
            ((DotGraphQLContext) environment.getContext()).addFieldPagination(
                    queriedFieldName, filteredContentletList.size(), searchResults
            );

            final DotContentletTransformer transformer = new DotTransformerBuilder()
                    .graphQLDataFetchOptions().content(filteredContentletList).build();
            return transformer.hydrate();
        } catch (Exception e) {
            Logger.error(this, e.getMessage(), e);
            throw e;
        }
    }

    /**
     * Tells whether the caller is a back-end user without the administrator role: the only
     * caller whose search follows the page mode of the request.
     *
     * @param user the caller, or {@code null}
     * @return {@code true} for a back-end user who is not an administrator
     */
    private static boolean isBackEndUserNotAdmin(final User user) {
        return null != user && user.isBackendUser() && !user.isAdmin();
    }

    /**
     * Returns the page mode of the GraphQL request, the same one the REST content endpoints use.
     * A query run without an HTTP request, such as one run from server-side code, is in live mode.
     *
     * @param request the HTTP request of the GraphQL call, or {@code null}
     * @return the page mode to search in
     */
    private static PageMode pageModeOf(final HttpServletRequest request) {
        return null == request ? PageMode.LIVE : PageMode.get(request);
    }

    /**
     * Tells whether a collection field lists the content of a base type rather than of a single
     * content type.
     *
     * @param fieldDefinition the definition of the queried field
     * @return {@code true} when the field is a base-type collection
     */
    private boolean isBaseType(final GraphQLFieldDefinition fieldDefinition) {
        return UtilMethods.isSet(fieldDefinition.getDescription())
            && fieldDefinition.getDescription().equals(BASE_TYPE_SUFFIX);
    }

}
