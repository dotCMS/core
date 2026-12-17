# State Management

State management in the dotCMS frontend uses **NgRx Signals**: a `signalStore` for feature state, and `signalState` for state that belongs to one component (see [Component-local state](#component-local-state-signalstate)). Do not manage state manually with raw `signal()` / `computed()` / `effect()` in components or services for feature-level state. Follow [ANGULAR_STANDARDS.md](./ANGULAR_STANDARDS.md) (e.g. `$` prefix for local signals in components) and [TYPESCRIPT_STANDARDS.md](./TYPESCRIPT_STANDARDS.md) (strict types, `#` for private, `as const`).

## Required: NgRx Signal Store

Use **@ngrx/signals** `signalStore` with `withState`, `withComputed`, and `withMethods`. Use `rxMethod` for async flows (HTTP, debounce) and `tapResponse` for success/error/finalize.

### Example: Feature store

```typescript
import { computed, inject } from '@angular/core';
import { debounceTime, distinctUntilChanged, pipe, switchMap, tap } from 'rxjs';
import {
  patchState,
  signalStore,
  withComputed,
  withMethods,
  withState,
} from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { tapResponse } from '@ngrx/operators';
import { BooksService } from './books-service';
import { SortOrder } from './constants';
import { BookSearchState } from './models';

// constants.ts holds the `as const` set and its derived type:
//   export const SortOrder = { ASC: 'asc', DESC: 'desc' } as const;
//   export type SortOrder = (typeof SortOrder)[keyof typeof SortOrder];
// models.ts holds the state type:
//   export type BookSearchState = {
//     books: Book[];
//     isLoading: boolean;
//     filter: { query: string; order: SortOrder };
//   };

const initialState: BookSearchState = {
  books: [],
  isLoading: false,
  filter: { query: '', order: SortOrder.ASC },
};

export const BookSearchStore = signalStore(
  withState(initialState),
  withComputed(({ books, filter }) => ({
    booksCount: computed(() => books().length),
    sortedBooks: computed(() => {
      const direction = filter().order === SortOrder.ASC ? 1 : -1;
      return books().toSorted((a, b) =>
        direction * a.title.localeCompare(b.title)
      );
    }),
  })),
  withMethods((store, booksService = inject(BooksService)) => ({
    updateQuery(query: string): void {
      patchState(store, (state) => ({ filter: { ...state.filter, query } }));
    },
    updateOrder(order: SortOrder): void {
      patchState(store, (state) => ({ filter: { ...state.filter, order } }));
    },
    loadByQuery: rxMethod<string>(
      pipe(
        debounceTime(300),
        distinctUntilChanged(),
        tap(() => patchState(store, { isLoading: true })),
        switchMap((query) =>
          booksService.getByQuery(query).pipe(
            tapResponse({
              next: (books) => patchState(store, { books }),
              error: console.error,
              finalize: () => patchState(store, { isLoading: false }),
            })
          )
        )
      )
    ),
  }))
);
```

### Component using the store

Components inject the store and use its signals and methods. Keep component-local signals (if any) with the `$` prefix per [ANGULAR_STANDARDS.md](./ANGULAR_STANDARDS.md).

```typescript
import { Component, inject } from '@angular/core';
import { BookSearchStore } from './book-search.store';

@Component({
  selector: 'dot-book-search',
  imports: [CommonModule],
  templateUrl: './book-search.component.html',
  providers: [BookSearchStore],
})
export class BookSearchComponent {
  readonly store = inject(BookSearchStore);

  onQueryChange(query: string): void {
    this.store.updateQuery(query);
    this.store.loadByQuery(query);
  }

  onOrderChange(order: SortOrder): void {
    this.store.updateOrder(order);
  }
}
```

Template: call store signals (they are already signals).

```html
<div class="dot-book-search">
  @if (store.isLoading()) {
    <dot-loading data-testid="loading" />
  }
  @if (store.books().length > 0) {
    <ul>
      @for (book of store.sortedBooks(); track book.id) {
        <li [data-testid]="'book-' + book.id">{{ book.title }}</li>
      }
    </ul>
    <p>Total: {{ store.booksCount() }}</p>
  }
</div>
```

## Avoid: Manual state in components or services

Do not build feature state with multiple `signal()` / `computed()` / `effect()` and manual `set()` / `update()` in components or injectable services.

**Avoid (manual component state):**
```typescript
// ❌ Too much manual state in one place
export class DotStateExampleComponent {
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly data = signal<Item[]>([]);
  readonly selectedId = signal<string | null>(null);
  readonly filteredItems = computed(() => /* ... */);
  // ... effects that call set()/update(), subscribe() in loadData(), etc.
}
```

**Prefer:** a Signal Store (as above) and a thin component that injects the store and calls its methods. When the state belongs to this component alone, use `signalState` instead (next section).

## Component-local state: `signalState`

Not everything is a store. When state belongs to one component, nothing else reads it, and it has
several fields that change together (a list, its loading flag, the current filter), keep it in the
component with `signalState` from `@ngrx/signals`, and update it with `patchState`. You get the
same immutable updates and one signal per field as in a store, without a provider.

```typescript
import { computed } from '@angular/core';
import { patchState, signalState } from '@ngrx/signals';

import { ItemPickerState } from './models';

export class DotItemPickerComponent {
    readonly $state = signalState<ItemPickerState>({ items: [], loading: false, filter: '' });

    protected readonly $visibleItems = computed(() =>
        this.$state.items().filter((item) => item.name.includes(this.$state.filter()))
    );

    onFilterChange(filter: string): void {
        patchState(this.$state, { filter });
    }
}
```

The template reads fields as signals: `$state.loading()`, `$visibleItems()`.

| The state is... | Use |
|---|---|
| One value, used by one component | `signal()` |
| Several related fields, used by one component | `signalState` in the component |
| Read by more than one component, a feature's domain data, or loaded through `rxMethod` flows | `signalStore` |

- **Name it `$state`**, the convention in the codebase, and update it only with `patchState`.
- **Its type follows [Where Types Live](./TYPESCRIPT_STANDARDS.md#where-types-live)**: declare it in
  the feature's `models.ts`, not in the component file.
- **Move it to a store** once a second component needs the same state, rather than passing it
  around or duplicating it.

**Avoid (manual service state with asReadonly):**
```typescript
// ❌ Manual service state
@Injectable({ providedIn: 'root' })
export class ItemStateService {
  private readonly _items = signal<Item[]>([]);
  readonly items = this._items.asReadonly();
  loadItems(): void {
    this._items.set(/* ... */);
  }
}
```

**Prefer:** `signalStore` + `withState` + `withMethods` (and `rxMethod` for HTTP).

## Store patterns

### Immutable updates with `patchState`

Always update state immutably. Use `patchState(store, ...)`; do not mutate the state object.

```typescript
patchState(store, (state) => ({ filter: { ...state.filter, query } }));
patchState(store, { books: newBooks, isLoading: false });
```

### Async and HTTP with `rxMethod` and `tapResponse`

Use `rxMethod` for reactive flows (e.g. query → debounce → HTTP). Use `tapResponse` for `next` / `error` / `finalize` so loading and error state stay in sync.

```typescript
loadByQuery: rxMethod<string>(
  pipe(
    debounceTime(300),
    distinctUntilChanged(),
    tap(() => patchState(store, { isLoading: true })),
    switchMap((query) =>
      booksService.getByQuery(query).pipe(
        tapResponse({
          next: (books) => patchState(store, { books }),
          error: (err) => patchState(store, { error: err.message }),
          finalize: () => patchState(store, { isLoading: false }),
        })
      )
    )
  )
),
```

### Typed state with `as const` (TypeScript)

Use [TYPESCRIPT_STANDARDS.md](./TYPESCRIPT_STANDARDS.md): strict types, and an `as const` set in the feature's `constants.ts` for any runtime value set, as `SortOrder` does in the feature store example above.

### Private store references

Stores are usually provided at component or route level. If a service holds a store reference, use `#` for private fields per TypeScript standards.

```typescript
export class SomeFacade {
  #store = inject(BookSearchStore);
}
```

### Reacting to one signal: `signalMethod`, not `effect`

When code only needs to call something each time one signal changes, use `signalMethod` from
`@ngrx/signals` instead of an `effect`. It tracks only the signal you pass it, so it needs no
`untracked` and no counter kept in a closure. Like an `effect`, it also runs once with the
signal's current value; if that first call must not happen, the processor still has to skip it.

**Avoid:**
```typescript
constructor() {
    effect(() => {
        this.#store.selectedSite(); // read only to subscribe
        untracked(() => this.#$menu()?.hide());
    });
}
```

**Prefer:**
```typescript
readonly #onSiteChange = signalMethod<string>(() => this.#$menu()?.hide());

constructor() {
    this.#onSiteChange(this.#store.selectedSite);
}
```

- Keep `effect` for reactions that read several signals.
- Add `untracked` only with a comment that says what it guards against.
- An effect that needs several `untracked` calls, flags or counters is a sign that it should be a
  `signalMethod`, or a computed in the store.
- **Read every signal an effect depends on before any guard.** An effect only tracks the signals
  it actually read on its last run. A signal read after an early `return` is skipped on the runs
  that return early, so the effect stops reacting to it.

```typescript
// ❌ When $enabled() is false, $query() is never read, so typing doesn't re-run the effect
effect(() => {
    if (!this.$enabled()) return;
    this.#search(this.$query());
});

// ✅ Read both first, then decide
effect(() => {
    const enabled = this.$enabled();
    const query = this.$query();
    if (!enabled) return;
    this.#search(query);
});
```

### Pitfall: a shared store read through `toObservable`

Not a rule, an edge case to know. A store provided in `root` (or high in the tree) outlives the
component that reads it. When a new instance of that component reads it through `toObservable`
and waits for the first loaded value with `filter(...)` + `take(1)`, it can take the state the
**previous** instance left behind, before its own load has started. If you hit this, skip
everything until this instance's load begins, then wait for its result:

```typescript
this.#status$
    .pipe(
        skipWhile((status) => status !== ComponentStatus.LOADING), // ignore what an earlier instance left
        filter((status) => status === ComponentStatus.LOADED || status === ComponentStatus.ERROR),
        take(1)
    )
    .subscribe(/* ... */);
```

This only works when the component always starts a load; otherwise reset the state when it
starts instead.

### Read through the store's own accessors

- **Use the store's accessor.** If the store exposes a method or a computed for a value,
  including a generic one that takes a key, a component reads it through that accessor, not by
  indexing raw state.
- **Compute shared values once.** When two components derive the same value from store state
  the same way, that value becomes one computed in the store.

## Persistence (localStorage / sessionStorage)

Don't read or write browser storage from a store yourself. Declare the value in `DOT_STORAGE` (`@dotcms/data-access`), then map the state field to it with `withStoredState`. On init the field takes the stored value; after that, `patchState` saves it, and a change made in another tab or by a change of user patches the field.

```typescript
// dot-storage.registry.ts
books: {
  search: {
    filter: preference('')
  }
}

// book-search.store.ts
export const PersistentBookSearchStore = signalStore(
  withState(initialState),
  withStoredState({
    filter: DOT_STORAGE.books.search.filter
  }),
  withComputed(/* ... */),
  withMethods(/* ... */)
);
```

Choosing a kind, per-user values and Login As are covered in [Browser storage](./BROWSER_STORAGE.md).

## Testing

### Testing the store

Use Spectator or TestBed; provide the store and any dependencies (e.g. `BooksService`). Assert state after calling store methods and advancing async work.

```typescript
import { createComponentFactory, Spectator } from '@openng/spectator/jest';
import { BookSearchStore } from './book-search.store';
import { BookSearchComponent } from './book-search.component';

describe('BookSearchStore', () => {
  it('updates filter and sortedBooks when updateOrder is called', () => {
    const fixture = TestBed.createComponent(BookSearchComponent);
    const store = fixture.debugElement.injector.get(BookSearchStore);
    patchState(store, { books: [/* ... */] });
    store.updateOrder('desc');
    fixture.detectChanges();
    expect(store.filter().order).toBe('desc');
    expect(store.sortedBooks()[0].title).toBe(/* expected first */);
  });
});
```

### Testing the component (Spectator)

Follow [ANGULAR_STANDARDS.md](./ANGULAR_STANDARDS.md) and [TESTING_FRONTEND.md](./TESTING_FRONTEND.md): use `byTestId`, `spectator.setInput()`, and test user-visible behavior.

```typescript
const createComponent = createComponentFactory({
  component: BookSearchComponent,
  imports: [CommonModule],
  providers: [BookSearchStore],
  mocks: [BooksService],
});

it('shows loading then books when query is entered', () => {
  spectator = createComponent();
  spectator.typeInElement('angular', byTestId('search-input'));
  // ... assert loading then list with store.books()
});
```

## Best practices

- **Use NgRx Signal Store** for feature/domain state; avoid large manual signal/computed/effect blocks in components or services.
- **Use `signalState`** for several related fields that belong to one component; move them to a store once another component needs them.
- **Use `patchState`** for all store updates; keep updates immutable.
- **Use `rxMethod` + `tapResponse`** for async/HTTP so loading and error state stay consistent.
- **Keep components thin**: inject the store, call methods, bind to store signals in the template.
- **Use `signalMethod`** for a reaction to one signal; keep `effect` for reactions that read several signals.
- **Read through the store's accessors**: use the method or computed the store exposes for a value rather than raw state.
- **Apply ANGULAR_STANDARDS**: `$` prefix for signals declared in the component; `inject()`; always three separate files (`.ts` + `.html` + `.scss`); no explicit `changeDetection` — `OnPush` is the Angular framework default as of v22.
- **Apply TYPESCRIPT_STANDARDS**: strict types, no `any`, `#` for private fields, `as const` instead of enums.

## Resources

- [NgRx Signal Store](https://ngrx.io/guide/signals)
- [ANGULAR_STANDARDS.md](./ANGULAR_STANDARDS.md)
- [TYPESCRIPT_STANDARDS.md](./TYPESCRIPT_STANDARDS.md)
- [TESTING_FRONTEND.md](./TESTING_FRONTEND.md)
- [README.md](./README.md) — Index of all frontend docs

## Location information

- **Stores**: `libs/data-access/src/lib/` (e.g. `stores/`, `feature-name.store.ts`)
- **State models/types**: `libs/dotcms-models/src/lib/`
