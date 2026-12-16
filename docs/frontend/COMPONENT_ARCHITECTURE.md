# Angular Component Architecture

**Feature state**: Prefer NgRx Signal Store; see [STATE_MANAGEMENT.md](./STATE_MANAGEMENT.md). This doc focuses on component structure, file layout, and data flow.

All code examples in this document follow [ANGULAR_STANDARDS.md](./ANGULAR_STANDARDS.md): signals use the `$` prefix (e.g. `$loading`, `$items`), observables use the `$` suffix (e.g. `vm$`), and no `standalone: true` in decorators.

## Standalone Component Pattern (Required)

### Component Structure
```typescript
@Component({
  selector: 'dot-my-feature',
  imports: [CommonModule, FormsModule, ReactiveFormsModule],
  templateUrl: './dot-my-feature.component.html',
  styleUrls: ['./dot-my-feature.component.scss']
})
export class DotMyFeatureComponent {
  readonly #myService = inject(MyService);
  readonly #destroyRef = inject(DestroyRef);

  // Input signals ($ prefix per ANGULAR_STANDARDS)
  readonly $config = input<MyFeatureConfig>();
  readonly $filter = input<string>('');

  // Output signals ($ prefix)
  readonly $itemSelected = output<MyItem>();
  readonly $itemsChanged = output<MyItem[]>();

  // State signals ($ prefix)
  readonly $loading = signal(false);
  readonly $error = signal<string | null>(null);
  readonly $items = signal<MyItem[]>([]);
  readonly $selectedId = signal<string | null>(null);

  // Computed signals ($ prefix)
  readonly $filteredItems = computed(() => {
    const filterValue = this.$filter().toLowerCase();
    return this.$items().filter(item =>
      item.name.toLowerCase().includes(filterValue)
    );
  });

  readonly $hasSelection = computed(() => this.$selectedId() !== null);

  // Effects
  readonly loadItemsEffect = effect(() => {
    const config = this.$config();
    if (config) {
      this.loadItems();
    }
  });

  selectItem(item: MyItem): void {
    this.$selectedId.set(item.id);
    this.$itemSelected.emit(item);
  }

  private loadItems(): void {
    this.$loading.set(true);
    this.$error.set(null);

    this.#myService.getItems(this.$config()!)
      .pipe(takeUntilDestroyed(this.#destroyRef))
      .subscribe({
        next: (items) => {
          this.$items.set(items);
          this.$loading.set(false);
          this.$itemsChanged.emit(items);
        },
        error: (err) => {
          this.$error.set('Failed to load items');
          this.$loading.set(false);
          console.error('Error loading items:', err);
        }
      });
  }
}
```

Template (`dot-my-feature.component.html`) — use `$` prefix when reading signals:
```html
<div class="dot-my-feature">
  @if ($loading()) {
    <dot-loading-indicator data-testid="loading-indicator" />
  }

  @if ($error()) {
    <dot-error-message [message]="$error()!" />
  }

  @if ($items().length > 0) {
    <div class="dot-my-feature__list">
      @for (item of $items(); track item.id) {
        <div
          class="dot-my-feature__item"
          [class.dot-my-feature__item--active]="item.id === $selectedId()"
          [data-testid]="'item-' + item.id"
          (click)="selectItem(item)"
        >
          {{ item.name }}
        </div>
      }
    </div>
  } @else {
    <dot-empty-state
      message="No items found"
      [data-testid]="'empty-state'"
    />
  }
</div>
```

### Component Interface Definition

The feature's types live in its `models.ts`, and the runtime value sets they use live in its
`constants.ts` (see [TYPESCRIPT_STANDARDS → Where Types Live](./TYPESCRIPT_STANDARDS.md#where-types-live)).

```typescript
// constants.ts
export const SortBy = { NAME: 'name', DATE: 'date' } as const;
export type SortBy = (typeof SortBy)[keyof typeof SortBy];

export const SortDirection = { ASC: 'asc', DESC: 'desc' } as const;
export type SortDirection = (typeof SortDirection)[keyof typeof SortDirection];

export const ALL_ITEMS = 'all';

export const ItemStatus = { ACTIVE: 'active', INACTIVE: 'inactive', PENDING: 'pending' } as const;
export type ItemStatus = (typeof ItemStatus)[keyof typeof ItemStatus];

// models.ts
export interface MyFeatureConfig {
    readonly apiEndpoint: string;
    readonly pageSize: number;
    readonly enableSelection: boolean;
    readonly sortBy: SortBy;
}

export interface MyItem {
    readonly id: string;
    readonly name: string;
    readonly description: string;
    readonly createdDate: Date;
    readonly status: ItemStatus;
}
```

## Signal-Based State Management

### State Signals Pattern
```typescript
@Component({
  selector: 'dot-form-component',
  imports: [CommonModule, ReactiveFormsModule],
  templateUrl: './dot-form-component.component.html'
})
export class DotFormComponent {
  readonly #fb = inject(FormBuilder);
  readonly #myService = inject(MyService);
  readonly #destroyRef = inject(DestroyRef);

  readonly $data = input<MyItem | null>(null);
  readonly $saved = output<MyItem>();
  readonly $cancelled = output<void>();

  // Form state
  readonly formGroup = this.#fb.group({
    name: ['', [Validators.required, Validators.maxLength(100)]],
    description: ['', [Validators.maxLength(1000)]]
  });

  // Form validation signals ($ prefix)
  readonly $nameError = computed(() => {
    const control = this.formGroup.get('name');
    if (control?.errors && control.touched) {
      if (control.errors['required']) return 'Name is required';
      if (control.errors['maxlength']) return 'Name must be 100 characters or less';
    }
    return null;
  });

  readonly $descriptionError = computed(() => {
    const control = this.formGroup.get('description');
    if (control?.errors && control.touched) {
      if (control.errors['maxlength']) return 'Description must be 1000 characters or less';
    }
    return null;
  });

  readonly $formValid = computed(() => this.formGroup.valid);

  // Loading state ($ prefix)
  readonly $saving = signal(false);

  // Initialize form with data
  readonly initFormEffect = effect(() => {
    const data = this.$data();
    if (data) {
      this.formGroup.patchValue({
        name: data.name,
        description: data.description
      });
    }
  });

  onSubmit(): void {
    if (this.formGroup.valid) {
      this.$saving.set(true);

      const formValue = this.formGroup.value;
      const item: MyItem = {
        id: this.$data()?.id || generateId(),
        name: formValue.name!,
        description: formValue.description || '',
        createdDate: new Date(),
        status: ItemStatus.ACTIVE
      };

      this.#myService.saveItem(item)
        .pipe(takeUntilDestroyed(this.#destroyRef))
        .subscribe({
          next: (savedItem) => {
            this.$saving.set(false);
            this.$saved.emit(savedItem);
          },
          error: (err) => {
            this.$saving.set(false);
            console.error('Error saving item:', err);
          }
        });
    }
  }
}
```

Template (`dot-form-component.component.html`):

> `class="form"` is not optional decoration. Field layout, label typography and hint/error
> colour all come from rules in `apps/dotcms-ui/src/style.css` that are scoped to `.form` —
> without it they match nothing and the form renders unstyled, with no error and no warning.
> See [Styling Standards → Form Fields](./STYLING_STANDARDS.md#form-fields); the example below
> focuses on data flow, not on the field markup.

```html
<form class="form" [formGroup]="formGroup" (ngSubmit)="onSubmit()">
  <dot-input-field
    label="Name"
    formControlName="name"
    [data-testid]="'name-input'"
    [error]="$nameError()"
  />

  <dot-textarea-field
    label="Description"
    formControlName="description"
    [data-testid]="'description-input'"
    [error]="$descriptionError()"
  />

  <dot-button
    type="submit"
    [disabled]="!$formValid() || $saving()"
    [data-testid]="'submit-button'"
  >
    @if ($saving()) {
      Saving...
    } @else {
      Save
    }
  </dot-button>
</form>
```

### Service Integration Pattern
```typescript
@Injectable({
  providedIn: 'root'
})
export class MyService {
  readonly #http = inject(HttpClient);

  // State signals ($ prefix per ANGULAR_STANDARDS)
  readonly $items = signal<MyItem[]>([]);
  readonly $loading = signal(false);
  readonly $error = signal<string | null>(null);

  // Computed signals ($ prefix)
  readonly $itemCount = computed(() => this.$items().length);
  readonly $hasItems = computed(() => this.$items().length > 0);

  getItems(config: MyFeatureConfig): Observable<MyItem[]> {
    return this.#http.get<MyItem[]>(`${config.apiEndpoint}/items`).pipe(
      tap(items => this.$items.set(items)),
      catchError(() => {
        this.$error.set('Failed to load items');
        return throwError(() => new Error('Failed to load items'));
      })
    );
  }

  saveItem(item: MyItem): Observable<MyItem> {
    const request = item.id
      ? this.#http.put<MyItem>(`/api/v1/items/${item.id}`, item)
      : this.#http.post<MyItem>('/api/v1/items', item);

    return request.pipe(
      tap(savedItem => {
        this.$items.update(items => {
          const index = items.findIndex(i => i.id === savedItem.id);
          if (index >= 0) {
            return items.map(i => (i.id === savedItem.id ? savedItem : i));
          }
          return [...items, savedItem];
        });
      }),
      catchError(() => {
        this.$error.set('Failed to save item');
        return throwError(() => new Error('Failed to save item'));
      })
    );
  }

  deleteItem(id: string): Observable<void> {
    return this.#http.delete<void>(`/api/v1/items/${id}`).pipe(
      tap(() => {
        this.$items.update(items => items.filter(i => i.id !== id));
      }),
      catchError(() => {
        this.$error.set('Failed to delete item');
        return throwError(() => new Error('Failed to delete item'));
      })
    );
  }
}
```

## Data Flow Patterns

### Parent-Child Communication
```typescript
// Parent component
@Component({
  selector: 'dot-feature-container',
  imports: [CommonModule],
  templateUrl: './dot-feature-container.component.html'
})
export class DotFeatureContainerComponent {
  readonly #featureService = inject(FeatureService);

  // State signals ($ prefix)
  readonly $items = signal<MyItem[]>([]);
  readonly $loading = signal(false);
  readonly $selectedId = signal<string | null>(null);

  // Computed signals ($ prefix)
  readonly #dotMessageService = inject(DotMessageService);
  readonly #httpErrorManager = inject(DotHttpErrorManagerService);

  readonly $title = computed(() =>
    this.#dotMessageService.get('my-feature.title', String(this.$items().length))
  );
  readonly $showActions = computed(() => this.$items().length > 0);
  readonly $selectedItem = computed(() =>
    this.$items().find(item => item.id === this.$selectedId()) ?? null
  );
  readonly $showDetails = computed(() => this.$selectedItem() !== null);

  onItemSelected(item: MyItem): void {
    this.$selectedId.set(item.id);
  }

  onItemDeleted(id: string): void {
    this.#featureService.deleteItem(id).subscribe({
      next: () => {
        if (this.$selectedId() === id) {
          this.$selectedId.set(null);
        }
      },
      error: (error: HttpErrorResponse) => this.#httpErrorManager.handle(error)
    });
  }

  onItemUpdated(item: MyItem): void {
    this.#featureService.saveItem(item).subscribe({
      error: (error: HttpErrorResponse) => this.#httpErrorManager.handle(error)
    });
  }

  onDetailsClosed(): void {
    this.$selectedId.set(null);
  }

  // FeatureAction = { REFRESH: 'refresh', ADD: 'add' } as const, in the feature's constants.ts
  handleAction(action: FeatureAction): void {
    switch (action) {
      case FeatureAction.REFRESH:
        this.loadItems();
        break;
      case FeatureAction.ADD:
        this.addNewItem();
        break;
    }
  }
}
```

Template — bind to signals with `$` prefix:
```html
<div class="dot-feature-container">
  <dot-feature-header
    [title]="$title()"
    [showActions]="$showActions()"
    (actionClicked)="handleAction($event)"
  />

  <dot-feature-list
    [items]="$items()"
    [loading]="$loading()"
    [selectedId]="$selectedId()"
    (itemSelected)="onItemSelected($event)"
    (itemDeleted)="onItemDeleted($event)"
  />

  @if ($showDetails()) {
    <dot-feature-details
      [item]="$selectedItem()"
      (itemUpdated)="onItemUpdated($event)"
      (closed)="onDetailsClosed()"
    />
  }
</div>
```

### Event Handling Pattern
```typescript
@Component({
  selector: 'dot-interactive-component',
  imports: [CommonModule],
  templateUrl: './dot-interactive-component.component.html'
})
export class DotInteractiveComponent {
  // Search state ($ prefix)
  readonly $searchTerm = signal('');
  readonly $selectedFilter = signal<ItemStatus | typeof ALL_ITEMS>(ALL_ITEMS);
  readonly $sortBy = signal<SortBy>(SortBy.NAME);
  readonly $sortDirection = signal<SortDirection>(SortDirection.ASC);

  // Data ($ prefix)
  readonly $items = signal<MyItem[]>([]);
  readonly $filterOptions = signal<FilterOption[]>([
    { value: ALL_ITEMS, label: 'All Items' },
    { value: ItemStatus.ACTIVE, label: 'Active' },
    { value: ItemStatus.INACTIVE, label: 'Inactive' }
  ]);

  // Output ($ prefix)
  readonly $itemSelected = output<MyItem>();

  // Computed ($ prefix)
  readonly $filteredAndSortedItems = computed(() => {
    let filtered = this.$items();

    const search = this.$searchTerm().toLowerCase();
    if (search) {
      filtered = filtered.filter(item =>
        item.name.toLowerCase().includes(search) ||
        item.description.toLowerCase().includes(search)
      );
    }

    const filter = this.$selectedFilter();
    if (filter !== ALL_ITEMS) {
      filtered = filtered.filter(item => item.status === filter);
    }

    const sortBy = this.$sortBy();
    const direction = this.$sortDirection();

    return filtered.sort((a, b) => {
      let comparison = 0;
      if (sortBy === SortBy.NAME) {
        comparison = a.name.localeCompare(b.name);
      } else if (sortBy === SortBy.DATE) {
        comparison = a.createdDate.getTime() - b.createdDate.getTime();
      }
      return direction === SortDirection.ASC ? comparison : -comparison;
    });
  });

  onSearchChanged(term: string): void {
    this.$searchTerm.set(term);
  }

  onFilterChanged(filter: ItemStatus | typeof ALL_ITEMS): void {
    this.$selectedFilter.set(filter);
  }

  onSortChanged(sort: { by: SortBy; direction: SortDirection }): void {
    this.$sortBy.set(sort.by);
    this.$sortDirection.set(sort.direction);
  }

  onItemClicked(item: MyItem): void {
    this.$itemSelected.emit(item);
  }

  onItemContextMenu(event: { item: MyItem; event: MouseEvent }): void {
    event.event.preventDefault();
    this.showContextMenu(event.item, event.event);
  }
}
```

Template — bind to signals with `$` prefix:
```html
<div class="dot-interactive-component">
  <dot-search-input
    [value]="$searchTerm()"
    (valueChanged)="onSearchChanged($event)"
    [data-testid]="'search-input'"
  />

  <dot-filter-dropdown
    [options]="$filterOptions()"
    [selected]="$selectedFilter()"
    (selectionChanged)="onFilterChanged($event)"
    [data-testid]="'filter-dropdown'"
  />

  <dot-sort-controls
    [sortBy]="$sortBy()"
    [sortDirection]="$sortDirection()"
    (sortChanged)="onSortChanged($event)"
    [data-testid]="'sort-controls'"
  />

  <dot-item-list
    [items]="$filteredAndSortedItems()"
    (itemClicked)="onItemClicked($event)"
    (itemContextMenu)="onItemContextMenu($event)"
  />
</div>
```

## Opening content in the side panel

Every screen that edits or creates content outside the full-screen `#/content` route opens it in the side panel, through one opener in `@dotcms/edit-content` (#38303). A surface never opens an editor, a dialog or a tab for content on its own.

- **Build one request.** A surface describes *what* to open as a [`DotEditContentRequest`](../../core-web/libs/edit-content/src/lib/models/dot-edit-content-request.model.ts): `mode: 'edit'` with an `inode`, or `mode: 'new'` with a `contentType`, plus the context it has (`languageId`, `folderPath`, `variantName`, `portletId`…). It never says *which* editor.
- **Hand it to the opener.** Call [`DotEditContentOpenerService.open(request, { injector, ...handlers })`](../../core-web/libs/edit-content/src/lib/opener/dot-edit-content-opener.service.ts) for a one-off open, or bind a request signal with [`injectEditContentPanel($request, handlers)`](../../core-web/libs/edit-content/src/lib/opener/inject-edit-content-panel.ts) when the panel follows the surface's state: it opens when the signal is set and closes when it is cleared. The opener picks the new or the legacy editor from the content type.
- **Handle the five events** ([`DotEditContentPanelEvents`](../../core-web/libs/edit-content/src/lib/models/dot-edit-content-panel-events.model.ts)): `saved` on every save, with the contentlet; `languageChanged`; `pageEditorRequested`; `deleted`, always followed by `closed`; and `closed`, exactly once. Refresh on `saved` **and** on `closed`, because some legacy-editor changes (a move, a translation) send no usable save.
- **Fields never open overlays.** A field that needs other content opened (Relationship, the block editors) calls `openContent()` on the injected [`EDIT_CONTENT_HOST`](../../core-web/libs/edit-content/src/lib/services/host/edit-content-host.model.ts). The host decides between a new panel, one stacked over the current panel, or replacing its own content in place with a breadcrumb.
- **Put the open panel in the URL.** Every surface except the page editor passes `url: {}` to the opener or to `injectEditContentPanel`. The opener then writes the panel to the surface's URL as `editContent` and `editContentLang` (or `createContent`, or `editCode`) beside the surface's own params, with one history entry per open, rewrites them in place on a language switch, on a create's or a new translation's first save and on close, and routes browser Back through the editor's unsaved-changes guard. With panels stacked, the URL names the front one. The surface never writes these params itself. On load it reads them once with [`readPanelUrlIntent(route.snapshot.queryParams)`](../../core-web/libs/utils/src/lib/panel-url/read-panel-url-intent.ts), opens what the result names, and calls `DotPanelUrlStateService.clear()` when it is a `conflict`. A URL names content by identifier and language, never by inode, and the opener takes an edit in that form (`{ mode: 'edit', identifier, languageId }`): it finds the working version itself. `readPanelUrlIntent` lives in `@dotcms/utils` so the admin app, which loads `@dotcms/edit-content` only on demand and may not import it statically, can read a URL without the editor library; there, clear through `clearPanelUrl(injector, extraKeys)` beside `openEditContentPanel` in `apps/dotcms-ui/src/app/api/util/`. A path deep link to content (`/c/<id>/<inode>`, `/pages/<inode>`, `.../new/<type>`) loads `DotEditContentDeepLinkComponent`, which redirects to its route's parent with these params; do not add path routes that open a panel themselves. A portlet with such children renders a `<router-outlet>` for them and follows `route.queryParams`, deduplicated by value, rather than reading the snapshot once, because it is built before the redirect and reused by it (the legacy portlets and Pages do). A side panel the opener does not open registers itself with `DotPanelUrlStateService.register()`, from `injectSidePanel`'s `opened` hook, as Content Drive's Edit Code does.
- **Never write these params through the router.** [`DotPanelUrlStateService`](../../core-web/libs/edit-content/src/lib/opener/url/dot-panel-url-state.service.ts) writes them with `Location.go` and `Location.replaceState` because a router navigation reloads the legacy iframe portlets (they reload on every `queryParams` emission) and recreates every `reuseRoute: false` portlet. It also reads the surface's own params from `Location`, not the router, since the router does not see URLs written with `Location`. A surface that writes params of its own does the same: build the URL from `Location.path(true)` with `UrlSerializer` and change only your own keys, or a write drops the open panel (Content Drive's `updateQueryParamsEffect`).
- **A surface with a panel in its URL does not set `reuseRoute: false` on its route.** The router answers every browser Back with a navigation (`onSameUrlNavigation: 'reload'` in `app.config.ts`), and `DotCustomReuseStrategyService` rebuilds a `reuseRoute: false` route on it, query-only or not, which throws away the open panel and its unsaved-changes prompt. Drop the flag from the route instead, as the Query Tool's and the Publishing Queue's routes do. Do not change the strategy: UVE (`/edit-page`) reads its page from the URL once and depends on that rebuild for Back between pages and for its vanity-URL redirect.

```ts
export class DotMyListComponent {
    readonly #store = inject(DotMyListStore);
    readonly #route = inject(ActivatedRoute);
    readonly $editRequest = signal<DotEditContentRequest | null>(null);

    readonly #panel = injectEditContentPanel(this.$editRequest, {
        saved: () => this.#store.reload(),
        closed: () => {
            this.#store.reload();
            this.$editRequest.set(null);
        },
        url: {}
    });

    constructor() {
        // A shared link or a refresh reopens the panel that was open.
        const intent = readPanelUrlIntent(this.#route.snapshot.queryParams);

        if (intent.kind === 'edit') {
            const { identifier, languageId } = intent;
            this.$editRequest.set({ mode: 'edit', identifier, languageId });
        }
    }

    edit(row: DotCMSContentlet): void {
        this.$editRequest.set({ mode: 'edit', inode: row.inode, contentType: row.contentType });
    }
}
```

## Performance Patterns

### Change Detection

`OnPush` is the Angular framework default as of v22. Do **not** set `changeDetection` on new components. Components explicitly marked `ChangeDetectionStrategy.Eager` (the opt-in eager mode, renamed from `Default` in v22) keep `Eager` — do not convert them when touching a file for unrelated work. See [Angular: `changeDetectionStrategy`](https://angular.dev/guide/components/advanced-configuration#changedetectionstrategy).

Performance now comes from signal-based state, not from the decorator: signal inputs, `signal()`, and `computed()` mark only the components that actually read a changed value. The decorator below — with no `changeDetection` entry — is complete.

```typescript
@Component({
  selector: 'dot-optimized-component',
  imports: [CommonModule],
  templateUrl: './dot-optimized-component.component.html'
})
export class DotOptimizedComponent {
  readonly $items = input<MyItem[]>();
  readonly $selectedId = input<string | null>();
  readonly $itemSelected = output<MyItem>();

  selectItem(item: MyItem): void {
    this.$itemSelected.emit(item);
  }
}
```

Template:
```html
<div class="dot-optimized-component">
  @for (item of $items(); track item.id) {
    <dot-item-card
      [item]="item"
      [selected]="$selectedId() === item.id"
      (clicked)="selectItem(item)"
    />
  }
</div>
```

### Lazy Loading Pattern
```typescript
@Component({
  selector: 'dot-lazy-container',
  imports: [CommonModule],
  templateUrl: './dot-lazy-container.component.html'
})
export class DotLazyContainerComponent {
  readonly $activeTab = signal('overview');
  readonly tabs = [
    { id: 'overview', label: 'Overview' },
    { id: 'details', label: 'Details' },
    { id: 'settings', label: 'Settings' }
  ];

  onTabChanged(tabId: string): void {
    this.$activeTab.set(tabId);
  }
}
```

Template:
```html
<div class="dot-lazy-container">
  <dot-tab-navigation
    [tabs]="tabs"
    [activeTab]="$activeTab()"
    (tabChanged)="onTabChanged($event)"
  />

  <div class="dot-lazy-container__content">
    @switch ($activeTab()) {
      @case ('overview') {
        <dot-overview-tab />
      }
      @case ('details') {
        @defer (when $activeTab() === 'details') {
          <dot-details-tab />
        } @loading {
          <dot-loading-indicator />
        }
      }
      @case ('settings') {
        @defer (when $activeTab() === 'settings') {
          <dot-settings-tab />
        } @loading {
          <dot-loading-indicator />
        }
      }
    }
  </div>
</div>
```

## Testing Integration

### Component Testing Setup
```typescript
describe('DotMyFeatureComponent', () => {
  let spectator: Spectator<DotMyFeatureComponent>;
  let mockService: SpyObject<MyService>;

  const createComponent = createComponentFactory({
    component: DotMyFeatureComponent,
    imports: [CommonModule, DotTestingModule],
    providers: [
      mockProvider(MyService, {
        getItems: jest.fn().mockReturnValue(of(mockItems))
      })
    ]
  });

  beforeEach(() => {
    spectator = createComponent();
    mockService = spectator.inject(MyService) as SpyObject<MyService>;
  });

  it('should load items on config change', () => {
    const config: MyFeatureConfig = {
      apiEndpoint: '/api/v1/test',
      pageSize: 10,
      enableSelection: true,
      sortBy: 'name'
    };

    spectator.setInput('config', config); // input name is 'config' (Angular strips $ for binding)

    expect(mockService.getItems).toHaveBeenCalledWith(config);
    expect(spectator.component.$items()).toEqual(mockItems);
  });

  it('should handle item selection', () => {
    const item = mockItems[0];
    const itemSelectedSpy = jest.spyOn(spectator.component.$itemSelected, 'emit');

    spectator.click(byTestId(`item-${item.id}`));

    expect(spectator.component.$selectedId()).toBe(item.id);
    expect(itemSelectedSpy).toHaveBeenCalledWith(item);
  });

  it('should display loading state', () => {
    spectator.component.$loading.set(true);
    spectator.detectChanges();

    expect(spectator.query(byTestId('loading-indicator'))).toBeVisible();
  });

  it('should display empty state when no items', () => {
    spectator.component.$items.set([]);
    spectator.detectChanges();

    expect(spectator.query(byTestId('empty-state'))).toBeVisible();
  });
});
```

## Shared Components Over Different Stores (the filter-facade pattern)

A component in `libs/ui/` that needs state cannot inject a store: each consumer owns a different
one. Injecting one makes the component that consumer's, and the next surface re-implements it —
which is how Content Drive's filter chips and the Asset Picker's toolbar drifted apart.

The pattern: the component declares what it needs as an injection token, and each surface provides
an implementation over its own store.

```ts
// libs/ui/src/lib/components/dot-filter-bar/filter-facade.token.ts
export interface DotFilterFacade {
    getFilterValue(key: string): string | string[] | undefined;
    patchFilters(patch: Record<string, string | string[]>): void;
    removeFilter(key: string): void;
    clearFilters(): void;
    readonly $hasNonDefaultFilters: Signal<boolean>;
    // Optional: changes when the surface wants every open filter overlay closed.
    readonly $closeOverlays?: Signal<number>;
}

export const DOT_FILTER_FACADE = new InjectionToken<DotFilterFacade>('DOT_FILTER_FACADE');
```

Each surface provides it **at the component that owns its store**, never in `root` — two open
pickers each need their own:

```ts
providers: [DotAssetPickerStore, provideAssetPickerFilterFacade()]
```

Three rules make it work in practice:

1. **The facade carries values, never caller restrictions.** A restriction (an allowed base type, a
   pinned version state) is part of what the surface *is*; it reaches a control as an `input()`,
   so no interaction can widen past it.
2. **A shared component reports failures; it does not announce them.** `DotHttpErrorManagerService`
   transitively needs `Router`, which `libs/ui/` cannot assume — it is bundled into a legacy host
   that has none. So a control that loads options exposes `error = output<...>()` and each surface
   routes it to whatever channel it has.
3. **A capability only some surfaces can supply is optional.** Inject it with `{ optional: true }`
   and degrade the one thing that needs it, saying so — see `DOT_RELATIONSHIP_PICKER`, which
   Content Drive supplies and the Asset Picker does not.

**Adding a filter chip**, in full: one connected component under `dot-filter-bar/chips/` carrying
`data-filter-chip="<id>"`, one id in `dot-filter-bar/constants.ts`, and one element in each
toolbar that opts in. Ordering is asserted per toolbar against `DOT_CANONICAL_FILTER_ORDER` rather
than enforced by machinery, so a surface may omit a chip but not reorder one.

**A chip with a popover puts `dotCloseOnFilterRequest` on its `<p-popover>`.** The directive hides
the popover whenever the surface's `$closeOverlays` changes (Content Drive bumps it on a site
switch, when an open panel would describe the old site) and does nothing on a surface that leaves
`$closeOverlays` out. It calls the popover's own `hide()`, so the chip's `onHide` handlers still
run.

## See also
- [ANGULAR_STANDARDS.md](./ANGULAR_STANDARDS.md) — Syntax, signals, change detection defaults
- [STATE_MANAGEMENT.md](./STATE_MANAGEMENT.md) — NgRx Signal Store for feature state
- [TESTING_FRONTEND.md](./TESTING_FRONTEND.md) — Spectator, byTestId, setInput
- [docs/frontend/README.md](./README.md) — Index of all frontend docs

## Location Information
- **Components**: Located in `libs/ui/src/lib/` and `apps/dotcms-ui/src/app/`
- **Services**: Found in `libs/data-access/src/lib/`
- **Interfaces**: Located in `libs/dotcms-models/src/lib/`
- **Testing utilities**: Found in `libs/utils/src/lib/testing/`
- **Shared components**: Located in `libs/ui/src/lib/shared/`