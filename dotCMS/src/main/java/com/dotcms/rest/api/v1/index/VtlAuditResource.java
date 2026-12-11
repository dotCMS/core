package com.dotcms.rest.api.v1.index;

import com.dotcms.content.index.migration.vtl.AuditRequest;
import com.dotcms.content.index.migration.vtl.Store;
import com.dotcms.content.index.migration.vtl.VtlAuditService;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotmarketing.util.UtilMethods;
import com.google.common.annotations.VisibleForTesting;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.BadRequestException;
import javax.ws.rs.DefaultValue;
import javax.ws.rs.ForbiddenException;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

/**
 * Internal, role-gated audit of the Velocity code that still calls the deprecated
 * {@code $estool.esSearch} and {@code $estool.esRaw} (issue #37520). It reads templates,
 * containers, file assets, DotAssets, content type fields and workflow step parameters, and
 * reports each call by location, rule and whether it can be rewritten mechanically. Read-only: it
 * never renders, saves or publishes anything, and the report never carries the code itself.
 *
 * <p><strong>Not public.</strong> Like {@link MigrationReadinessResource}, the class is
 * {@link Hidden} and every call requires a back-end user who is a CMS administrator and also holds
 * the migration support role ({@link MigrationSupportAccess}); anyone else gets a 403 before
 * anything is read.</p>
 */
@Path("/v1/index/migration/velocity")
@Hidden
public class VtlAuditResource {

    private final VtlAuditService auditService;

    /** Audits through the default {@link VtlAuditService}. */
    public VtlAuditResource() {
        this(new VtlAuditService());
    }

    /**
     * @param auditService the service that reads the stores and builds the report
     */
    @VisibleForTesting
    VtlAuditResource(final VtlAuditService auditService) {
        this.auditService = auditService;
    }

    /**
     * Returns the audit report. Requires a CMS administrator who also holds the migration support
     * role; the access check runs before the parameters are read, so a refused caller learns
     * nothing about them.
     *
     * @param request              the HTTP request
     * @param response             the HTTP response
     * @param stores               the stores to read, by name; every store when none is given
     * @param lockedOnly           report only objects that someone has locked
     * @param includeInformational also report informational findings, such as calls in comments
     * @return 200 with the report, unwrapped
     * @throws BadRequestException when a store name is not one of {@link Store}
     * @throws ForbiddenException  when the user is not a migration support user
     */
    @GET
    @Path("/findings")
    @NoCache
    @Hidden
    @Operation(
        operationId = "getVtlAudit",
        summary = "Audit Velocity code for deprecated $estool.esSearch/esRaw (internal, role-gated)",
        description =
            "Read-only report of every Velocity call to the deprecated `$estool.esSearch` and "
            + "`$estool.esRaw`, read from templates, containers, file assets, DotAssets, content "
            + "type fields and workflow step parameters. Restricted to CMS admins holding the "
            + "migration support role (403 otherwise). Returns `generatedAt`, `totals`, "
            + "`noEquivalentUsage` (members with no equivalent in the new API, with how often each "
            + "is used) and `findings`, each one located by store, object, field, version, line "
            + "and column, with its rule and classification (AUTO_REWRITABLE, MANUAL, "
            + "INFORMATIONAL, UNRESOLVED_INCLUDE). The report never contains the code itself.",
        tags = {"Internal APIs"})
    @Produces(MediaType.APPLICATION_JSON)
    public Response audit(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Store to read; repeat to read several. One of DB_TEMPLATE, "
                    + "DB_CONTAINER, FILE_ASSET, DOT_ASSET, CONTENT_TYPE_FIELD, WORKFLOW_STEP "
                    + "(case-insensitive). Every store when omitted.")
            @QueryParam("store") final List<String> stores,
            @Parameter(description = "Report only objects that someone has locked.")
            @DefaultValue("false") @QueryParam("lockedOnly") final boolean lockedOnly,
            @Parameter(description = "Also report informational findings, such as calls inside "
                    + "Velocity comments.")
            @DefaultValue("false") @QueryParam("includeInformational")
            final boolean includeInformational) {

        final InitDataObject initData = new WebResource.InitBuilder(request, response)
                .requiredBackendUser(true)
                .init();
        if (!MigrationSupportAccess.isMigrationSupportUser(initData.getUser())) {
            throw new ForbiddenException("The VTL audit is restricted to CMS administrators who "
                    + "also hold the migration support role.");
        }

        final AuditRequest auditRequest =
                new AuditRequest(storesOf(stores), lockedOnly, includeInformational);
        // The report is returned unwrapped, like the readiness report: this internal endpoint has
        // no use for the ResponseEntityView errors/messages/pagination envelope.
        return Response.ok(auditService.audit(auditRequest, initData.getUser())).build();
    }

    /**
     * Turns the {@code store} query values into stores. Blank values are ignored; no value at all
     * means every store.
     *
     * @param names the raw query values, possibly {@code null}
     * @return the stores to read, never empty
     * @throws BadRequestException when a value names no store
     */
    @VisibleForTesting
    static Set<Store> storesOf(final List<String> names) {
        final Set<Store> stores = EnumSet.noneOf(Store.class);
        if (names != null) {
            for (final String name : names) {
                if (UtilMethods.isSet(name)) {
                    stores.add(storeOf(name.trim()));
                }
            }
        }
        return stores.isEmpty() ? EnumSet.allOf(Store.class) : stores;
    }

    /**
     * @param name a store name, already trimmed
     * @return the store, matched ignoring case
     * @throws BadRequestException when no store has that name
     */
    private static Store storeOf(final String name) {
        try {
            return Store.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (final IllegalArgumentException e) {
            throw new BadRequestException("Unknown store. Valid values: "
                    + Arrays.stream(Store.values()).map(Enum::name).collect(Collectors.joining(", ")));
        }
    }
}
