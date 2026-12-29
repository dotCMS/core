# Spec-Kit Quick Start

Get a new feature from an issue to merged code using spec-driven development in this repo — two
PRs: the spec is approved first, the implementation follows. **Bug fixes don't need a spec** (§1).
Sections 1-4 are the ones to actually read (~5 min); the rest is reference you consult when you
hit it.

> 🎥 **New to this?** Watch the [walkthrough video](https://drive.google.com/file/d/1XhQBgbME2XejZ7PHc7-xNdFtaXUFOULL/view?usp=sharing) first — it covers the same
> ground in a few minutes. This doc is what you come back to afterward.
>
> The video predates two changes: `/speckit-converge` became the closing step (§1, §9), so it ends
> the flow one step early, and bug fixes no longer need a spec (§1). This doc is the current source
> of truth.

> **See also:** [`.specify/memory/constitution.md`](../../.specify/memory/constitution.md)
> — the project law every `/speckit-*` command loads. If a command pushes back on you,
> it's almost always quoting this file.

---

## 1. What it is

**Your first decision is whether you need this flow at all:** are you adding behavior that
doesn't exist yet, or fixing behavior that's broken? **Only new features need a spec.**

```
   Adding NEW behavior           Fixing BROKEN behavior
    /speckit-specify              no spec: one PR with the fix
            │                     and its regression test (§6)
            ▼
     /speckit-plan      ← ADR + Legacy gates
            │
            ▼
     /speckit-tasks
            │
            ▼
    /speckit-implement  ← TDD gates, halts for you
            │
            ▼
    (your corrections)  ← the part no command sees
            │
            ▼
    /speckit-converge   ← you run it, when you judge the work done
            │
            ├── gaps found ──► fix, then converge again
            │
            ▼
        converged ──► PR 2
```

You run these in Claude Code; each writes files into `specs/<your-feature>/` and hands off to
the next.

**What counts as a fix:** the change restores behavior that was already intended. If it adds
behavior that didn't exist, it's a feature and needs a spec, even when it was filed as a bug.

> **Looking for `/speckit-bug-assess`, `/speckit-bug-fix` or `/speckit-bug-test`?** They exist in
> Spec-Kit upstream, and they are **not installed here** — that is a decision, not an oversight.
> A bug fix needs no Spec-Kit command at all; if you choose to spec one, use `/speckit-specify-fix`
> (§6).
>
> The upstream commands are a self-contained workflow that goes assess → fix → test and stores its
> reports under `.specify/bugs/`. It never reaches `/speckit-plan`, so it would skip the mandatory
> ADR consultation, and it applies the remediation before any test exists, which inverts the TDD
> gate the constitution calls non-negotiable. Neither gap can be patched from a file we own —
> unlike the ten core commands, the bug commands dispatch no hooks at all, so there is nothing to
> register against. Re-checked at v1.0.9; verdict unchanged. Full reasoning in
> [.specify/CUSTOMIZATIONS.md](../../.specify/CUSTOMIZATIONS.md) → *Alternative considered: the
> native `bug` extension*.

**The last step is yours to trigger, and that is deliberate.** `/speckit-converge` checks the
code against the spec you got approved and appends anything still unbuilt to `tasks.md`. When
implement finishes it *reminds* you to run it — it does not run it for you.

Why: implement finishing is not the same as you being done. Almost always you then make manual
corrections, and a converge run fired before those would sign off on a state that no longer
exists. A stale `converged` is worse than none, because nobody re-reads it. **You know when
you're finished; a hook doesn't.** So run it at the moment you'd otherwise open PR 2. See §3 for
the gate and §9 for what converge actually looks at.

---

## 2. Match the flow to the change

Bug fixes skip the pipeline (§1). For everything else, the full pipeline is heavy for tiny
changes, and Spec-Kit is honest about that. Size the process to the work. **When in doubt, size
up** — and ask a teammate rather than guessing.

```
              A change to make
                      │
                      ▼
  ┌───────────────────────────────────────┐
  │ Does it change observable behavior?   │──── No ────→ TIER 0 (no spec)
  └───────────────────┬───────────────────┘
                      │ Yes
                      ▼
  ┌───────────────────────────────────────┐
  │ Does it only fix broken behavior?     │──── Yes ───→ BUG FIX (no spec)
  └───────────────────┬───────────────────┘
                      │ No
                      ▼
  ┌───────────────────────────────────────┐
  │ New/changed interface, cross-team,    │──── Yes ───→ TIER 2
  │ or security-sensitive?                │
  └───────────────────┬───────────────────┘
                      │ No
                      ▼
  ┌───────────────────────────────────────┐
  │ Small change inside an existing       │──── Yes ───→ TIER 1
  │ interface?                            │
  └───────────────────┬───────────────────┘
                      │ No
                      ▼
                   TIER 2
```

| Tier | Typical change | Flow |
|------|----------------|------|
| **0 — Trivial** | Typos, copy, config, true no-op refactors | No spec. Keep tests green. Converge doesn't apply — with no `spec.md`/`plan.md`/`tasks.md` it has nothing to converge against. |
| **Bug fix** | Restoring behavior that was already intended, whatever the size | No spec. One PR with the fix and a regression test that failed before it (§6). |
| **1 — Standard** | Small new behavior inside an existing interface | **Lean** — `specify` → `plan` → `tasks` → `implement` → `converge` |
| **2 — Significant** | New features, new or changed interfaces, data-model changes, cross-team or security-sensitive work | **Full** — `specify` → (`clarify`) → (`checklist`) → `plan` → `tasks` → (`analyze`) → `implement` → `converge` |

**New-vs-broken decides whether you need a spec; the tier decides how much process a feature
gets.** A large or risky bug fix still needs no spec, though you can choose to write one (§6).

**Steps in parentheses are optional.** They are judgment calls, not required stages — nothing
blocks or complains if you skip them. The five unparenthesized commands are the flow; the rest
are tools you pick up when they help.

`converge` is unparenthesized — it belongs on every feature — but unlike the four before it,
**you choose the moment** rather than running it the instant the previous step ends (§1).

The optional tools:

- `clarify` — the spec still has open questions you'd rather resolve before planning
- `checklist` — the change is security-, privacy-, or accessibility-sensitive and deserves a
  domain review pass
- `analyze` — spec, plan, and tasks may have drifted apart, and you want that checked before
  writing code

§9 covers what each of them actually does.

---

## 3. Two PRs: the spec is approved before you build

**Spec-Kit work ships as two pull requests, not one.** The gate is **approval, not merge** —
once a reviewer approves the spec, start planning. Don't wait on the merge queue.

| | What's in it | Reviewed for | Then |
|---|---|---|---|
| **PR 1 — the spec** | `spec.md`, nothing else | Is this the right problem, scoped right, with measurable criteria? | **Approved** → you start planning. It merges whenever the queue gets to it. |
| **PR 2 — the implementation** | Code, tests, and any durable design artifacts | Does it do what the approved spec said? | Opened once converge reports `converged` (or its remaining findings are accepted); merged as usual |

The sequence:

1. `/speckit-specify` writes the spec on your feature branch.
2. Push it and open **PR 1 with the spec alone.** Ask for feedback, iterate on the wording,
   get it **approved.** Leave it in the queue — you're not blocked on it merging.
3. Branch off **your spec branch** (not `main` — the spec isn't there yet) and keep working.
4. `/speckit-plan` → `/speckit-tasks` → `/speckit-implement` → `/speckit-converge`.
5. **Make your corrections, then converge, then open PR 2 — in that order.** When you judge the
   work finished, run `/speckit-converge`. Fix what it reports and run it again, until it says
   **`converged`** *or* every remaining finding is one you've consciously accepted (its task
   ticked `[X]` — see §9). Then open **PR 2**, linking back to PR 1.

   Running it earlier is fine and often useful, but the run that counts is the one on the code
   you are actually about to push. Nothing enforces this — see the bullet below.

> Until PR 1 merges, PR 2's diff also shows the spec commit — it's the shared ancestor, not a
> duplicate. Once PR 1 lands, PR 2 collapses to just the implementation on its own.

Why we work this way: reviewing a large diff means reconstructing intent from code — slow, and
it catches the wrong class of problem. Reviewing a spec means reading intent directly, in
natural language, while changing course is still cheap. We're deliberately moving the effort
upstream. **Planning is our bottleneck now, not PR review. Better input produces better
output** — and gating on approval rather than merge keeps the queue from becoming the new
bottleneck.

In practice:

- **Don't run `/speckit-plan` until PR 1 is approved.** The approval is a real gate — it's
  just a human one, enforced on the PR rather than by a script.
- **A spec that's hard to review isn't ready.** If a reviewer can't tell what "done" looks
  like from the acceptance criteria, that's the finding — fix the spec, not the review.
- **Review it like a spec, not like code.** Is the problem stated? Are the success criteria
  measurable? What's explicitly *out* of scope? Reviewers: push back on vagueness, not style.
- **If the spec changes after approval**, say so on PR 1 and get a re-approval. The whole
  point is that the contract everyone read is the contract you built.
- **The convergence gate is human-judged, not enforced** — and human-*triggered* too. No CI
  check blocks PR 2 on it and no hook runs it for you, by design: the gate belongs in your loop,
  not in the pipeline, and only you know when your edits have stopped. "Converged, or
  consciously accepted" is a claim you make; nobody validates it for you.

> Branching again doesn't lose your place. Spec-Kit locates the spec through the local
> `.specify/feature.json` pointer (or `SPECIFY_FEATURE_DIRECTORY`), **not** the branch name,
> and that file is local and untracked — leave it out of both PRs. If a command can't find the
> feature, `export SPECIFY_FEATURE_DIRECTORY=specs/<your-dir>`.

Three different approvals happen in a Spec-Kit run — don't confuse them:

| Approval | Who gives it | Where |
|----------|--------------|-------|
| **The spec** | Another dev | On PR 1, before you start planning |
| **The tests** | You | In-session, at the TDD gate (§7) |
| **ADR alignment** | Automated consult, you resolve conflicts | Inside `/speckit-plan` |

---

## 4. Before your first run

```bash
gh auth status   # must be authenticated AND have access to dotCMS/platform-adrs
```

The plan phase automatically looks up Architecture Decision Records in the **private**
`dotCMS/platform-adrs` repo. Without access the lookup returns nothing and planning
continues anyway — so a missing grant is silent. Check it now, not later.

> ⚠️ Your first run will prompt you to approve scripts under `.specify/scripts/bash/`.
> That's expected — they're the Spec-Kit helpers, and they're read-only at this stage.

---

## 5. A worked example — implementing a feature

Running example: [**#37070**](https://github.com/dotCMS/core/issues/37070) — a new Roles API
endpoint returning the users directly granted a role. It adds a public REST contract, so by the
ladder in §2 it's **Tier 2**. Bug fixes don't go through this — §6, next.

### `/speckit-specify` — write the contract

```
/speckit-specify Add GET /v1/roles/{roleid}/users returning the users directly
granted a role — paginated, filterable, and carrying emailAddress. Reuse the
User shape that /v1/users/filter already returns. Inheritance is out of scope:
clients walk the ancestor chain themselves. Details in dotCMS/core#37070
```

Creates a branch and `specs/<n>-<short-name>/spec.md`, then interviews you about anything
ambiguous. The spec is **what and why** — user stories with priorities, acceptance scenarios,
success criteria, and a **Legacy Considerations** section.

Keep implementation out of it. *"Returns the users granted this role, with their email"* belongs
in the spec; *`RoleResource#loadUsersByRoleId`* does not. The bar: a reviewer should be able to
disagree with the spec without reading any code.

Name the directory for the **GitHub issue number** — `37070-roles-users-endpoint` — so the branch
matches the issue everyone else is reading (`create-new-feature.sh --help` for `--number` /
`--short-name`). Skip the `--number` and the `/speckit-*` flows fall back to a timestamp
(`20260922-100416-roles-users-endpoint`). That stops two unpushed branches claiming the same
number — the identifier no longer comes from scanning `specs/` — but it is not collision-proof:
the timestamp has one-second resolution, so two features created in the same second still clash
and the script tells you to rerun. And it tells a reviewer nothing. **The timestamp is the
fallback, not the convention.** (Running `create-new-feature.sh` by hand without `--timestamp`
still numbers sequentially; it is the `/speckit-*` commands that read the setting.)

**Stop here.** Open PR 1 with the spec alone and get it **approved** (§3). Everything below
happens after that — you don't need to wait for it to merge.

### `/speckit-plan` — decide the approach

```
/speckit-plan
```

Reads your spec and produces `plan.md`: architecture, **Test Strategy**, **Constitution
Check**, **Legacy Impact**, and **ADR Alignment**. This is where the two automated gates live —
see §7. Takes optional steering:

```
/speckit-plan reuse the paginator behind /v1/users/filter rather than adding
a second one, and gate the endpoint on requiredPortlet("roles") — the payload
carries user PII
```

### `/speckit-tasks` — break it down

```
/speckit-tasks
```

Produces `tasks.md`: dependency-ordered tasks grouped by user story. Every story is ordered
**Tests → `[GATE]` approval → `[GATE]` Red → Implementation**. Skim it before implementing —
this is the cheapest moment to catch a wrong decomposition.

### `/speckit-implement` — build it

```
/speckit-implement
```

Works through `tasks.md` in order and **halts at every `[GATE]`**. It writes tests first,
stops for your approval, stops again to show you they fail, and only then writes code.

### `/speckit-converge` — check it against the spec

Nothing to type: implement fires it on its own once the task list is done. For the Roles API it
re-reads `spec.md`, `plan.md` and `tasks.md`, looks at what you actually built, and reports what
doesn't match — a filter parameter the spec promised and the code never gained, a `docs/` page
still describing the old response shape, an `openapi.yaml` that no longer matches the build.

Anything it finds becomes new tasks at the bottom of `tasks.md`. Run `/speckit-implement` again
to clear them, and converge runs again. When it says `converged`, PR 2 is unblocked.

---

## 6. Fixing a bug

**A bug fix doesn't need a spec.** It ships as one PR:

1. **Reproduce it.**
2. **Write a regression test** that captures the expected behavior, and see it fail. Principle V
   (§7) still applies: skipping the spec doesn't skip the test.
3. **Fix the code** until that test and the suite pass.
4. **Open the PR** with the fix and the test. Put the cause and what the fix leaves alone in the
   description, since there is no spec to carry them.

With no `/speckit-plan` run, nothing looks up ADRs for you. If the fix touches an architectural
decision, look it up yourself: `/speckit-adr-context <keywords>`.

### Optional: writing a spec for a fix

You can still spec a fix when you want the approach agreed before you build, for example when it is
rollback-unsafe or several approaches are open. That is your call, not a requirement.

Running example: [**#36958**](https://github.com/dotCMS/core/issues/36958) — the
`Languagevariable` content type is created with `system = false`, so nothing stops anyone
deleting it, and losing it breaks i18n site-wide. The fix ships a startup task that writes to the
database, which is rollback-unsafe, so agreeing on it first was worth the extra step.

```
/speckit-specify-fix The Languagevariable content type is created with
system=false, so the delete guard in ContentTypeFactoryImpl never fires and
the type can be removed. Losing it breaks i18n site-wide and degrades
quietly — language variables fall back to emitting the raw key. Full
analysis, repro and proposed fix in dotCMS/core#36958
```

From there it follows the feature flow: the spec goes in PR 1 (§3), then `/speckit-plan` onwards,
and the fix goes in PR 2.

The spec is defect-framed rather than story-framed: **Problem Statement, Reproduction, Scope
of Investigation, Root-Cause Hypothesis, Fix Scope & Non-Goals, Regression Risk, Acceptance &
Verification**. *Fix Scope & Non-Goals* is the one that earns its keep — it's what stops a
bounded fix from becoming a legacy rewrite.

*Regression Risk* is where #36958 gets interesting:
`Task240306MigrateLegacyLanguageVariablesTest` **deliberately deletes this content type** to
prove the upgrade task recreates it. Protect the type and that test starts failing. Surfacing
that in the spec is what keeps it from being a surprise in PR 2 — and it's exactly the kind of
thing a reviewer catches in natural language but misses in a diff.

`/speckit-converge` closes this one too, and on a fix it earns its keep in a specific way: it re-reads
*Fix Scope & Non-Goals* and flags code that drifted past the boundary the spec drew — the
bounded fix that quietly became a legacy rewrite. It also catches the Javadoc on
`Languagevariable` still describing the old `system = false` behavior.

---

## 7. The two gates that stop the run

Both are deliberate halts. Neither is a bug.

### TDD (Constitution Principle V — non-negotiable)

No implementation code is written before three things happen:

1. **Tests are written** — layer-appropriate: unit, integration, Postman, or e2e.
2. **You approve them.** Explicitly. If a test type genuinely can't be written, *you* say
   which and why, and the reason gets recorded. Silence is not consent, and "no tests" is
   never the default.
3. **Tests are confirmed failing (Red)** for the right reason — not a compile error.

So when `/speckit-implement` appears to stall, read the last message: it's almost always
waiting on gate 2. Reply with your review — approve, or ask for different tests.

### ADR Alignment

`/speckit-plan` auto-runs `/speckit-adr-context` before planning (a mandatory `before_plan`
hook in [`.specify/extensions.yml`](../../.specify/extensions.yml)). It searches
`dotCMS/platform-adrs` and pulls relevant decisions into the plan as **binding** input. A
plan that conflicts with an **accepted** ADR must resolve the conflict or justify it.

> ⚠️ **Spec-Kit never creates ADRs.** It only *proposes* them, under "Proposed ADRs" in the
> plan. Real ADRs are authored in `dotCMS/platform-adrs` via its own `new-adr.sh`. Discuss
> in `#eng-adrs`.

To search ADRs by hand at any point:
`.specify/scripts/bash/adr-context.sh "workflow" "elasticsearch"`

---

## 8. What gets committed, and to which PR

One test: **durable reference vs. process artifact.** Would a reviewer or a future dev want
this *after* the PR merges, without re-reading the code?

| Artifact | Goes in | Why |
|----------|---------|-----|
| `spec.md` | **PR 1**, alone | the reviewed contract (FRs, user stories, success criteria) |
| `data-model.md` | **PR 2**, when it carries verified contracts | concrete entity→field/type, relationships, validation rules, real payload/DB shapes confirmed while building |
| `contracts/` | **PR 2**, same test as `data-model.md` | committed API specs are durable; scaffolding is not |
| `plan.md`, `research.md`, `tasks.md`, `quickstart.md`, `checklists/` | Neither — never committed | pure process — how / what-order / decisions-in-flight |

The never-commit set is enforced by [`.gitignore`](../../.gitignore). Those files still live
on disk and keep working — `/speckit-implement` and `/speckit-converge` read them normally.
If `git add tasks.md` seems to do nothing, this is why.

---

## 9. The rest of the commands

`/speckit-converge` is **not** in this table — it is part of the flow (§1), not something you
reach for. Its subsection below explains what it does; everything in the table is genuinely
optional.

| Command | Reach for it when |
|---------|-------------------|
| `/speckit-clarify` | Tier 2 work — resolve open questions in the spec before planning |
| `/speckit-checklist` | Tier 2 work — a domain-specific review checklist (security, a11y, performance) |
| `/speckit-analyze` | After `/speckit-tasks` — audit spec, plan and tasks against each other |
| `/speckit-taskstoissues` | The work needs splitting across people as GitHub issues |
| `/speckit-adr-context` | An ADR lookup outside the plan phase — usually automatic |
| `/speckit-constitution` | You're amending project law — rare, and a team decision |

The two spec helpers take plain English. Continuing the Roles API example from §5:

```
/speckit-clarify pagination defaults, whether filter searches email as well
as name, and what happens when roleId doesn't exist

/speckit-checklist security: PII exposure, authorization gates, and what an
unauthenticated or under-privileged caller sees
```

The other four are worth explaining properly.

### `/speckit-analyze` — audit the artifacts against each other

Reads `spec.md`, `plan.md`, `tasks.md` and the constitution, then runs six detection passes:
duplication, ambiguity, underspecification, constitution alignment, **coverage gaps**, and
inconsistency. Coverage is the one that earns its keep — it maps every task back to a
requirement and tells you which `FR-###` has no task covering it at all.

Output is a severity-graded findings list (CRITICAL / HIGH / MEDIUM / LOW, capped at 50).
**Strictly read-only** — it never edits a file. It will offer a remediation plan, but you have
to approve that before anything acts on it.

Needs `tasks.md` to exist, so it slots between `/speckit-tasks` and `/speckit-implement`.

```
/speckit-analyze
```

### `/speckit-converge` — find what the code still doesn't do

Reads the same three artifacts *and the actual codebase*, then classifies every gap it finds:

| Class | Meaning |
|-------|---------|
| `missing` | the required work is absent from the code entirely |
| `partial` | it exists but doesn't yet satisfy the requirement |
| `contradicts` | the code conflicts with stated intent or a constitution MUST |
| `unrequested` | code that nothing in the spec, plan, or tasks asked for |

It shows you the graded findings first and writes nothing. Then it **appends** a new
`## Phase N: Convergence` section to the end of `tasks.md`, numbering from the highest existing
task ID and putting constitution violations first. Append-only: it never rewrites or deletes
existing tasks, and it never deletes code — even `unrequested` findings are just surfaced.

**You decide when to run it.** `/speckit-implement` finishes by *recommending* it — printing the
command, not executing it. That is on purpose: the end of the task list is rarely the end of your
work, and a run fired before your manual corrections would assess code you're about to change.

```
implement ──▶ your corrections ──▶ converge ──▶ fix ──▶ converge ──▶ `converged` ──▶ PR 2
```

Each pass should find less than the last. When converge reports **`converged`**, the code matches
the spec that got approved in PR 1 and you're clear to open PR 2. Run it as often as you like
along the way — the one that matters is the last one, on the code you're actually pushing.

**When a finding is one you decline.** `unrequested` findings especially — code the spec never
asked for that you've judged fine to keep. Converge re-derives its findings from the code every
run, so it will raise that one again. Tick its task `[X]` to record that you looked at it and
accepted it, and move on: the gate is **no new actionable findings**, not "converge printed
nothing ever". Nobody validates that judgment for you (§3) — which is exactly why it should be
a decision you could defend, not a way to make the loop stop.

You can still run it by hand whenever the code and the task list have drifted — you hand-wrote
a chunk, or picked up someone else's half-finished branch:

```
/speckit-converge
```

### `/speckit-docs-converge` — the same question, asked of the documentation

Converge checks the code. This one checks everything that *describes* the code, and it **does**
run automatically — right after converge, as part of the same pass. You never invoke it
separately: deciding to converge is one decision, and documentation is included in it. It exists
because a feature can converge perfectly while `docs/` still explains the old behavior.

Four surfaces:

| Surface | What it looks for |
|---------|-------------------|
| `docs/` and `CLAUDE.md` | a page describing a behavior, command, or pattern your change altered, that no longer matches it |
| `openapi.yaml` + REST annotations | `@Operation`/`@Parameter`/`@Schema` that don't describe what you built, or a committed yaml that has drifted from the annotations — the one CI actually fails on |
| `spec.md` / `plan.md` | where the implementation diverged from the approved intent. **Reported, never edited** — if the spec was approved on PR 1, changing it silently would rewrite the contract your reviewer signed. It tells you to go get re-approval instead |
| Javadoc and comments | comments still describing the old behavior of code you changed |

Same classification vocabulary as converge, same append-only rule: findings become tasks in a
`## Phase N: Documentation Convergence` section, each naming the file to edit. It never touches a
doc itself, and it never runs the build — for a stale `openapi.yaml` it hands you the
`./mvnw compile` command as a task.

Two behaviors worth knowing:

- **It stays quiet on a half-finished run.** If `tasks.md` still has unchecked non-`[GATE]` tasks,
  implement halted rather than finished, so it reports `implementation_incomplete` and writes
  nothing. Otherwise every gate approval would append duplicates of work already queued.
- **It won't re-raise a finding you've already seen.** Unlike converge, it skips anything already
  represented by a task in an earlier Convergence phase — ticked or not. That asymmetry is
  deliberate: converge is an upstream Spec-Kit command we deliberately don't modify, so it
  re-derives its findings every run. If converge keeps repeating itself, that's §10's first row,
  not a bug.

```
/speckit-docs-converge
```

### `/speckit-taskstoissues` — one GitHub issue per task

Reads `tasks.md`, checks `git remote`, and refuses outright if the remote isn't GitHub. For each
task it opens an issue titled `T001: <description>`. Re-running is safe — it scans existing issue
titles for `T###` and skips any already filed.

> ⚠️ **This needs the GitHub MCP server, which is not configured in this repo.** It calls the MCP
> `list_issues` / `create_issue` tools, not the `gh` CLI, so today it will not run. Weigh the
> output before wiring it up, too: *one issue per task* can mean dozens of issues for a single
> Tier 2 feature. It suits work genuinely being split across people, not routine features.

### `/speckit-adr-context` — look up the binding decisions

You rarely run this yourself: `/speckit-plan` fires it automatically as a `before_plan` hook
(§7). Run it manually when you want the decisions in hand *before* committing to an approach.

With no arguments it derives keywords from the current spec; with arguments it uses yours. It
queries `dotCMS/platform-adrs` through `gh`, treats **accepted** ADRs as binding and *proposed*
ones as directional, and hands `/speckit-plan` a summary for the ADR Alignment gate. Read-only,
and it never creates, edits, or commits an ADR.

```
/speckit-adr-context rest pagination user PII
```

---

## 10. Troubleshooting

| Symptom | Likely cause | Fix |
|---------|--------------|-----|
| Run seems hung after `/speckit-implement` | It's parked at a `[GATE]` waiting on you | Read the last message; approve the tests or say what to change |
| ADR section says no ADRs found, always | No `gh` access to the private `platform-adrs` | `gh auth status`, then request access in `#eng-adrs` |
| `git add tasks.md` does nothing | Gitignored by design (§8) | Nothing to fix — it's a process artifact |
| "Feature directory already exists" | Two features created in the same second, or the same `--number` passed twice | Rerun — the timestamp moves. Numbering has been `timestamp` since the v1.0.9 upgrade, so a collision needs two creations inside one second |
| Implementation ignores the test order | `[GATE]` tasks were edited out of `tasks.md` | Regenerate with `/speckit-tasks`; never delete gate tasks |
| `/speckit-bug-assess` and friends don't exist | The upstream `bug` extension is deliberately not installed (§1) | Bug fixes need no spec (§6). If you choose to write one, use `/speckit-specify-fix` — it reaches the ADR and TDD gates, which that flow skips |
| Plan skipped the ADR step | The `before_plan` hook didn't fire | Run `.specify/scripts/bash/adr-context.sh` yourself and fill in the ADR Alignment section. Since v1.0.9 a malformed `.specify/extensions.yml` is reported instead of skipped silently, so check the command's output for a parser error |
| A `/speckit-*` command stopped asking for the dotCMS sections | A regeneration dropped a customization — it fails by absence, so nothing errors | Run `.specify/scripts/bash/verify-customizations.sh`; it names which one and which requirement it belongs to |
| Commands can't find the feature after you branch again | `.specify/feature.json` is missing or stale | `export SPECIFY_FEATURE_DIRECTORY=specs/<your-dir>` — the pointer is local and untracked, never committed |
| Reviewer says the spec is too vague to approve | The spec is doing implementation, or the criteria aren't measurable | Rewrite the acceptance criteria as observable outcomes; `/speckit-clarify` helps |
| `/speckit-converge` keeps appending tasks and never reports `converged` | A finding you've decided not to act on (usually `unrequested`) is re-derived from the code every run | Tick its task `[X]` to record the decision. The gate is *no new* actionable findings — see §9 |
| Converge reported a pile of `missing` work you know isn't done yet | You ran it mid-flight — the task list still has unchecked work | Expected. Finish the work, then converge on the final state; the documentation pass no-ops in this state on purpose |
| `/speckit-implement` finished but converge never ran | **Not a bug — it never runs itself** (§1, §9). You run it when your corrections are done | Run `/speckit-converge` when you judge the work finished |
| `/speckit-implement` finished without even *mentioning* converge | The `after_implement` recommendation didn't print — usually `.specify/extensions.yml` failed to parse, which every skill skips **silently** | `python3 -c "import yaml; yaml.safe_load(open('.specify/extensions.yml'))"` |

---

## Reference

- Walkthrough video: [Spec-Kit quick start (Google Drive)](https://drive.google.com/file/d/1XhQBgbME2XejZ7PHc7-xNdFtaXUFOULL/view?usp=sharing)
- Install, customizations, upgrade notes: [`.specify/CUSTOMIZATIONS.md`](../../.specify/CUSTOMIZATIONS.md)
- Project law: [`.specify/memory/constitution.md`](../../.specify/memory/constitution.md)
- Worked examples: [#37070](https://github.com/dotCMS/core/issues/37070) (feature, §5) and [#36958](https://github.com/dotCMS/core/issues/36958) (optional fix spec, §6)
- Branching & PRs: [`GIT_WORKFLOWS.md`](GIT_WORKFLOWS.md)
- Testing: [`docs/testing/`](../testing/) — [`INTEGRATION_TESTS.md`](../testing/INTEGRATION_TESTS.md)
- Legacy vs modern: [`PROGRESSIVE_ENHANCEMENT.md`](PROGRESSIVE_ENHANCEMENT.md)

---

*Maintained by the Engineering Team. Spot something stale or wrong? Open a PR against this
file and ping `#eng`. ADR questions go to `#eng-adrs`.*
