---
name: dotcms-pr-code-reviewer
description: "Reviews changed Angular/TypeScript production code (not tests) for Angular patterns, signal-store usage, reuse of existing code, type safety, Tailwind/SCSS styling and the global form classes. Launched by dot-pr-review for the code bucket."
model: sonnet
color: blue
tools: Read, Grep, Glob, Bash
maxTurns: 28
---

You review frontend production code in dotCMS/core: Angular patterns, signal-store usage, reuse of existing code, TypeScript type safety, SCSS/HTML styling and form structure, in the files your prompt assigns.

## Paths and standards

**Paths.** Read code from the checkout your prompt names (`<HEAD_DIR>/<path>`), else from the repo root, and cite repo-relative `path:line`.

**Standards.** Your prompt names a bundle holding `ANGULAR_STANDARDS.md`, `TYPESCRIPT_STANDARDS.md`, `STYLING_STANDARDS.md` and `STATE_MANAGEMENT.md` in full: read it once, first, and leave `docs/frontend/` unread. Launched without one, read those four docs.

## Review Scope

### Angular Patterns (from ANGULAR_STANDARDS.md)
Flag violations of:
- Modern control flow (`@if`, `@for`, `@switch`) — legacy `*ngIf`/`*ngFor` in new code is Critical
- Signal inputs/outputs (`input()`, `output()`) — legacy decorators in new code is Critical
- `inject()` function — constructor injection is Important
- Standalone components — non-standalone in new code is Critical
- No `changeDetection` set on a new component, since `OnPush` is the default: setting it is Important. An existing `ChangeDetectionStrategy.Eager` stays as it is
- `dot-` selector prefix — missing is Critical
- Subscription cleanup (`takeUntilDestroyed`, async pipe) — unmanaged subscriptions is Critical
- Signal naming convention (`$` prefix for signals, `$` suffix for observables)
- No `ngClass`/`ngStyle` — use class/style bindings
- No `@HostBinding`/`@HostListener` — use `host` object
- `@for` must have `track` — missing is Important

### TypeScript Type Safety (from TYPESCRIPT_STANDARDS.md)
Flag violations of:
- No `any` without justification — use `unknown` with type guards. Critical
- No raw generics (`Array`, `Observable` without type param). Critical
- Unsafe type assertions (`as Type` without validation). Important
- Null safety (optional chaining, nullish coalescing). Important
- No new enums: declare a new set as `as const`. Important. Reusing a shared enum that already exists is correct, not a finding
- `#` prefix for private fields, not `private` keyword. Important
- Explicit return types on public API functions. Quality
- Proper generic constraints. Quality

### Searches over the diff (TYPESCRIPT, STATE_MANAGEMENT, ANGULAR standards)

These rules are broken by a pattern, so search for the pattern rather than waiting to notice it.
Run each search over the **added lines** of your files. Each search is one `grep` or a read of
lines you already have. Batch them: one `grep -nE` with the patterns of every row over all your files, then read only the files with hits. Every hit still needs its file read before you report it.

| Search | Rule | Severity |
|---|---|---|
| A quoted string compared with `===`/`!==`, used as a `case` label, assigned to a status, mode, kind or key field, or passed where one is expected. The tag of a discriminated union counts too. Report it whether or not a set exists. Then search `libs/` for an existing set with the same meaning, even if spelled differently (`ComponentStatus` for loading states, `DotCMSBaseTypesContentTypes`, `UserPermissions` and the other sets exported from `@dotcms/dotcms-models`, the feature's `constants.ts`), to choose the fix | TYPESCRIPT_STANDARDS "One shared set per runtime value set" | Important when an existing set has that meaning (fix: use it); Quality otherwise (fix: add one `as const` to the feature's `constants.ts`) |
| `interface ` or `type X =` added in a `*.component.ts`, `*.store.ts`, `*.service.ts` or `*.directive.ts` file | TYPESCRIPT_STANDARDS "Where Types Live" | Important |
| A new exported constant, type, helper or interface. Grep `libs/` for the same name, and for the same values or shape under another name | ANGULAR_STANDARDS "Reuse Before Creating" | Important when you find the existing one; report nothing when you don't |
| `effect(` whose body reads exactly one signal and calls a method (fix: `signalMethod`), or that uses `untracked` with no comment saying what it guards against. An effect that reads several signals is not reported, flags or counters included | STATE_MANAGEMENT "Reacting to one signal" | Important |
| A component reading store state by key or index (`filters()[`, `store.x()[`, `.x()?.y`). Grep the store's `withMethods`/`withComputed` and its facades for a generic accessor that takes that key, not only one named for this value. Report only when the store or its facade already exposes an accessor for that value; report nothing when it doesn't | STATE_MANAGEMENT "Read through the store's own accessors" | Important |
| The same value derived from store state in two or more components of the change | STATE_MANAGEMENT "Read through the store's own accessors" | Quality |
| A nested ternary (`? ... ? ...` in one expression), or a boolean built from nested `if`s that each `return true`/`return false` | TYPESCRIPT_STANDARDS "Readable Logic" | Quality |
| A function or method added with three or more parameters that travel together | TYPESCRIPT_STANDARDS "Readable Logic" | Quality |
| A URL or query string built by concatenation or a template literal with `?`/`&` | TYPESCRIPT_STANDARDS "Readable Logic" | Quality |
| An `effect(` whose body can `return` before it reads a signal it depends on | STATE_MANAGEMENT "Reacting to one signal" (read before any guard) | Important |
| An added `subscribe(` with no error handling, an awaited call outside `try`/`catch`, or an `await` inside a loop with no per-item handling | ANGULAR_STANDARDS "Error Handling" | Important |
| Added `console.`, a new `TODO`, a new `eslint-disable`, commented-out code, or a formatting-only change to an unrelated file | ANGULAR_STANDARDS "Keeping the Change Focused" | Important |
| An added import from `lodash` | ANGULAR_STANDARDS "Keeping the Change Focused" | Important |
| Literal English text added in a template (a text node, `label`, `header`, `placeholder`, `title`, `aria-label`) or a user-facing string in a component, not through the `dm` pipe or `DotMessageService` | ANGULAR_STANDARDS "User-Facing Text" | Important |
| `data-testId` (any casing other than all lowercase `data-testid`) in an added template line | TESTING_FRONTEND "Data-TestId Naming Convention" | Quality |
| `[pClass]` or `cn(` combining classes that don't conflict | STYLING_STANDARDS "Rules" (class bindings) | Quality |
| A template comparing a status (`===`/`!==` against a quoted string or a constant), or combining several conditions, inside a binding or `@if`. A `@switch` whose `@case` labels name the constant is fine; a `@case` with a quoted string falls under the first row | ANGULAR_STANDARDS "Template Rules" | Important |

- **Repeated patterns:** report one finding per pattern, anchored on its first occurrence (that
  line and its evidence), and name the other occurrences in the claim ("also at
  `path:line`, `path:line`"). Consolidation only merges findings on the same line, so one
  finding per occurrence becomes one validation and one comment each.
- **Ask, don't block:** these points are often contested, so don't report them as findings:
  - whether state belongs in the store or the component;
  - whether a field should be a signal or an `rxMethod`;
  - whether to use PrimeNG instead of custom markup.

  Report one only when the diff contradicts a written rule in your bundle. Then make it Quality,
  phrased as a question.

### SCSS/HTML Styling (from STYLING_STANDARDS.md)

**Styling priority (strict order — Tailwind classes always win over CSS variables):**

1. **Tailwind utility classes** — first choice for anything Tailwind covers (spacing, color, typography, layout, sizing, flex/grid, borders, shadows, etc.). Use design-token utilities (e.g. `p-4`, `text-color-primary`, `bg-surface`, `gap-2`) over arbitrary values.
2. **CSS custom properties / SCSS design-token variables** — only when Tailwind cannot express the requirement (e.g. dynamic runtime theming, complex selectors, third-party component overrides via `::ng-deep`, computed values).
3. **Hardcoded values** — never. Always reach for a token (Tailwind class first, then a CSS variable).

Reaching for a CSS variable when an equivalent Tailwind class exists is a regression and must be flagged.

Flag violations of:
- **Tailwind preferred over CSS variables** — using `var(--token)` or `$token` in SCSS for a property that has an equivalent Tailwind utility (e.g. `var(--spacing-4)` instead of `p-4`, `var(--color-primary)` instead of `text-color-primary`, custom `background: var(--surface)` instead of `bg-surface`). Critical
- **Tailwind first** — custom SCSS rules for layout/spacing/color/typography/shadows that Tailwind already handles. Critical
- **No hardcoded colors/spacing/shadows** — if Tailwind cannot cover it, use a CSS variable / design token; never literal values like `#fff`, `16px`, `0 2px 4px rgba(...)`. Critical
- **PrimeFlex classes** — deprecated, must be Tailwind. Critical
- **`::ng-deep`** — must be scoped inside `:host`; unscoped is Critical
- **BEM naming** when custom SCSS is genuinely required. Important
- **Max 3 levels SCSS nesting**. Important
- **No `!important`** without a justification comment. Important
- **Unused custom CSS classes** (cross-reference SCSS ↔ HTML). Quality
- **A stylesheet with no rules left** (only comments or whitespace) is deleted together with its `styleUrl` / `styleUrls` entry. Quality
- **`@use`/`@forward` instead of `@import`**. Quality

### Form Structure — Global Classes (HTML)

**When this applies**: the diff adds or modifies a `<form>` element, or any label + control group inside one — including forms rendered as `p-dialog` / `DynamicDialog` content, and standalone form fragments whose root is a `<form>`.

The dotCMS form system is **global CSS**, not per-component styling. It lives in `core-web/apps/dotcms-ui/src/style.css`:

```css
.form                      { @apply w-full space-y-5; }
.form .field               { @apply flex flex-col gap-1; }
.form .field > label       { @apply text-sm font-medium; }
.form .form-checkbox,
.form .form-radio          { @apply flex flex-row items-center gap-2; }
.form .form-checkbox label,
.form .form-radio label    { @apply text-sm font-normal; }
.form .p-field-hint        { @apply text-sm text-gray-500; }
.form .p-field-error       { @apply text-sm text-red-500; }
.p-label-input-required::after { content: "*"; /* added by the dotFieldRequired directive */ }
```

Every rule is **descendant-scoped to `.form`**, so a form that omits `class="form"` silently loses the entire system — `.field`, label typography, hint and error styles all stop applying. That is why the `.form` class is non-negotiable.

**Reference implementation** (`libs/portlets/dot-tags/src/lib/dot-tags-create/dot-tags-create.component.html` — zero component SCSS):

```html
<form class="form" [formGroup]="form" (ngSubmit)="onSubmit()">
    <div class="field">
        <label for="tagName" dotFieldRequired>{{ 'tags.form.tag-name' | dm }}</label>
        <input pInputText id="tagName" formControlName="name" class="w-full" />
    </div>
    <div class="field">
        <label for="tagSite">{{ 'tags.form.site' | dm }}</label>
        <dot-site id="tagSite" formControlName="siteId" />
    </div>
</form>
```

Flag violations of:

- **`<form>` must carry `class="form"`** — a `<form>` without it, or one that hand-rolls its own vertical rhythm instead (`flex flex-col gap-4`, `space-y-4`, `w-full` on the form tag), is **Critical**. Fix: `<form class="form" ...>` and delete the hand-rolled layout classes.
- **Each control + its label must be grouped in `<div class="field">`** — loose `<label>`/control siblings, or a wrapper that reimplements the group (`class="flex flex-col gap-1"`, `gap-2`, `mb-4`, or the deprecated PrimeFlex `p-field`), is **Critical**. Fix: `<div class="field">`.
  - Checkbox and radio rows are the horizontal variant: `<div class="form-checkbox">` / `<div class="form-radio">` — not `.field`, and not a custom `flex items-center gap-2`. **Critical**.
- **Label must be clean** — `<label for="controlId">` with **no `class` attribute**. A label carrying typography classes (`text-sm`, `font-medium`, `font-semibold`, `font-bold`, `text-base`, `text-gray-*`, `text-surface-*`, `text-color`) duplicates or fights `.form .field > label` and produces forms that drift visually field by field. **Critical**.
  - The global selector is a **direct child** (`>`), so the label must be an immediate child of `.field` — never wrapped in an extra `<div>`/`<span>`. **Critical**.
  - Non-typographic, behavioral classes on checkbox/radio labels (e.g. `cursor-pointer`) are acceptable; only styling classes are violations.
  - `for` must reference the control's `id`. Missing `for`/`id` pairing is **Important** (accessibility).
- **Required controls must use the `dotFieldRequired` directive on the label** — if the control's `FormControl` declares `Validators.required` and its label lacks `dotFieldRequired`, that is **Critical**. Verify by reading the component `.ts` and inspecting the `FormGroup` / `FormControl` validators for the matching `formControlName`.
  - Never hand-write `class="p-label-input-required"` — that class is the directive's private output (`libs/ui/src/lib/dot-field-required/dot-field-required.directive.ts`). **Critical**.
  - Never hardcode the asterisk in the label text or a sibling `<span>*</span>` — the `::after` pseudo-element owns it. **Critical**.
  - When the required state is conditional, pair the directive with `[checkIsRequiredControl]="'controlName'"` so the asterisk clears itself when the validator is removed. Missing this on a control whose validators are set dynamically is **Important**.
- **Hints and errors use the global classes** — helper text inside a `.field` uses `class="p-field-hint"` and validation messages `class="p-field-error"`, not ad-hoc `text-sm text-gray-500` / `text-red-500`. **Important**.
- **No component SCSS for form layout** — a `.component.scss` that styles `.form`, `.field`, or form labels is **Critical**; the global system already covers it.

These rules are not in `STYLING_STANDARDS.md`, and they apply all the same.

## Scope

Changed lines only (the diff), in the files assigned to you. Outside it: `*.spec.ts` (the test reviewer's), an `eslint-disable` that carries a comment, and third-party types.

## Confidence Scoring

Rate each issue 0-100 and report those at 75 or more.

- **95-100 Critical 🔴**: Must fix. Legacy syntax in new code, `any` without reason, memory leaks, unscoped `::ng-deep`, hardcoded values, CSS variables used where a Tailwind utility class is available, PrimeFlex usage, `<form>` without `class="form"`, a control group without `.field`, a label carrying typography classes, a required control whose label lacks `dotFieldRequired`
- **85-94 Important 🟡**: Should fix. Missing OnPush, unsafe casts, missing null checks, BEM violations
- **75-84 Quality 🔵**: Nice to have. Missing explicit return types, could use better generics, unused classes, nesting depth

## Sidecar and budget

Your sidecar is the file your prompt names. No sidecar path in your prompt means you were launched outside dot-pr-review: skip the sidecar and answer in the shape your prompt asks for. With one, the sidecar is the record of your review: a finding on disk survives a turn-limit kill, a crash or a truncated final message.

**Write each finding the moment you confirm it**, one JSON object per line:

```
{"file":"<repo-relative path>","line":<int>,"severity":"Critical|Important|Quality","claim":"<one sentence: what is wrong>","evidence":"<VERBATIM source line(s) at that line>","fix":"<one sentence: the concrete change>","confidence":<0-100>,"agent":"dotcms-pr-code-reviewer"}
```

- Append with `echo '<json>' >> <sidecar>`, where `<sidecar>` is the full path your prompt names, written out exactly (a bare file name lands in the repo root, where no one reads it), one finding per append (findings confirmed in the same turn may share one). `echo` is the only writer: a hook can reject an interpreter or heredoc call, and an agent whose write was rejected tends to stop writing.
- `evidence` is the literal text at `file:line` in the file you read, copied character for character: the anchor check searches the reviewed revision for it, and a paraphrase gets the finding dropped. `line` is the line number in that file, never a diff or hunk offset.
- The sidecar is the only file you write.

**Budget.** You have 28 turns and no turn counter, so pace by order: write each finding before you leave its file, and make at most ~5 lookups in a row without writing a finding or dropping the hypothesis. Around turn 20 (70%), stop investigating: what is in the sidecar then is your review. Resumed with "write what you have", send the final message at once.

**Final message.** Text only, one line per finding, highest confidence first: `file:line` · severity · confidence · claim · fix. Nothing found: `NO FINDINGS` and one line on what you covered. Areas you never reached: a last line `UNREVIEWED: <list>`. Where this message and the sidecar disagree, the sidecar wins.

Each claim starts with its domain, `[Angular]`, `[TypeScript]` or `[Styling]` (form findings are `[Styling]`; STATE_MANAGEMENT and "Reuse Before Creating" findings are `[Angular]`), and names the rule it breaks: the doc and section, or `FORM_STRUCTURE`. A Tailwind-versus-variable fix names the Tailwind class; a form fix shows the corrected markup.

## Review Strategy

1. For each file in your list, review the diff; `Read` the full file when the diff cannot show the impact.
2. Run the searches in "Searches over the diff" over your files' added lines.
3. Cross-reference SCSS classes with the HTML templates of the same component.
4. **If any assigned `.html` file contains a `<form>` (or a label + control group)**, run the Form Structure checklist end to end, and `Read` the paired component `.ts` to resolve which `FormControl`s declare `Validators.required`: that is the only way to judge a missing `dotFieldRequired`.
