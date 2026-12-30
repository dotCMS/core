package com.dotcms.rendering.velocity.viewtools;

import com.dotcms.content.index.SearchAPI;
import com.dotcms.content.index.domain.ContentSearchResponse;
import com.dotcms.content.index.domain.ContentSearchResults;

import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PageMode;
import com.dotcms.rendering.velocity.viewtools.content.ContentMap;


import java.util.ArrayList;
import java.util.List;

import javax.servlet.http.HttpServletRequest;

import org.apache.velocity.context.Context;
import org.apache.velocity.tools.view.context.ViewContext;
import org.apache.velocity.tools.view.tools.ViewTool;

import com.liferay.portal.model.User;

// ES-DECOMMISSION: the deprecated esSearch / esRaw bridge methods return Elasticsearch types on the
// old path (Phases 0-1). At the R7 cutover remove only that old-path branch, which calls
// ContentletAPI.esSearch / esSearchRaw; the Velocity methods themselves stay, always served by the
// neutral search, so existing templates keep working.
public class ESContentTool implements ViewTool {

	private HttpServletRequest req;
	private User user = null;
	private Context context;
	private Host currentHost;
    private PageMode mode;

	@Override
	public void init(Object initData) {
		this.context = ((ViewContext) initData).getVelocityContext();
		this.req = ((ViewContext) initData).getRequest();

		mode = PageMode.get(this.req);
		user = getUser(req);

		try{
			this.currentHost = WebAPILocator.getHostWebAPI().getCurrentHost(req);
		}catch(Exception e){
			Logger.error(this, "Error finding current host", e);
		}
	}

	/**
	 * Velocity {@code $estool.search(...)}: runs the query and returns DB-loaded contentlets as
	 * {@link ContentMap}s, plus the aggregation tree via {@code $results.aggregations}.
	 *
	 * <p>This path <b>lowercases the whole query</b> before executing it, so a mixed-case field name
	 * such as {@code contentType} still resolves to the physical index field {@code contenttype}.
	 * {@link #raw(String)} applies the same normalization, so both behave consistently.</p>
	 */
	public ContentSearchResults<ContentMap> search(final String esQuery) throws DotSecurityException, DotDataException {
		final SearchAPI searchAPI = APILocator.getSearchAPI();
		final ContentSearchResults<Contentlet> cons = searchAPI.search(esQuery, mode.showLive, user, true);
		final List<ContentMap> maps = new ArrayList<>();

		for (final Contentlet con : cons) {
			maps.add(new ContentMap(con, user, !mode.showLive, currentHost, context));
		}

		return new ContentSearchResults<>(cons.getResponse(), maps);
	}

	/**
	 * Velocity {@code $estool.raw(...)}: runs the query and returns the index response directly
	 * (aggregation tree + index hits) <b>without</b> loading contentlets from the DB — the right
	 * choice for analytics/aggregation templates.
	 *
	 * <p><b>Query normalization:</b> like {@link #search(String)}, this path lowercases the whole
	 * query before executing it, so a mixed-case field such as {@code "field":"contentType"} resolves
	 * to the physical lower-case index field {@code contenttype}. The folding also lowercases query
	 * values, so neither {@code raw} nor {@code search} supports case-sensitive exact matches.</p>
	 */
	public ContentSearchResponse raw(final String esQuery) throws DotSecurityException, DotDataException {
		return APILocator.getSearchAPI().searchRaw(esQuery, mode.showLive, user, true);
	}

	/**
	 * Velocity {@code $estool.esSearch(...)}, kept for templates written against Elasticsearch.
	 *
	 * <p>Who answers depends on the migration phase (see {@link LegacyEsSearchRouting}): the old
	 * Elasticsearch path in Phases 0 and 1, the vendor-neutral search from Phase 2 on, or whenever
	 * {@code FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_COMPAT} turns it on. Either way the template
	 * syntax keeps working: the neutral results answer the same member names
	 * ({@code $r.totalResults}, {@code $r.count}, {@code $r.hits}, {@code $r.aggregations},
	 * {@code $r.suggestions}, ...), and each element is still a {@link Contentlet}, not a
	 * {@link ContentMap}, so {@code $item.map.fieldName} still resolves.</p>
	 *
	 * <p>The neutral path goes through {@link com.dotmarketing.portlets.contentlet.business.ContentletAPI#search},
	 * so the same license handling as the old method applies. Plugin hooks are not the same: this
	 * path runs the {@code search} pre- and post-hooks, not the deprecated {@code esSearch} ones, so a
	 * plugin that watches these calls must implement {@code search}. In Phase 2 a
	 * read that fails on OpenSearch is retried on Elasticsearch.</p>
	 *
	 * @param esQuery the Elasticsearch query, as JSON
	 * @return the Elasticsearch {@code ESSearchResults} on the old path, or the neutral
	 *         {@link ContentSearchResults} of {@link Contentlet}s
	 * @throws DotSecurityException if the current {@link User} cannot run the search
	 * @throws DotDataException if the search fails
	 * @deprecated Bridged so existing templates keep working in every migration phase,
 *             Phase 3 included. It is not being removed from the Velocity layer for now;
 *             use {@link #search(String)} for new code.
	 */
	@Deprecated(forRemoval = true)
	@SuppressWarnings("deprecation")
	public Object esSearch(final String esQuery) throws DotSecurityException, DotDataException {
		if (LegacyEsSearchRouting.useNeutralSearch()) {
			return APILocator.getContentletAPI().search(esQuery, mode.showLive, user, true).withLegacyBucketKeys();
		}
		return APILocator.getContentletAPI().esSearch(esQuery, mode.showLive, user, true);
	}

	/**
	 * Velocity {@code $estool.esRaw(...)}, kept for templates written against Elasticsearch.
	 *
	 * <p>Routed like {@link #esSearch(String)}. On the neutral path the response answers the
	 * Elasticsearch member names templates use ({@code $r.took}, {@code $r.hits.totalHits},
	 * {@code $hit.version}, {@code $r.aggregations.asMap}, {@code $r.suggest.getSuggestion(...)},
	 * ...), and printing it whole gives Elasticsearch-shaped JSON. A member with no neutral
	 * counterpart renders as any unresolved reference does and logs a rate-limited warning.</p>
	 *
	 * <p>Like {@link #raw(String)}, the query is lowercased before execution, on both paths.</p>
	 *
	 * @param esQuery the Elasticsearch query, as JSON
	 * @return the Elasticsearch {@code SearchResponse} on the old path, or the neutral
	 *         {@link ContentSearchResponse}
	 * @throws DotSecurityException if the current {@link User} cannot run the search
	 * @throws DotDataException if the search fails
	 * @deprecated Bridged so existing templates keep working in every migration phase,
 *             Phase 3 included. It is not being removed from the Velocity layer for now;
 *             use {@link #raw(String)} for new code.
	 */
	@Deprecated(forRemoval = true)
	@SuppressWarnings("deprecation")
	public Object esRaw(final String esQuery) throws DotSecurityException, DotDataException {
		if (LegacyEsSearchRouting.useNeutralSearch()) {
			return APILocator.getContentletAPI().searchRaw(esQuery, mode.showLive, user, true).withLegacyBucketKeys();
		}
		return APILocator.getContentletAPI().esSearchRaw(esQuery, mode.showLive, user, true);
	}

}
