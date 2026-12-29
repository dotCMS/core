# The right test

Shared by `dotcms-pr-test-reviewer` (frontend specs) and `dotcms-pr-java-test-reviewer` (Java and API tests). Each agent applies these rules to every new or changed test before its own stack rules: syntax is easy to fix, while a test that passes whatever the code does reads as coverage, adds maintenance and catches nothing.

These rules look for two kinds of test to fix or remove: the **always-green test**, which passes whether or not the code works, and the **duplicate**, which fails only when a simpler test already does. Ask two questions of every new or changed test:

1. **What would I break to make this test fail?** If nothing would, it is always green and proves nothing.
2. **Does a simpler test already fail for the same reason?** If so, it is a duplicate. From simplest to most expensive: a unit test, a component, store or integration test, an E2E or API test. The bigger test stays only for what the simpler one can't prove, such as a real browser, server or database.

## 1. Is it the right test?

- **The revert test.** Picture the production change in this PR reverted. Would this test fail? If it would still pass, it doesn't test the change: **Important**, or **Critical** when it is the only test for a bug fix or a changed behavior. Read the production code the test covers to answer this; the test alone cannot tell you.
- **It reaches the code it is named for.** Follow the setup step by step to the changed line. A setup that is already past it (the page has finished loading, so the opening logic no longer runs) leaves the test green with that line removed: **Important**.
- **The expected value differs from the default, unless the default is what the test is about.** A test that a saved language is *restored* proves nothing when it expects the language the code falls back to anyway: **Important**. Use a value no default, seed or fallback gives. A test that the code *falls back* to the default is right to expect it, as long as the setup gives it something to fall back from: a saved value that is missing, invalid or cleared.
- **It is not a duplicate.** A simpler test already proves the behavior, a table row takes the same path as another row, or a library's or shared util's own behavior is tested again for each caller: **Quality**. Name the test that already covers it, and move over any check only the duplicate made.
- **Old tests of reversed behavior are updated.** When the PR changes a behavior on purpose, grep the specs of that feature, E2E included and untouched files too, for tests that expect the old one. They fail in CI after the review: **Important**, reported on the changed production line, naming the test.
- **It targets what the PR is about**: the behavior the issue or bug describes, not something adjacent that was easier to set up. Name the behavior that is left untested.
- **It asserts an observable outcome.** Frontend: the DOM the user sees (`byTestId`), the store state a selector exposes, the value an `output()` emits, the HTTP request sent. Java: the returned value, the persisted row, the response status and body, the thrown exception. When the outcome was observable, a test whose only assertion is that an internal method or mock was called (`toHaveBeenCalled`, `verify(mock).method()`) is **Important**; such assertions next to real ones are **Quality**.
- **The right level.** The risk decides the level, and a test that mocks away the very thing at risk proves nothing: **Important**.
  - Frontend: component logic gets a component test that renders and interacts; a pure function, mapper or util gets a plain unit test without TestBed; a store gets a store test against its public API.
  - Java: SQL, transactions, permission filtering, cache/DB consistency and REST wiring are only proven by an **integration** test against the real database and APIs (or an API test); a unit test that mocks `DotConnect`, `PermissionAPI` or the factory to "test" them is **Important**. Pure logic (parsing, mapping, validation) belongs in a fast unit test; an integration test for it is **Quality** (slow, not wrong).

## 2. Is it tautological? Reduce or eliminate it

A tautological test can't fail, because its expected value comes from the same place as its actual value. Report it, and say plainly that **deleting it is an acceptable fix** when no real assertion can replace it: fewer, sharper tests beat more tests.

- **The mock echoes itself**: the test stubs a call to return `X` and asserts the result is `X`, with no transformation by the code under test in between.
- **The call checks itself**: `expect(spy).toHaveBeenCalled()` or `verify(x).foo()` right after the test itself called that same spy or method.
- **The expected value comes from the code under test**: the test calls the function (or copies its algorithm) to build `expected`.
- **The framework or the language is the thing tested**: `setInput('x', 1)` then `expect(component.x()).toBe(1)`, a signal set and read back, getter/setter round-trips, a record's accessors, Jackson serializing a plain field, a builder returning what was set, a constant compared with itself.
- **Over-mocking**: mocking the very class under test, or so deeply that only the mocks are exercised.
- **An assertion that can't fail, or none**: `toBeTruthy()` / `toBeDefined()` / `assertNotNull` on something just created, `expect(true).toBe(true)`, `assertTrue(true)`, a test that only exercises a path.
- **The absence of something nothing can produce**: a test that a removed key, class or call is not there, when no code names it any more.
- **An absence checked too early**: an E2E `toHaveCount(0)` or `not.toBeVisible()` passes on its first look, before a late element shows. Wait first for something that proves the page has settled, or prove the absence in a unit test.
- **A smoke test is the only test** (`should create`, or only constructing the object) for a new component, store, service or class that has logic: **Important**, the logic is untested.

**When reading can't settle it.** For logic, storage and store tests, name the line to break and ask the author to show the test failing with it broken. In local mode the author can check it at once, in a copy of the branch.

**Severity.** A tautological test that is the **only** coverage of changed behavior is **Critical**: it is coverage theater, and the change has no real test. A tautological test next to real tests is **Important**: delete it, or replace it with the assertion it was trying to make.

## 3. Does it clean up, and does it fit the repo?

- **Restoring shared state runs on its own.** Code that puts back shared state (a journal, a config flag, a system object, a static field) runs in its own `finally`, or its own `@After` / `@AfterClass` / `afterEach` step, independent of every earlier cleanup step. A restore that an earlier step's exception can skip is **Important**: it leaves the state broken for every later test in the suite.
- **The repo's switch for an environment requirement.** Before accepting a hard requirement on the environment (an `assertTrue(tool.isAvailable())`, a test that fails without a native library, a binary or a service), grep the repo for an existing switch or helper (a `TEST_REQUIRE_*` flag, an assume helper, a skip annotation). A test that hard-fails where the repo already has a switch is **Important**: name the switch in the fix.
