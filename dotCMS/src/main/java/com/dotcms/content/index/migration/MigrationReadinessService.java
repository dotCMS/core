package com.dotcms.content.index.migration;

import com.dotcms.content.index.IndexConfigHelper.MigrationPhase;
import com.dotcms.enterprise.cluster.ClusterFactory;
import com.dotcms.content.index.migration.ContentIndexMirrorReconciler.ContentMirrors;
import com.dotcms.content.index.migration.MirrorStatus.IndexKind;
import com.dotcms.content.index.migration.MirrorStatus.Verdict;
import com.dotcms.content.index.migration.SiteSearchMirrorReconciler.SiteSearchMirrors;
import com.google.common.annotations.VisibleForTesting;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Composes the ES→OS migration-readiness report (issue #36360): current phase + the per-index mirror
 * status of both mirrored index families (content and Site Search) + an overall go/no-go verdict for
 * changing the phase. Read-only and stateless — the verdict is derived from live index state at
 * request time, nothing is persisted (see {@link MigrationReadiness}).
 *
 * <h4>Verdict semantics</h4>
 * <ul>
 *   <li><b>Advance</b> (toward OpenSearch-only): meaningful in the dual-write phases (1/2), where it
 *       is safe only when no index needs attention. In Phase 0 there is nothing to reconcile yet
 *       (counterparts are built during dual-write) and in Phase 3 there is no further phase — both report
 *       safe with an explanatory summary, but only once the mandatory content pair was actually
 *       resolved; neither verdict may be asserted over zero measurements (issue #37635).</li>
 *   <li><b>Rollback</b> (downgrade): a downgrade ultimately routes reads back to Elasticsearch
 *       (Phases 0/1), so it is unsafe when any index's ES copy is missing, behind its OpenSearch
 *       counterpart, or when either count could not be measured — that delta (typically content written
 *       while OpenSearch served reads) would be silently missing until a full reindex. Derived from the
 *       same live counts, so no historical state is needed. Also unsafe when the mandatory content pair
 *       could not be resolved at all: with no rows to compare, "nothing shows Elasticsearch behind" is
 *       vacuously true, and a downgrade is the one decision this field exists to protect
 *       (issue #37635).</li>
 * </ul>
 */
public class MigrationReadinessService {

    private final SiteSearchMirrorReconciler siteSearchReconciler;
    private final ContentIndexMirrorReconciler contentReconciler;
    private final Supplier<String> clusterIdSupplier;

    public MigrationReadinessService() {
        this(new SiteSearchMirrorReconciler(), new ContentIndexMirrorReconciler(),
                ClusterFactory::getClusterId);
    }

    @VisibleForTesting
    MigrationReadinessService(final SiteSearchMirrorReconciler siteSearchReconciler,
            final ContentIndexMirrorReconciler contentReconciler,
            final Supplier<String> clusterIdSupplier) {
        this.siteSearchReconciler = siteSearchReconciler;
        this.contentReconciler = contentReconciler;
        this.clusterIdSupplier = clusterIdSupplier;
    }

    /** Builds the readiness report for the current phase. */
    public MigrationReadiness evaluate() {
        final MigrationPhase phase = MigrationPhase.current();
        final ContentMirrors contentMirrors = contentReconciler.mirrors();
        final SiteSearchMirrors siteSearchMirrors = siteSearchReconciler.mirrors();
        final List<MirrorStatus> content = new ArrayList<>(contentMirrors.statuses());
        final List<MirrorStatus> siteSearch = new ArrayList<>(siteSearchMirrors.statuses());
        // An engine that failed on either half is unreachable for the whole report; the first reason
        // recorded is kept, since both halves see the same outage.
        final Map<String, String> unreachable = new LinkedHashMap<>(contentMirrors.unreachableEngines());
        siteSearchMirrors.unreachableEngines().forEach(unreachable::putIfAbsent);
        final boolean elasticsearchUnreachable = unreachable.containsKey(MirrorStatus.ELASTICSEARCH);

        final List<MirrorStatus> all = new ArrayList<>(content.size() + siteSearch.size());
        all.addAll(content);
        all.addAll(siteSearch);

        final Set<String> openSearchAliases = openSearchServedAliases(siteSearch);
        final List<MirrorStatus> outOfSync = all.stream()
                .filter(s -> needsAttentionIn(phase, s, openSearchAliases))
                .collect(Collectors.toList());
        final boolean esBehindAnywhere = all.stream()
                .anyMatch(MigrationReadinessService::blocksRollback);

        // Content WORKING/LIVE are mandatory in EVERY phase: they are the active content store, so a
        // missing slot (pointer unset, or the copy on the engine that owns it gone) means there is
        // nothing to report on — a hard no-go, independent of the sync check, which would otherwise
        // pass vacuously when there are no active indices at all. Site Search is an open set that may
        // legitimately be empty, so it is not required here.
        final List<String> missingContent = requiredContentBlockers(content, phase,
                contentMirrors.unreadableReason(), unreachable);
        final List<String> unreachableBlockers = unreachableEngineBlockers(phase, unreachable);

        final boolean safeToAdvance;
        final String summary;
        final List<String> blockers = new ArrayList<>();

        if (phase.isMigrationComplete()) {
            // Phase 3 has no phase beyond it, so "safe to advance" is normally trivially true — but
            // only once something was actually measured. With the mandatory content pair missing there
            // are zero rows to reason about, and every field below would otherwise assert a clean bill
            // of health over zero measurements: outOfSyncCount reads 0 because nothing was counted and
            // the rollback verdict reads safe because no index could show Elasticsearch behind
            // OpenSearch (issue #37635). Report the gap instead of the vacuous all-clear.
            blockers.addAll(unreachableBlockers);
            blockers.addAll(missingContent);
            safeToAdvance = blockers.isEmpty();
            summary = safeToAdvance
                    ? "Phase 3 (OpenSearch only) — the final phase, nothing to advance to. "
                        // Phase 3 counts what it depends on — the OpenSearch copy against the
                        // database — so a non-zero count here is actionable; say so next to it.
                        + finalPhaseOutOfSyncSentence(outOfSync)
                        + finalPhaseDriftSentence(all, outOfSync, esBehindAnywhere,
                            unreachable.get(MirrorStatus.ELASTICSEARCH))
                    : String.format("Phase 3 (OpenSearch only), but this report measured nothing: %s "
                            + "to resolve first (see the blockers list). No conclusion below is "
                            + "supported by data — an outOfSyncCount of 0 here means nothing was "
                            + "counted, not that nothing is wrong, and a downgrade must not be "
                            + "attempted on this reading.", plural(blockers.size(), "blocker"));
        } else if (phase.isMigrationNotStarted()) {
            // Phase 0: OpenSearch counterparts are built later (during dual-write), so their absence is
            // expected and NOT a blocker; only the mandatory Elasticsearch content pair is required —
            // and both engines reachable, since advancing starts writing to OpenSearch.
            blockers.addAll(unreachableBlockers);
            blockers.addAll(missingContent);
            safeToAdvance = blockers.isEmpty();
            summary = safeToAdvance
                    ? (outOfSync.isEmpty()
                        ? "Phase 0 (Elasticsearch only). OpenSearch counterparts are built during the "
                                + "dual-write phases, so there is nothing to reconcile yet. Safe to "
                                + "advance to Phase 1."
                        : "Phase 0 (Elasticsearch only). Safe to advance to Phase 1, but OpenSearch "
                                + "already holds copies that do not match." + initialPhaseNotes(outOfSync))
                    : String.format("Not safe to advance from Phase 0: %s to resolve first (see the "
                            + "blockers list). Dual-write needs an active Elasticsearch content index "
                            + "to mirror from and a reachable OpenSearch to mirror into.",
                            plural(blockers.size(), "blocker"));
        } else {
            // Phases 1/2 (dual-write): require the mandatory content pair AND every mirror in sync. Drop
            // out-of-sync rows already reported as missing content (an ES-missing content slot surfaces
            // both as a missing-source blocker and as MISSING_COUNTERPART) so it is not reported twice.
            // Rows left unmeasured by an unreachable engine are covered by that engine's one blocker.
            blockers.addAll(unreachableBlockers);
            blockers.addAll(missingContent);
            outOfSync.stream()
                    .filter(s -> s.verdict() != Verdict.UNMEASURED)
                    .filter(s -> !(isContent(s.kind()) && !s.es().exists()))
                    .forEach(s -> blockers.add(String.format("%s '%s': %s", s.kind(), s.indexName(),
                            s.recommendation())));
            safeToAdvance = blockers.isEmpty();
            summary = safeToAdvance
                    ? "All mirrors are in sync. Safe to advance toward the OpenSearch-only phase."
                    : String.format("Not safe to advance: %s to resolve first (see the blockers list). "
                            + "Phase 3 serves reads from OpenSearch only, so every index must be present "
                            + "and in sync before promoting.", plural(blockers.size(), "blocker"));
        }

        final MigrationReadiness.PhaseInfo phaseInfo = new MigrationReadiness.PhaseInfo(
                phase.ordinal(), phase.name(), readEngine(phase), writeEngines(phase),
                phase.isDualWrite());
        // A downgrade routes reads back to Elasticsearch, so it is safe only when the report actually
        // saw the mandatory content pair. Without it, "no index shows Elasticsearch behind OpenSearch"
        // is vacuously true over an empty list — and the rollback verdict is the one decision that
        // reading exists to protect (issue #37635).
        // Rollback compares the two engines, so it cannot be judged with either one unread.
        final boolean safeToRollback = missingContent.isEmpty() && !esBehindAnywhere
                && unreachable.isEmpty();
        final MigrationReadiness.Verdict verdict = new MigrationReadiness.Verdict(
                safeToAdvance, safeToRollback, outOfSync.size(), summary, blockers);

        // Content is keyed by slot (WORKING/LIVE — a fixed pair, so a keyed object reads naturally);
        // Site Search stays a list (an open set with no natural key). LinkedHashMap keeps the
        // reconciler's order for a stable response.
        final Map<String, MirrorStatus> contentBySlot = new LinkedHashMap<>();
        for (final MirrorStatus s : content) {
            contentBySlot.put(contentSlot(s.kind()), s);
        }
        return new MigrationReadiness(clusterIdSupplier.get(), phaseInfo, contentBySlot,
                siteSearch, verdict, Map.copyOf(unreachable));
    }

    /**
     * What the Phase 0 summary says about the OpenSearch copies it counted. None of them is a
     * yet-to-be-built counterpart — {@link #needsAttentionIn} filters those out — so each is one of two
     * things, and they need different words.
     *
     * <p>A copy on both engines with a different (or uncountable) size is almost always the current
     * mirror left behind by a rollback from a dual-write phase: Phase 0 writes Elasticsearch only, so
     * every change since the rollback is missing from OpenSearch. It is not debris, and dual-write will
     * not repair it — dual-write mirrors new writes and never backfills — so the repair named is a
     * reindex (or a re-crawl, for Site Search). A copy that exists only on OpenSearch has nothing to be
     * compared with and is described as exactly that (issue #37638).</p>
     */
    private static String initialPhaseNotes(final List<MirrorStatus> outOfSync) {
        final List<MirrorStatus> drifted = outOfSync.stream()
                .filter(s -> s.es().exists() && s.os().exists())
                .collect(Collectors.toList());
        final int openSearchOnly = (int) outOfSync.stream()
                .filter(s -> !s.es().exists() && s.os().exists())
                .count();
        final StringBuilder notes = new StringBuilder();
        if (!drifted.isEmpty()) {
            final boolean content = drifted.stream().anyMatch(s -> isContent(s.kind()));
            final boolean siteSearch = drifted.stream().anyMatch(s -> !isContent(s.kind()));
            final String repair = content && siteSearch
                    ? "run a full reindex and re-crawl Site Search"
                    : content ? "run a full reindex" : "re-crawl Site Search";
            notes.append(String.format(" %s on OpenSearch %s a different document count than "
                    + "Elasticsearch, which is what a rollback from a dual-write phase leaves behind "
                    + "once content changes: Phase 0 writes Elasticsearch only. Dual-write mirrors new "
                    + "writes and never backfills, so after advancing to Phase 1 %s; until then the "
                    + "Phase 1 report will block on %s.",
                    plural(drifted.size(), "index", "indices"),
                    drifted.size() == 1 ? "holds" : "hold", repair,
                    drifted.size() == 1 ? "it" : "them"));
        }
        if (openSearchOnly > 0) {
            notes.append(String.format(" %s %s only on OpenSearch, with no Elasticsearch "
                    + "counterpart; not a blocker, and safe to remove if unused.",
                    plural(openSearchOnly, "index", "indices"),
                    openSearchOnly == 1 ? "exists" : "exist"));
        }
        return notes.toString();
    }

    /**
     * The Phase 3 summary's sentence on how the two engines' counts compare, stating each direction
     * that is actually present instead of reassuring about the one that is not (issue #37638).
     *
     * <p>Elasticsearch stops receiving writes at the cutover, so both directions occur on a healthy
     * install: Elasticsearch behind after new content, ahead after deletes. The first is what makes a
     * downgrade unsafe and keeps its warning. The second gets its own sentence because OpenSearch is
     * the engine serving live search; whether it is actually short is judged against the database —
     * the count in the sentence before this one — not against the frozen copy.</p>
     *
     * @param elasticsearchUnreachableReason why Elasticsearch could not be read, or {@code null}
     */
    private static String finalPhaseDriftSentence(final List<MirrorStatus> all,
            final List<MirrorStatus> outOfSync, final boolean esBehindAnywhere,
            final String elasticsearchUnreachableReason) {
        // A retired Elasticsearch is the runbook's end state, not a fault — but it was not measured,
        // so any statement about the direction of drift would be a guess.
        if (elasticsearchUnreachableReason != null) {
            return String.format("Elasticsearch could not be reached (%s), so whether a downgrade is "
                    + "safe cannot be judged; do not downgrade on this reading.",
                    elasticsearchUnreachableReason);
        }
        final int openSearchBehind = (int) all.stream()
                .filter(s -> s.es().exists() && s.os().exists()
                        && s.es().docCount() >= 0 && s.os().docCount() >= 0
                        && s.os().docCount() < s.es().docCount())
                .count();
        final StringBuilder sentence = new StringBuilder();
        if (esBehindAnywhere) {
            sentence.append("WARNING: OpenSearch holds content Elasticsearch does not; a downgrade "
                    + "would hide it until a full reindex.");
        }
        if (openSearchBehind > 0) {
            if (sentence.length() > 0) {
                sentence.append(' ');
            }
            sentence.append(String.format("OpenSearch holds fewer documents than Elasticsearch in %s. "
                    + "Elasticsearch stopped receiving writes at the cutover, so content deleted or "
                    + "unpublished since the cutover also shows up this way; the database comparison "
                    + "is what tells the two apart, and it %s.",
                    plural(openSearchBehind, "index", "indices"),
                    outOfSync.isEmpty() ? "flags no index here" : "flags the indices counted above"));
        }
        if (sentence.length() == 0) {
            sentence.append("No index shows Elasticsearch behind OpenSearch; still verify before any "
                    + "downgrade.");
        }
        return sentence.toString();
    }

    /**
     * The aliases that an existing OpenSearch site-search index carries. In Phase 3 those are the
     * aliases searches actually resolve, so an Elasticsearch-only index under one of them is retired.
     */
    private static Set<String> openSearchServedAliases(final List<MirrorStatus> siteSearch) {
        return siteSearch.stream()
                .filter(s -> s.os().exists() && s.os().alias() != null)
                .map(s -> s.os().alias())
                .collect(Collectors.toSet());
    }

    /**
     * Whether a row is the site-search index Elasticsearch kept from before the cutover, whose alias
     * OpenSearch already serves from another index. See {@link #needsAttentionInFinalPhase}.
     */
    private static boolean isRetiredSiteSearchCopy(final MirrorStatus status,
            final Set<String> openSearchAliases) {
        return status.kind() == IndexKind.SITE_SEARCH
                && status.es().exists()
                && status.os().wasRead() && !status.os().exists()
                && status.es().alias() != null && openSearchAliases.contains(status.es().alias());
    }

    /**
     * The Phase 3 summary sentence for the counted rows, split by family because the fix differs: a
     * content index is rebuilt by a full reindex, a site-search index by a re-crawl. Empty when nothing
     * is counted.
     */
    private static String finalPhaseOutOfSyncSentence(final List<MirrorStatus> outOfSync) {
        // An OpenSearch copy that exists but could not be counted is an unknown: the fix is access and
        // a second reading, never a rebuild, so it gets its own sentence.
        final long uncounted = outOfSync.stream()
                .filter(s -> s.os().exists() && s.os().docCount() < 0).count();
        final long siteSearchCount = outOfSync.stream()
                .filter(s -> s.kind() == IndexKind.SITE_SEARCH)
                .filter(s -> !(s.os().exists() && s.os().docCount() < 0)).count();
        final long contentCount = outOfSync.size() - uncounted - siteSearchCount;
        final StringBuilder sentence = new StringBuilder();
        if (contentCount > 0) {
            sentence.append(String.format("%s %s an OpenSearch copy that is missing, or that holds "
                    + "materially less than the database; run a full reindex. ",
                    plural((int) contentCount, "content index", "content indices"),
                    contentCount == 1 ? "has" : "have"));
        }
        if (siteSearchCount > 0) {
            sentence.append(String.format("%s %s no OpenSearch copy that Phase 3 can read; re-crawl %s "
                    + "(Site Search → Run now). ",
                    plural((int) siteSearchCount, "site-search index", "site-search indices"),
                    siteSearchCount == 1 ? "has" : "have", siteSearchCount == 1 ? "it" : "them"));
        }
        if (uncounted > 0) {
            sentence.append(String.format("%s could not be counted on OpenSearch; re-run this check "
                    + "once OpenSearch answers count requests, and do not rebuild on the strength of "
                    + "this reading. ", plural((int) uncounted, "index", "indices")));
        }
        return sentence.toString();
    }

    /**
     * Whether an index needs operator attention <em>in this phase</em> — i.e. whether it belongs in
     * {@code outOfSyncCount}. Same as {@link MirrorStatus#needsAttention()} except in Phase 0, where the
     * OpenSearch counterparts have not been built yet (they are created during dual-write): a missing
     * OpenSearch copy there is the expected state, not something to reconcile, so counting it would
     * contradict the "nothing to reconcile yet" verdict a technician reads next to it. An OpenSearch copy
     * that exists while the Elasticsearch one does not — or a count drift between two existing copies —
     * is still unexpected in Phase 0 and stays reported.
     *
     * <p>Phase 3 is judged differently altogether — see {@link #needsAttentionInFinalPhase}.</p>
     *
     * @param openSearchAliases the site-search aliases an OpenSearch index serves; read in Phase 3 only
     */
    private static boolean needsAttentionIn(final MigrationPhase phase, final MirrorStatus status,
            final Set<String> openSearchAliases) {
        if (phase.isMigrationComplete()) {
            return needsAttentionInFinalPhase(status, openSearchAliases);
        }
        if (!status.needsAttention()) {
            return false;
        }
        // "Not built yet" only applies to an OpenSearch that was actually read and found without it.
        final boolean expectedMissingCounterpart = phase.isMigrationNotStarted()
                && status.es().exists() && status.os().wasRead() && !status.os().exists();
        return !expectedMissingCounterpart;
    }

    /**
     * Phase 3 health, measured against the database rather than against Elasticsearch.
     *
     * <p>Past the final phase Elasticsearch receives no more writes. The switchover keeps its active
     * pointers, so while that cluster is reachable its copy is still measured — frozen at cutover, and
     * drifting from OpenSearch in <em>both</em> directions from then on: behind after every new
     * contentlet, ahead after every delete or unpublish. Comparing the two engines therefore cannot
     * tell a healthy install from one whose OpenSearch copy lost documents, and counting that drift
     * would pin a healthy install at a non-zero {@code outOfSyncCount} forever. So neither direction
     * of Elasticsearch drift — nor an Elasticsearch copy that is gone — is counted here. The gap is
     * still reported by {@code safeToRollback} and the summary's downgrade warning, which derive from
     * {@link #blocksRollback} and own that fact.</p>
     *
     * <p>What is counted is what Phase 3 actually depends on: an OpenSearch copy that is missing,
     * whose size could not be measured, or that holds materially less than the database says it
     * should ({@link MirrorStatus#INCOMPLETE_INDEXED_THRESHOLD}) — a reindex that never finished, which
     * the engine-to-engine comparison would have missed whenever the frozen copy happened to match
     * it. An unmeasurable Elasticsearch count is not counted either: what it hides is the state of
     * the frozen copy, which only a rollback depends on, and {@link #blocksRollback} already treats it
     * as unsafe (issue #38951). Rows
     * with no database denominator (Site Search) are judged on the first two conditions alone.</p>
     *
     * <p>One site-search case is not counted: the index Elasticsearch kept from before the cutover,
     * when its alias is served on OpenSearch by another index. The first re-crawl in Phase 3 builds a
     * new index on OpenSearch alone, under a new name, so the old one is left on Elasticsearch with no
     * OpenSearch copy of the same name; what Phase 3 reads under that alias is complete. An
     * Elasticsearch-only index whose alias no OpenSearch index serves stays counted: searches against
     * it now return nothing (issue #38951).</p>
     *
     * @param openSearchAliases the site-search aliases an OpenSearch index serves
     */
    private static boolean needsAttentionInFinalPhase(final MirrorStatus status,
            final Set<String> openSearchAliases) {
        if (isRetiredSiteSearchCopy(status, openSearchAliases)) {
            return false;
        }
        if (!status.os().exists() || status.os().docCount() < 0) {
            return true;
        }
        final Double osIndexedPercent = status.osIndexedPercent();
        return osIndexedPercent != null
                && osIndexedPercent < MirrorStatus.INCOMPLETE_INDEXED_THRESHOLD;
    }

    /**
     * Whether this index makes a downgrade unsafe: a downgrade routes reads back to Elasticsearch, so the
     * Elasticsearch copy must exist and be at least as complete as its OpenSearch counterpart — otherwise
     * that delta (typically content written while OpenSearch served reads) is silently lost until a full
     * reindex. An <em>unmeasurable</em> count on either side (reported as {@code -1}) is treated as unsafe
     * rather than compared numerically: with {@code es=100, os=-1} a bare {@code 100 < -1} would read as
     * safe while OpenSearch may well be ahead — the same fail-safe stance the drift verdict takes.
     */
    private static boolean blocksRollback(final MirrorStatus status) {
        return !status.es().exists()
                || status.es().docCount() < 0 || status.os().docCount() < 0
                || status.es().docCount() < status.os().docCount();
    }

    private static String contentSlot(final IndexKind kind) {
        return kind == IndexKind.CONTENT_WORKING ? "WORKING" : "LIVE";
    }

    /**
     * Blockers for the mandatory content pair: WORKING and LIVE must each have a set pointer and an
     * existing copy on the engine that owns the content in this phase — Elasticsearch while it is still
     * the migration source (phases 0/1/2), OpenSearch once it is the only store left (phase 3). Returns
     * one message per missing/empty slot; an empty list means both are present.
     *
     * <p>This is what stops a "no active content indices" state from passing the readiness check
     * vacuously — an empty status list would otherwise leave nothing to flag, and every verdict derived
     * from it would be asserted over zero measurements (issues #36360 and #37635).</p>
     */
    private static List<String> requiredContentBlockers(final List<MirrorStatus> content,
            final MigrationPhase phase, final Optional<String> unreadableReason,
            final Map<String, String> unreachable) {
        final boolean openSearchOwnsContent = phase.isMigrationComplete();
        final String engine = openSearchOwnsContent ? MirrorStatus.OPENSEARCH : MirrorStatus.ELASTICSEARCH;
        // The owning engine could not be read, so whether its copies exist is unknown. Its own blocker
        // (see unreachableEngineBlockers) says so; a per-slot "no copy — reindex" here would prescribe
        // a rebuild over an unknown (issue #37636).
        if (unreadableReason.isEmpty() && unreachable.containsKey(engine)) {
            return List.of();
        }
        // A store that could not be read is NOT a store with no indices. Both leave the report with
        // no rows, but the operator action is the opposite — fix the read, do not reindex — and the
        // per-slot messages below would confidently prescribe the wrong one (issue #37635).
        if (unreadableReason.isPresent()) {
            return List.of(String.format("The active content indices could not be determined: %s. "
                    + "Nothing below was measured, so no conclusion in this report is supported by "
                    + "data. Resolve the read failure and re-run this check — do NOT reindex on the "
                    + "strength of this reading; it is not known whether the indices are missing.",
                    unreadableReason.get()));
        }
        final List<String> out = new ArrayList<>(2);
        for (final IndexKind kind : List.of(IndexKind.CONTENT_WORKING, IndexKind.CONTENT_LIVE)) {
            final String slot = contentSlot(kind);
            final MirrorStatus status = content.stream()
                    .filter(s -> s.kind() == kind).findFirst().orElse(null);
            if (status == null) {
                out.add(String.format("No active %s content index is registered — %s has no %s index "
                        + "to report on. Reindex to (re)create it before changing the phase.",
                        slot, engine, slot.toLowerCase()));
            } else if (openSearchOwnsContent ? !status.os().exists() : !status.es().exists()) {
                out.add(String.format("The active %s content index '%s' has no %s copy — reindex to "
                        + "rebuild it before changing the phase.", slot, status.indexName(), engine));
            }
        }
        return out;
    }

    /**
     * One blocker per engine that could not be read, except Elasticsearch in Phase 3: nothing there
     * depends on it any more, and switching it off is the runbook's last step, so its absence is
     * reported in the summary and in {@code safeToRollback} rather than as a reason not to advance
     * (issue #37636).
     */
    private static List<String> unreachableEngineBlockers(final MigrationPhase phase,
            final Map<String, String> unreachable) {
        final List<String> out = new ArrayList<>(unreachable.size());
        unreachable.forEach((engine, reason) -> {
            if (phase.isMigrationComplete() && MirrorStatus.ELASTICSEARCH.equals(engine)) {
                return;
            }
            out.add(String.format("%s could not be reached: %s. Its side of every index below is "
                    + "unknown, so this reading cannot support changing the phase. Restore access and "
                    + "re-run this check; do not reindex because of it.", engine, reason));
        });
        return out;
    }

    private static boolean isContent(final IndexKind kind) {
        return kind == IndexKind.CONTENT_WORKING || kind == IndexKind.CONTENT_LIVE;
    }

    /** {@code "1 blocker"} / {@code "2 blockers"} — count with a correctly pluralized noun. */
    private static String plural(final int count, final String noun) {
        return plural(count, noun, noun + "s");
    }

    /** Same, for nouns whose plural is not formed by appending an {@code s} ({@code index}/{@code indices}). */
    private static String plural(final int count, final String singular, final String pluralForm) {
        return count + " " + (count == 1 ? singular : pluralForm);
    }

    private static String readEngine(final MigrationPhase phase) {
        return phase.isReadEnabled() ? "OpenSearch" : "Elasticsearch";
    }

    private static List<String> writeEngines(final MigrationPhase phase) {
        if (phase.isMigrationNotStarted()) {
            return List.of("Elasticsearch");
        }
        if (phase.isMigrationComplete()) {
            return List.of("OpenSearch");
        }
        return List.of("Elasticsearch", "OpenSearch");
    }
}
