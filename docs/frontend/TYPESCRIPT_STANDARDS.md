# TypeScript Standards

TypeScript standards for the dotCMS frontend (core-web). These apply to Angular, SDK, and any TypeScript in the monorepo. For Angular-specific patterns (signals, templates, components), see [ANGULAR_STANDARDS.md](./ANGULAR_STANDARDS.md).

## Strict Type Checking

- **Always enable and adhere to strict type checking.** This catches errors early and improves code quality.
- In `tsconfig`: use `"strict": true` (or equivalent strict flags). Do not disable strict checks to work around type errors; fix the types instead.
- **Write new code strict-clean, even in a project that is not strict yet.** CI type-checks the lines a pull request changes with strictness forced on, and fails on any strict error in them.

## TypeScript 6 transitional flag

`core-web/tsconfig.base.json` sets `"ignoreDeprecations": "6.0"`. This flag is **transitional**: it unblocks APIs that TypeScript 6 deprecated so the existing codebase keeps compiling during the migration.

- **New code must not rely on the deprecated APIs it unblocks.** Write against the current, non-deprecated TypeScript surface.
- Do NOT remove the flag as part of unrelated work: retiring it is tracked separately.

## Prefer Type Inference

Allow TypeScript to infer types when they are obvious from the context. This reduces verbosity while keeping type safety.

**Bad:**
```typescript
let name: string = 'Angular';
const count: number = 42;
const items: string[] = ['a', 'b'];
```

**Good:**
```typescript
let name = 'Angular';
const count = 42;
const items = ['a', 'b'];
```

Add explicit types when inference is unclear (e.g. function parameters, public API boundaries, or when you want to narrow the type).

## Avoid `any`

Do not use the `any` type unless absolutely necessary; it bypasses type checking.

- When the type is uncertain but you need to handle it safely, use **`unknown`** and narrow (e.g. with `typeof`, type guards, or assertions after validation).

**Bad:**
```typescript
function process(data: any) {
  return data.value; // no type safety
}
```

**Good:**
```typescript
function process(data: unknown) {
  if (data && typeof data === 'object' && 'value' in data && typeof (data as { value: unknown }).value === 'string') {
    return (data as { value: string }).value;
  }
  throw new Error('Invalid data');
}
```

For well-known shapes, prefer interfaces or types instead of `unknown` + guards.

## No Enums — Use `as const` Instead

Do not use TypeScript enums. Use `as const` objects for a set of named constants.

**Bad:**
```typescript
enum Status {
  Pending = 'pending',
  Active = 'active',
  Done = 'done',
}
```

**Good:**
```typescript
const Status = {
  Pending: 'pending',
  Active: 'active',
  Done: 'done',
} as const;

type Status = (typeof Status)[keyof typeof Status]; // 'pending' | 'active' | 'done'
```

**Good (simple union):**
```typescript
const MyEnum = {
  VALUE1: 'value1',
  VALUE2: 'value2',
} as const;
```

### One shared set per runtime value set

A status, mode, kind or key that code compares, renders or passes around at runtime is defined
once, as an `as const` object with its derived type. Comparisons and specs use the constant,
never the string; a template binds to a `computed()` in the component instead of comparing (see
[ANGULAR_STANDARDS → Template Rules](./ANGULAR_STANDARDS.md#template-rules)).

Before adding a set, search `libs/` for one that already means the same thing, even under
another spelling, and reuse it. Shared sets are exported from `@dotcms/dotcms-models`, for
example:

- `ComponentStatus` for loading states;
- `DotCMSBaseTypesContentTypes` for content base types;
- `UserPermissions` for permission levels.

A feature's own sets live in its `constants.ts`. A shared enum that predates this rule (such as
the last two above) is still reused, not copied into a new `as const`.

Switching to a set spelled differently (`'loading'` to `ComponentStatus.LOADING`) changes the
runtime value. That is safe while the value stays in the frontend. When it also leaves it (an API
payload, a URL, stored data), keep the value the other side expects and map it at that boundary.

**Bad:**
```typescript
status: 'IDLE' | 'LOADING' | 'LOADED';
// ...elsewhere
if (store.status() === 'LOADING') { ... }
```

**Good** (reuse the shared set):
```typescript
import { ComponentStatus } from '@dotcms/dotcms-models';

status: ComponentStatus;
// ...elsewhere
if (store.status() === ComponentStatus.LOADING) { ... }
```

**Good** (no shared set has this meaning, so the feature declares one in its `constants.ts`):
```typescript
export const ExportMode = { CSV: 'csv', JSON: 'json' } as const;
export type ExportMode = (typeof ExportMode)[keyof typeof ExportMode];

if (mode === ExportMode.CSV) { ... }
```

The tag of a discriminated union counts as well, as soon as code compares it.

A plain union type is enough only when its values never appear as literals in code, templates or
specs.

## Where Types Live

- **A feature's types belong in its `models.ts`.** Don't declare an `interface` or `type` in a
  component, store, service or directive file. A type that more than one library uses belongs in
  `@dotcms/dotcms-models`. The one exception is the type derived from an `as const` set, which
  stays next to its set in `constants.ts`.
- **Name a repeated inline shape.** An object type written out in two places becomes one named
  type.
- **Reuse an existing type before writing a new one.** That includes using it in place of a bare
  `string` when a type for that value already exists. Search `libs/` before declaring one.

## Readable Logic

- **Guard clauses over nesting.** Return early for the cases that stop the function, then write
  the main path unindented.
- **One expression for one predicate.** Don't build a boolean out of nested `if`s that each
  `return true` or `return false`; write the condition as one expression, named if it is long.
- **No nested ternaries.** Use `if`/`else`, a `switch`, or a lookup object.
- **One object instead of many parameters.** A function that takes three or more related values
  takes one typed object.
- **Platform APIs over hand-built strings.** Build URLs and query strings with `URL` and
  `URLSearchParams`, not concatenation.
- **Check the compile target first.** A newer API (for example `Array.prototype.at`) is only
  available when the project's target supports it.

**Bad:**
```typescript
function canEdit(user: User, page: Page): boolean {
    if (user) {
        if (page.locked) {
            return false;
        }
        if (user.isAdmin) {
            return true;
        }
        return page.ownerId === user.id;
    }
    return false;
}
```

**Good:**
```typescript
function canEdit(user: User | null, page: Page): boolean {
    return !!user && !page.locked && (user.isAdmin || page.ownerId === user.id);
}
```

## Naming

- **Specific and accurate.** A name says what the value is in this feature (`getCurrentSite` is too
  generic when it returns the site being edited). No typos in identifiers or file names.
- **Backend shapes keep backend names.** A type that mirrors a backend response keeps the
  backend's property names and casing, so it can be compared with the API as is.
- **Don't rename in passing.** An existing method or type is not renamed as part of unrelated
  work.

## Private Properties: Use `#` Prefix

Use the **`#`** prefix for private class fields (ECMAScript private). Do not use the `private` keyword for instance properties.

**Bad:**
```typescript
class MyService {
  private myPrivateProperty = 'private';
  private cache = new Map<string, unknown>();
}
```

**Good:**
```typescript
class MyService {
  #myPrivateProperty = 'private';
  #cache = new Map<string, unknown>();
}
```

`#` fields are truly private (not visible in subclasses or at runtime as own properties) and align with modern JavaScript.

## Quick Reference

| Do | Don't |
|----|--------|
| Strict type checking | Disable strict or use `any` to silence errors |
| Let TS infer when obvious | Redundant annotations like `let x: string = 'a'` |
| Use `unknown` when type is uncertain | Use `any` |
| Use `as const` for constant sets | Use `enum` |
| Reuse the existing set (`ComponentStatus`, ...) | Compare runtime values as raw strings |
| Declare types in the feature's `models.ts` | Declare `interface`/`type` in a component, store, service or directive |
| Use `#` for private fields | Use `private` for instance properties |

## See also
- [ANGULAR_STANDARDS.md](./ANGULAR_STANDARDS.md) — Angular, signals, templates
- [TESTING_FRONTEND.md](./TESTING_FRONTEND.md) — Spectator, typing with generics (avoid `any`)
- [docs/frontend/README.md](./README.md) — Index of all frontend docs
- [TypeScript Handbook](https://www.typescriptlang.org/docs/handbook/intro.html) — Official TypeScript docs
