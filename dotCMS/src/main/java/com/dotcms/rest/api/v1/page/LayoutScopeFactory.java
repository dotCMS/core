package com.dotcms.rest.api.v1.page;

import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.portlets.templates.design.bean.LayoutChanges.ContainerChanged;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Reads which pages a template's layout affects. It asks the database and not the search index, and
 * applies no permissions: a layout change reaches every page on the template, whoever makes it.
 */
class LayoutScopeFactory {

    /**
     * Pages whose working or live version uses the template. The live version counts on its own because
     * visitors keep seeing it when a draft moves to another template.
     */
    private static final String PAGES_BY_TEMPLATE =
            "SELECT DISTINCT cvi.identifier, cvi.variant_id, cvi.deleted "
                    + "FROM contentlet c "
                    + "INNER JOIN structure s ON s.inode = c.structure_inode AND s.structuretype = ? "
                    + "INNER JOIN contentlet_version_info cvi ON cvi.identifier = c.identifier "
                    + "AND c.inode IN (cvi.working_inode, cvi.live_inode) "
                    + "WHERE c.contentlet_as_json->'fields'->'template'->>'value' = ?";

    /**
     * Finds every page that uses a template, in any language, by the variant in which it does.
     *
     * @param templateId identifier of the template
     * @return the identifiers of the pages, archived ones included, by variant name
     * @throws DotDataException if the database cannot be read
     */
    Map<String, Set<String>> findPagesByVariant(final String templateId) throws DotDataException {
        return new DotConnect().setSQL(PAGES_BY_TEMPLATE)
                .addParam(BaseContentType.HTMLPAGE.getType())
                .addParam(templateId)
                .loadObjectResults().stream()
                .collect(Collectors.groupingBy(row -> (String) row.get("variant_id"),
                        Collectors.mapping(row -> (String) row.get("identifier"), Collectors.toSet())));
    }

    /**
     * Counts the pages that use a template. A page counts once, whatever its languages and variants, and
     * archived pages do not count.
     *
     * @param templateId identifier of the template
     * @return the number of pages
     * @throws DotDataException if the database cannot be read
     */
    int countPages(final String templateId) throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("SELECT COUNT(DISTINCT identifier) AS pages FROM (" + PAGES_BY_TEMPLATE
                        + " AND cvi.deleted = false) pages_on_template")
                .addParam(BaseContentType.HTMLPAGE.getType())
                .addParam(templateId)
                .loadObjectResults();
        return ((Number) rows.get(0).get("pages")).intValue();
    }

    /**
     * Counts the content in some Container instances of one page, in one variant.
     *
     * @param pageId      identifier of the page
     * @param variantName name of the variant
     * @param containers  the Container instances
     * @return the number of pages, 0 or 1, and of content items
     * @throws DotDataException if the database cannot be read
     */
    LayoutImpactView countContentOnPage(final String pageId, final String variantName,
            final Collection<ContainerChanged> containers) throws DotDataException {
        return countContent("mt.parent1 = ? AND mt.variant_id = ?", List.of(pageId, variantName), containers);
    }

    /**
     * Counts the content in some Container instances of every page that uses a template.
     *
     * @param templateId identifier of the template
     * @param containers the Container instances
     * @return the number of pages with content there, and of content items
     * @throws DotDataException if the database cannot be read
     */
    LayoutImpactView countContentOnEveryPage(final String templateId,
            final Collection<ContainerChanged> containers) throws DotDataException {
        return countContent("(mt.parent1, mt.variant_id) IN (SELECT identifier, variant_id FROM ("
                        + PAGES_BY_TEMPLATE + " AND cvi.deleted = false) pages_on_template)",
                List.of(BaseContentType.HTMLPAGE.getType(), templateId), containers);
    }

    /** Counts content placed in the Container instances, on the pages that the given condition selects. */
    private LayoutImpactView countContent(final String pages, final List<Object> pageParams,
            final Collection<ContainerChanged> containers) throws DotDataException {
        if (containers.isEmpty()) {
            return new LayoutImpactView(0, 0);
        }

        final String instances = containers.stream()
                .map(container -> "(mt.parent2 = ? AND mt.relation_type = ?)")
                .collect(Collectors.joining(" OR "));
        final List<Object> params = new ArrayList<>(pageParams);
        containers.forEach(container -> {
            params.add(container.getContainerId());
            params.add(container.getOldInstanceId());
        });

        final DotConnect query = new DotConnect().setSQL("SELECT COUNT(DISTINCT mt.parent1) AS pages, "
                + "COUNT(DISTINCT mt.child) AS contents FROM multi_tree mt WHERE " + pages
                + " AND (" + instances + ")");
        params.forEach(query::addParam);
        final Map<String, Object> row = query.loadObjectResults().get(0);
        return new LayoutImpactView(((Number) row.get("pages")).intValue(),
                ((Number) row.get("contents")).intValue());
    }

    /**
     * Gets the inode of a template's working version, and keeps other saves of the template waiting until
     * the current transaction ends. Without the lock, two people saving at once could both pass the check
     * that nobody changed the template.
     *
     * @param templateId identifier of the template
     * @return the inode, or empty if there is no such template
     * @throws DotDataException if the database cannot be read
     */
    Optional<String> lockWorkingInode(final String templateId) throws DotDataException {
        return new DotConnect()
                .setSQL("SELECT working_inode FROM template_version_info WHERE identifier = ? FOR UPDATE")
                .addParam(templateId)
                .loadObjectResults().stream()
                .findFirst()
                .map(row -> (String) row.get("working_inode"));
    }
}
