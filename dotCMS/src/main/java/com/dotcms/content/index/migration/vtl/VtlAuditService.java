package com.dotcms.content.index.migration.vtl;

import com.dotcms.content.index.migration.equivalence.EquivalenceEntry;
import com.dotcms.content.index.migration.equivalence.EquivalenceTable;
import com.dotcms.content.index.migration.equivalence.Outcome.NoEquivalent;
import com.dotcms.content.index.migration.vtl.AuditReport.NoEquivalentUsage;
import com.dotcms.content.index.migration.vtl.AuditReport.Totals;
import com.dotcms.content.index.migration.vtl.CodePiece.Version;
import com.dotcms.content.index.migration.vtl.Finding.Affects;
import com.dotcms.content.index.migration.vtl.Finding.Classification;
import com.dotcms.content.index.migration.vtl.Finding.Severity;
import com.dotcms.content.index.migration.vtl.Finding.Status;
import com.dotcms.content.index.migration.vtl.IncludeGraph.DotAssetTarget;
import com.dotcms.content.index.migration.vtl.IncludeGraph.Include;
import com.dotcms.content.index.migration.vtl.IncludeGraph.PathTarget;
import com.dotcms.content.index.migration.vtl.IncludeGraph.Unresolvable;
import com.dotcms.content.index.migration.vtl.source.CodeSource;
import com.dotcms.content.index.migration.vtl.source.ContainerSource;
import com.dotcms.content.index.migration.vtl.source.ContentTypeFieldSource;
import com.dotcms.content.index.migration.vtl.source.DotAssetSource;
import com.dotcms.content.index.migration.vtl.source.FileAssetSource;
import com.dotcms.content.index.migration.vtl.source.TemplateSource;
import com.dotcms.content.index.migration.vtl.source.WorkflowStepSource;
import com.google.common.annotations.VisibleForTesting;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.SecurityLogger;
import com.liferay.portal.model.User;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Runs the read-only VTL audit (issue #37520): reads Velocity from every store, finds the deprecated
 * {@code $estool.esSearch}/{@code $estool.esRaw} calls and what is read from their results, and
 * reports each occurrence with enough information to find it in the admin UI. It writes nothing,
 * creates no version and records no run (FR-005).
 */
public class VtlAuditService {

    /** The rules of the deprecated calls themselves, matched across versions without their reason. */
    private static final Set<String> CALL_RULES = Set.of(VtlRules.ES_SEARCH_CALL, VtlRules.ES_RAW_CALL);

    /** The folder file containers live in; their code runs inside the page's template. */
    private static final String FILE_CONTAINER_FOLDER = "/application/containers/";

    /** Stores whose objects carry a site, used to resolve includes relative to the includer. */
    private static final Set<Store> SITE_STORES =
            EnumSet.of(Store.DB_TEMPLATE, Store.DB_CONTAINER, Store.FILE_ASSET, Store.DOT_ASSET);

    private static final Comparator<Finding> ORDER = Comparator
            .comparing(Finding::store)
            .thenComparing(Finding::name, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(Finding::objectId)
            .thenComparing(Finding::language, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(Finding::part)
            .thenComparingInt(Finding::line)
            .thenComparingInt(Finding::column)
            .thenComparing(Finding::rule);

    private final EquivalenceTable table;

    /** An audit against the standard equivalence table. */
    public VtlAuditService() {
        this(EquivalenceTable.standard());
    }

    /**
     * @param table the equivalence table that classifies every member read from a result
     */
    public VtlAuditService(final EquivalenceTable table) {
        this.table = table;
    }

    /**
     * Runs the audit.
     *
     * @param request the stores to read and the filters to apply
     * @param user    the {@link User} requesting it, recorded in the security log
     * @return the report
     */
    public AuditReport audit(final AuditRequest request, final User user) {
        final Run run = new Run(new VelocityCallAnalyzer(table));
        try {
            run.readEverything();
        } catch (final DotDataException e) {
            throw new DotRuntimeException("The VTL audit could not read the stored code", e);
        }
        final List<Finding> findings = run.findings().stream()
                .filter(finding -> request.stores() == null || request.stores().isEmpty()
                        || request.stores().contains(finding.store()))
                .filter(finding -> !request.lockedOnly() || finding.lock() != null)
                .filter(finding -> request.includeInformational()
                        || finding.classification() != Classification.INFORMATIONAL)
                .sorted(ORDER)
                .collect(Collectors.toList());
        final AuditReport report = new AuditReport(Instant.now().toString(), totals(findings),
                noEquivalentUsage(findings), List.copyOf(findings));
        SecurityLogger.logInfo(VtlAuditService.class, () -> "VTL audit run by user "
                + (user == null ? "unknown" : user.getUserId()) + ": " + run.pieces.size()
                + " code pieces read, " + report.totals().findings() + " findings reported");
        return report;
    }

    /**
     * Counts the findings by classification and status. Locked objects are counted once each,
     * however many findings they have.
     *
     * @param findings the findings reported
     * @return the totals
     */
    private static Totals totals(final List<Finding> findings) {
        final long locked = findings.stream().filter(finding -> finding.lock() != null)
                .map(finding -> finding.store() + "|" + finding.objectId() + "|" + finding.language())
                .distinct().count();
        return new Totals(findings.size(),
                count(findings, finding -> finding.classification() == Classification.AUTO_REWRITABLE),
                count(findings, finding -> finding.classification() == Classification.MANUAL),
                count(findings, finding -> finding.classification() == Classification.INFORMATIONAL),
                count(findings, finding -> finding.status() == Status.CONVERTED_PUBLISH_PENDING),
                (int) locked,
                count(findings, finding -> finding.classification() == Classification.UNRESOLVED_INCLUDE));
    }

    /**
     * Counts how often each member with no equivalent is used, most used first. Members are named
     * the way a template writes them ({@code maxScore}, not {@code getMaxScore}). Suggestions and
     * {@code toString} are reported under their fixed rules ({@link VtlRules#SUGGESTIONS},
     * {@link VtlRules#TO_STRING_AS_JSON}), so they are not counted here.
     *
     * @param findings the findings reported
     * @return one entry per member with no equivalent that is used at least once
     */
    private List<NoEquivalentUsage> noEquivalentUsage(final List<Finding> findings) {
        final Map<String, Long> byRule = findings.stream()
                .collect(Collectors.groupingBy(Finding::rule, Collectors.counting()));
        final List<NoEquivalentUsage> usage = new ArrayList<>();
        for (final EquivalenceEntry entry : table.entries()) {
            if (!(entry.outcome() instanceof NoEquivalent)) {
                continue;
            }
            final String type = simpleName(entry.oldType());
            final long uses = byRule.getOrDefault(VtlRules.member(type, entry.member()), 0L);
            if (uses > 0) {
                usage.add(new NoEquivalentUsage(type, velocityName(entry), (int) uses, entry.trackedIn()));
            }
        }
        usage.sort(Comparator.comparingInt(NoEquivalentUsage::findings).reversed()
                .thenComparing(NoEquivalentUsage::type).thenComparing(NoEquivalentUsage::member));
        return List.copyOf(usage);
    }

    /**
     * The name a template writes for a member: the property form of a getter ({@code maxScore} for
     * {@code getMaxScore}, {@code timedOut} for {@code isTimedOut}), or the method name otherwise.
     *
     * @param entry a table entry
     * @return the member's Velocity name, without parentheses
     */
    private static String velocityName(final EquivalenceEntry entry) {
        final List<String> forms = entry.velocityForms();
        final String first = forms.isEmpty() ? entry.member() : forms.get(0);
        return first.endsWith("()") ? first.substring(0, first.length() - 2) : first;
    }

    /**
     * @param findings the findings
     * @param test     which ones to count
     * @return how many match
     */
    private static int count(final List<Finding> findings,
            final Predicate<Finding> test) {
        return (int) findings.stream().filter(test).count();
    }

    /**
     * @param type a fully qualified class name, nested classes included
     * @return the name without package or enclosing class
     */
    private static String simpleName(final String type) {
        final String afterPackage = type.substring(type.lastIndexOf('.') + 1);
        return afterPackage.substring(afterPackage.lastIndexOf('$') + 1);
    }

    /**
     * The identity of one piece: the same object, language, part and version is read once even
     * when it is reached both on its own and through an include.
     */
    private record PieceKey(Store store, String objectId, Long language, String part, Version version) {

        /**
         * @param piece a piece
         * @return its identity
         */
        static PieceKey of(final CodePiece piece) {
            return new PieceKey(piece.object().store(), piece.object().objectId(),
                    piece.object().language(), piece.part(), piece.version());
        }
    }

    /** The versions of one part of one object, merged into a single set of findings. */
    private record PartKey(Store store, String objectId, Long language, String part) {

        /**
         * @param finding a finding
         * @return the part of the object it belongs to
         */
        static PartKey of(final Finding finding) {
            return new PartKey(finding.store(), finding.objectId(), finding.language(), finding.part());
        }
    }

    /** The state of one audit. */
    private static final class Run {

        private final VelocityCallAnalyzer analyzer;
        private final FileAssetSource files = new FileAssetSource();
        private final DotAssetSource dotAssets = new DotAssetSource();
        private final List<CodeSource> roots = List.of(new TemplateSource(), new ContainerSource(),
                files, dotAssets, new ContentTypeFieldSource(), new WorkflowStepSource());

        private final Map<PieceKey, CodePiece> pieces = new LinkedHashMap<>();
        private final Map<String, Set<ObjectRef>> includers = new HashMap<>();
        private final List<Finding> includeFindings = new ArrayList<>();
        private final Map<String, Optional<String>> sites = new HashMap<>();
        private final Set<String> filesSeen = new HashSet<>();
        private final Set<String> dotAssetTargetsSeen = new HashSet<>();

        /**
         * @param analyzer the analyzer each piece is read with
         */
        private Run(final VelocityCallAnalyzer analyzer) {
            this.analyzer = analyzer;
        }

        /**
         * Reads every store, then follows includes until no new target appears. Includes are
         * followed for attribution; an included file is read even when its extension is not
         * {@code .vtl}/{@code .vm}, because the include proves it runs as Velocity (FR-001c).
         */
        private void readEverything() throws DotDataException {
            List<CodePiece> toScan = new ArrayList<>();
            for (final CodeSource source : roots) {
                toScan.addAll(add(source.read()));
            }
            pieces.values().stream().filter(piece -> piece.object().store() == Store.FILE_ASSET)
                    .forEach(piece -> filesSeen.add(piece.object().objectId()));
            while (!toScan.isEmpty()) {
                final Set<String> newFiles = new LinkedHashSet<>();
                final List<DotAssetTarget> newAssets = new ArrayList<>();
                for (final CodePiece piece : toScan) {
                    for (final Include include : IncludeGraph.includesOf(piece)) {
                        follow(piece, include, newFiles, newAssets);
                    }
                }
                toScan = new ArrayList<>(add(files.readIdentifiers(newFiles)));
                toScan.addAll(add(dotAssets.readTargets(newAssets)));
            }
        }

        /**
         * Follows one include of a piece: reports it when its path is built at render time, and
         * otherwise records the includer and queues the target when it has not been read yet.
         *
         * @param piece     the including piece
         * @param include   the include
         * @param newFiles  file asset identifiers still to read
         * @param newAssets {@code /dA/} targets still to read
         * @throws DotDataException when the target cannot be looked up
         */
        private void follow(final CodePiece piece, final Include include, final Set<String> newFiles,
                final List<DotAssetTarget> newAssets) throws DotDataException {
            if (include.target() instanceof Unresolvable) {
                includeFindings.add(new Finding(piece.object().store(), piece.object().objectType(),
                        piece.object().objectId(), piece.object().language(), piece.object().name(),
                        piece.part(), include.line(), 1, VtlRules.INCLUDE_NOT_RESOLVABLE,
                        Classification.UNRESOLVED_INCLUDE, Severity.NORMAL, affects(piece.version()),
                        Status.OPEN,
                        "#" + include.directive() + " computes its path at render time; the files it"
                                + " reaches cannot be attributed to this object.",
                        piece.lock(), List.of(), null));
            } else if (include.target() instanceof PathTarget path) {
                for (final String id : files.identifiersOf(path.siteName(), path.path(), siteOf(piece))) {
                    includers.computeIfAbsent(id, key -> new LinkedHashSet<>()).add(piece.object());
                    if (filesSeen.add(id)) {
                        newFiles.add(id);
                    }
                }
            } else if (include.target() instanceof DotAssetTarget asset) {
                final Optional<String> id = dotAssets.identifierOf(asset.idOrInode());
                if (id.isPresent()) {
                    includers.computeIfAbsent(id.get(), key -> new LinkedHashSet<>()).add(piece.object());
                    if (dotAssetTargetsSeen.add(id.get() + "/" + asset.field())) {
                        newAssets.add(new DotAssetTarget(id.get(), asset.field()));
                    }
                }
            }
        }

        /**
         * The site of a piece, used to resolve an include path that names no site. Only templates,
         * containers, file assets and DotAssets have one; lookups are cached per object.
         *
         * @param piece the including piece
         * @return the site identifier, or {@code null}
         * @throws DotDataException when the site cannot be looked up
         */
        private String siteOf(final CodePiece piece) throws DotDataException {
            if (!SITE_STORES.contains(piece.object().store())) {
                return null;
            }
            final String id = piece.object().objectId();
            Optional<String> site = sites.get(id);
            if (site == null) {
                site = Optional.ofNullable(files.siteOf(id));
                sites.put(id, site);
            }
            return site.orElse(null);
        }

        /**
         * Keeps the pieces not read before.
         *
         * @param read pieces just read
         * @return the ones that were new
         */
        private List<CodePiece> add(final List<CodePiece> read) {
            final List<CodePiece> added = new ArrayList<>();
            for (final CodePiece piece : read) {
                if (pieces.putIfAbsent(PieceKey.of(piece), piece) == null) {
                    added.add(piece);
                }
            }
            return added;
        }

        /**
         * Every finding, with the draft and published versions of each part merged and every
         * includer attached.
         */
        private List<Finding> findings() {
            final Map<PartKey, List<Finding>> byPart = new LinkedHashMap<>();
            for (final CodePiece piece : pieces.values()) {
                for (final Finding finding : analyzer.analyze(piece, isShared(piece))) {
                    byPart.computeIfAbsent(PartKey.of(finding), key -> new ArrayList<>()).add(finding);
                }
            }
            for (final Finding finding : includeFindings) {
                byPart.computeIfAbsent(PartKey.of(finding), key -> new ArrayList<>()).add(finding);
            }
            final List<Finding> merged = new ArrayList<>();
            for (final List<Finding> part : byPart.values()) {
                for (final Finding finding : mergeVersions(part)) {
                    merged.add(withIncluders(finding));
                }
            }
            return merged;
        }

        /**
         * Whether code that runs after a piece can read its variables. Included code shares the
         * includer's Velocity context, and container code runs inside the page's template. A
         * file container is recognised by its folder, {@code /application/containers/}.
         *
         * @param piece a piece read
         * @return whether its variables outlive it
         */
        private boolean isShared(final CodePiece piece) {
            final ObjectRef object = piece.object();
            return object.store() == Store.DB_CONTAINER
                    || includers.containsKey(object.objectId())
                    || (object.store() == Store.FILE_ASSET && object.name() != null
                            && object.name().contains(FILE_CONTAINER_FOLDER));
        }

        /**
         * @param finding a finding
         * @return the finding with the objects that include its object attached, if any
         */
        private Finding withIncluders(final Finding finding) {
            final Set<ObjectRef> by = includers.getOrDefault(finding.objectId(), Set.of());
            return by.isEmpty() ? finding : copy(finding, finding.affects(), finding.status(), List.copyOf(by));
        }
    }

    /**
     * Merges the findings of the draft and published versions of one part. Findings are matched by
     * rule, reason and their order among findings of the same rule and reason, not by line and
     * column, so an edit that only moves code does not split one finding into two. The deprecated
     * calls themselves are matched without their reason, which lists their problems and changes
     * when the draft reads one more member. A finding in both versions affects both and keeps the
     * draft's position and reason. A finding only in the published version is "converted, publish
     * pending" when the draft no longer has any finding of that rule (FR-003a); otherwise the draft
     * still has it somewhere else and it stays open. It also stays open when the draft could not be
     * parsed or read, because then nothing is known about what the draft converted.
     *
     * @param part the findings of every version of one part of one object
     * @return the merged findings
     */
    @VisibleForTesting
    static List<Finding> mergeVersions(final List<Finding> part) {
        final Map<String, Finding> working = new LinkedHashMap<>();
        final Map<String, Finding> live = new LinkedHashMap<>();
        final List<Finding> merged = new ArrayList<>();
        final Map<String, Integer> workingSeen = new HashMap<>();
        final Map<String, Integer> liveSeen = new HashMap<>();
        for (final Finding finding : part.stream().sorted(Comparator.comparingInt(Finding::line)
                .thenComparingInt(Finding::column)).toList()) {
            switch (finding.affects()) {
                case WORKING -> working.put(occurrence(finding, workingSeen), finding);
                case LIVE -> live.put(occurrence(finding, liveSeen), finding);
                case BOTH -> merged.add(finding);
            }
        }
        final Set<String> workingRules = working.values().stream().map(Finding::rule)
                .collect(Collectors.toSet());
        // a draft that was never analysed says nothing about what it converted
        final boolean draftAnalysed = !workingRules.contains(VtlRules.NOT_PARSEABLE)
                && !workingRules.contains(VtlRules.NOT_READABLE);
        for (final Map.Entry<String, Finding> draft : working.entrySet()) {
            merged.add(live.containsKey(draft.getKey())
                    ? copy(draft.getValue(), Affects.BOTH, Status.OPEN, draft.getValue().includedBy())
                    : draft.getValue());
        }
        for (final Map.Entry<String, Finding> published : live.entrySet()) {
            if (!working.containsKey(published.getKey())) {
                final Finding finding = published.getValue();
                merged.add(!draftAnalysed || workingRules.contains(finding.rule())
                        ? finding
                        : copy(finding, Affects.LIVE, Status.CONVERTED_PUBLISH_PENDING, finding.includedBy()));
            }
        }
        return merged;
    }

    /**
     * The key that matches the same finding across versions: what it says and which occurrence of
     * that it is, in source order.
     *
     * @param finding a finding
     * @param seen    how many findings with each rule and reason this version has had so far;
     *                updated
     * @return the rule, the reason and the occurrence number
     */
    private static String occurrence(final Finding finding, final Map<String, Integer> seen) {
        // a call's reason lists its problems, which differ between versions of the same call
        final String what = CALL_RULES.contains(finding.rule())
                ? finding.rule()
                : finding.rule() + "|" + Objects.toString(finding.reason(), "");
        final int index = seen.merge(what, 1, Integer::sum) - 1;
        return what + "|" + index;
    }

    /**
     * @param version the version a piece was read from
     * @return which versions a finding in it affects; both for unversioned stores
     */
    private static Affects affects(final Version version) {
        return switch (version) {
            case WORKING -> Affects.WORKING;
            case LIVE -> Affects.LIVE;
            case NONE -> Affects.BOTH;
        };
    }

    /**
     * @param finding    a finding
     * @param affects    the versions it affects
     * @param status     its status
     * @param includedBy the objects that include its object
     * @return a copy with those three values replaced
     */
    private static Finding copy(final Finding finding, final Affects affects, final Status status,
            final List<ObjectRef> includedBy) {
        return new Finding(finding.store(), finding.objectType(), finding.objectId(), finding.language(),
                finding.name(), finding.part(), finding.line(), finding.column(), finding.rule(),
                finding.classification(), finding.severity(), affects, status, finding.reason(),
                finding.lock(), includedBy, finding.goesLiveOnApply());
    }
}
