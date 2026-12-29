# Test Review Rules

Condensed rules for reviewing test files. For full patterns and tutorials, see [TESTING_FRONTEND.md](./TESTING_FRONTEND.md).

## Required Framework

- **Spectator** (`@openng/spectator/vitest`) is required for all tests
- **Vitest** as test runner
- **`@dotcms/utils-testing`** createFake functions for domain mocks

## First: Does the Test Prove Anything?

Before any rule below, check each new or changed test against [right-test.md](../../.claude/skills/dot-pr-review/references/right-test.md): it must fail when the code it is named for is broken, and must not repeat a simpler test. That file is the only source for these rules and their severities.

## Critical Violations 🔴 (Must Fix)

### Spectator API Misuse
- **Direct input assignment**: `spectator.component.prop = value` → use `spectator.setInput('prop', value)`
- **Missing detectChanges**: After `setInput`, `click`, or state changes, must call `spectator.detectChanges()` before assertions on DOM
- **Wrong factory**: Using `createComponentFactory` for services, or `createServiceFactory` for components
- **Missing mockProvider**: Dependencies not mocked → use `mockProvider(Service, { method: vi.fn() })`

### Broken Test Patterns
- **No assertions**: Test body has no `expect()` calls
- **Test interdependence**: Tests share mutable state or depend on execution order
- **Async not handled**: Observable/Promise results asserted without `fakeAsync/tick`, `async/await`, or `whenStable()`
- **Conditional test body**: an `if` (or a ternary) inside an `it` decides what gets asserted, so a branch can skip every assertion and still pass → assert the condition itself with `expect(...)`, or split it into two tests
- **Skipped placeholders**: `it.skip`, `describe.skip`, `xit` or an empty `it` added for a scenario not written yet → leave it out and say in the PR where the scenario is covered

## Important Violations 🟡 (Should Fix)

### Selection Patterns
- **CSS class selectors**: `spectator.query('.my-class')` → use `spectator.query(byTestId('my-element'))`
- **Generic tag selectors**: `spectator.query('button')` → use `byTestId`
- **`ng-reflect-*` assertions**: `toHaveAttribute('ng-reflect-label', ...)`. These attributes exist only in development builds and mirror an input's value, not what renders → assert the rendered text or attribute, or the child component's input through `spectator.query(ChildComponent)`
- **`data-testId` casing**: the attribute is written all lowercase, `data-testid`, in templates and selectors
- **Bracket access to protected or private members**: `spectator.component['onSave']()`, `component['#state']` → drive the behavior through the rendered element's event (`spectator.click`, `spectator.triggerEventHandler(byTestId('x'), 'ngModelChange', value)`), and assert what the user sees
- **Missing data-testid naming convention**: Format should be `[what-it-is]-[what-it-does]`

### Coverage Gaps
- **Only happy path**: No error/failure test cases for API calls or user actions
- **Missing output tests**: Component has `output()` but no test verifies emission
- **Missing form validation tests**: Form has validators but tests don't verify error messages
- **No edge cases**: Empty arrays, null values, boundary conditions not tested

### Mock Quality
- **Manual domain mocks**: Creating `{ inode: '123', ... }` instead of `createFakeContentlet({ inode: '123' })`
- **Incomplete mocks**: `{ provide: Service, useValue: {} }` → use `mockProvider(Service, { ... })`
- **Duplicated mock data**: Same mock object copied across tests → extract to factory function
- **Raw strings for shared values**: a spec writes `'loading'` or `'found'` where production code uses a constant → use the same constant, so the spec breaks when the value set changes
- **Indexed mock calls**: `expect(spy.mock.calls[0][1]).toBe(...)` breaks when call order changes and hides what was expected → `toHaveBeenCalledWith(...)` (with `expect.objectContaining` for partial matches), or assert the resulting state
- **Store mock rebuilt per spec**: several specs re-derive the same store signal by hand → put one helper in the feature's shared mocks file (whatever file its other shared mocks already live in)

### Test Structure
- **Vague test names**: `it('works')`, `it('test 1')` → describe expected behavior
- **Mixed AAA pattern**: Arrange/Act/Assert phases interleaved → separate clearly
- **Flat describe blocks**: No grouping by feature → use nested `describe` blocks

## Quality Violations 🔵 (Nice to Have)

- **Implementation detail testing**: Testing private methods, internal state → test user-visible behavior
- **Styling classes asserted**: a test checks a Tailwind or layout class (`toHaveClass('flex', 'gap-2')`) → assert presence, text, attributes or behavior instead. A class is worth asserting only when it *is* the state the user sees: an active, selected or disabled modifier, or an icon font class
- **Object notation for class testing**: `toHaveClass({ class: true })` → use `toHaveClass('class1', 'class2')` (separate strings)
- **Missing user-centric approach**: Calling `component.method()` directly → trigger via `spectator.click(byTestId(...))`
- **Hardcoded wait times**: `setTimeout(done, 1000)` → use `fakeAsync/tick` or `whenStable()`

## What NOT to Flag

- **Pre-existing test code** — only flag issues in changed lines, except a test that expects a behavior the PR reverses (right-test.md)
- **Production code** — component logic, types, Angular patterns (code-reviewer handles this)
- **E2E patterns** — Playwright tests have different patterns, so the rules above don't apply to them; only right-test.md does
- **Legacy test patterns** in files that aren't being modified

## Available Spectator API Reference

| API | Purpose |
|-----|---------|
| `createComponentFactory` | Component tests |
| `createServiceFactory` | Service tests |
| `createDirectiveFactory` | Directive tests |
| `createPipeFactory` | Pipe tests |
| `createHostFactory` | Custom host wrapper |
| `createRoutingFactory` | Routing tests |
| `createHttpFactory` | HTTP mock tests |
| `byTestId(id)` | Select by `data-testid` |
| `mockProvider(Service, stubs)` | Mock a service |
| `spectator.setInput(name, value)` | Set component input |
| `spectator.detectChanges()` | Trigger change detection |
| `spectator.click(selector)` | Simulate click |
| `spectator.typeInElement(value, selector)` | Type text |

## Available createFake Functions (`@dotcms/utils-testing`)

| Category | Functions |
|----------|-----------|
| Content | `createFakeContentlet`, `createFakeContentType` |
| Locale/Site | `createFakeLanguage`, `createFakeSite`, `createFakeFolder` |
| Fields | `createFakeTextField`, `createFakeDateTimeField`, `createFakeSelectField`, `createFakeRelationshipField`, `createFakeCustomField`, and 20+ more |
| Events | `createFakeEvent`, `createFakeMouseEvent`, `createFakeKeyboardEvent` |

See [TESTING_FRONTEND.md](./TESTING_FRONTEND.md) for full examples and tutorials.

## See also
- [README.md](./README.md) — Index of all frontend docs, and which one to load when
- [TESTING_FRONTEND.md](./TESTING_FRONTEND.md) — Writing tests (this doc is for **reviewing** them)
- [ANGULAR_STANDARDS.md](./ANGULAR_STANDARDS.md) — The single source of truth for Angular rules
