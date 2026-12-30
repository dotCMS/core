# Angular SDK: Page Rendering

Render dotCMS pages in Angular and keep them editable in the Universal Visual Editor. All components, directives, and services should be imported from `@dotcms/angular`.

## DotCMSLayoutBody

`DotCMSLayoutBody` is a component used to render the layout for a DotCMS page, supporting both production and development modes.

| Input        | Type                     | Required | Default        | Description                                    |
|--------------|--------------------------|----------|----------------|------------------------------------------------|
| `page`       | `DotCMSPageAsset`       | ✅       | -              | The page asset containing the layout to render |
| `components` | `Record<string, DynamicComponentEntity>` | ✅ | `{}`   | [Map of content type → Angular component](#component-mapping). `DynamicComponentEntity` is exported from `@dotcms/angular`. |
| `mode`       | `DotCMSPageRendererMode` | ❌       | `'production'` | [Rendering mode ('production' or 'development')](#layout-body-modes) |

### Usage

```typescript
import { Component, inject, OnInit, signal } from '@angular/core';
import { DotCMSPageAsset } from '@dotcms/types';
import { DotCMSClient, DotCMSLayoutBodyComponent } from '@dotcms/angular';

@Component({
    imports: [DotCMSLayoutBodyComponent],
    template: `
        @if (pageAsset()) {
            <dotcms-layout-body [page]="pageAsset()!" [components]="components()" mode="development" />
        }
    `
})
export class MyPageComponent implements OnInit {
    protected readonly components = signal({
        Blog: import('./blog.component').then((c) => c.BlogComponent)
    });
    protected readonly pageAsset = signal<DotCMSPageAsset | null>(null);
    private readonly dotCMSClient = inject(DotCMSClient);

    ngOnInit() {
        this.dotCMSClient.page.get('/my-page').then(({ pageAsset }) => {
            this.pageAsset.set(pageAsset);
        });
    }
}
```

### Layout Body Modes

-   `production`: Performance-optimized mode that only renders content with explicitly mapped components, leaving unmapped content empty.
-   `development`: Debug-friendly mode that renders placeholders for unmapped content types and empty containers, and logs an error to the console when a container is missing from the page data. Inside the UVE, the `mode` input is ignored: development behavior is on in Edit mode and off in Preview and Live.

### Component Mapping

The `DotCMSLayoutBody` component uses a `components` input to map content type variable names to Angular components. This allows you to render different components for different content types. Example:

```typescript
const DYNAMIC_COMPONENTS = {
    Blog: import('./blog.component').then((c) => c.BlogComponent),
    Product: import('./product.component').then((c) => c.ProductComponent)
};
```

-   Keys (e.g., `Blog`, `Product`): Match your [content type variable names](https://dev.dotcms.com/docs/content-types#VariableNames) in dotCMS
-   Values: Dynamic imports of your Angular components that render each content type
-   Supports lazy loading through dynamic imports
-   Components must be standalone or declared in a module

> [!TIP]
> Always use the exact content type variable name from dotCMS as the key. You can find this in the Content Types section of your dotCMS admin panel.

## DotCMSEditablePageService

The `DotCMSEditablePageService` enables real-time page updates when using the Universal Visual Editor. It provides a single method `listen` that returns an Observable of page changes.

| Param          | Type                 | Required | Description                                   |
|----------------|----------------------|----------|-----------------------------------------------|
| `pageResponse` | `DotCMSPageResponse` | ✅       | The page data object from `client.page.get()` |

### Service Lifecycle & Operations

When you use the `listen` method, the service:

1. Initializes the UVE with your page data
2. Sets up communication channels with the editor
3. Tracks content changes in real-time
4. Updates your page automatically when:
    - Content is edited inline
    - Blocks are added or removed
    - Layout changes are made
    - Components are moved
5. Removes its content-change listener when you unsubscribe

### Usage

```typescript
import { Subscription } from 'rxjs';
import { Component, OnDestroy, OnInit, signal, inject } from '@angular/core';

import { getUVEState } from '@dotcms/uve';
import { DotCMSPageAsset } from '@dotcms/types';
import {
    DotCMSClient,
    DotCMSEditablePageService,
    DotCMSLayoutBodyComponent
} from '@dotcms/angular';

const DYNAMIC_COMPONENTS = {
    Blog: import('./blog.component').then((c) => c.BlogComponent)
};

@Component({
    imports: [DotCMSLayoutBodyComponent],
    providers: [DotCMSEditablePageService],
    template: `
        @if (pageAsset()) {
            <dotcms-layout-body [page]="pageAsset()!" [components]="components()" />
        } @else {
            <div>Loading...</div>
        }
    `
})
export class PageComponent implements OnInit, OnDestroy {
    private subscription?: Subscription;
    private readonly dotCMSClient = inject(DotCMSClient);
    private readonly editablePageService = inject(DotCMSEditablePageService);
    readonly components = signal(DYNAMIC_COMPONENTS);
    readonly pageAsset = signal<DotCMSPageAsset | null>(null);

    ngOnInit() {
        this.dotCMSClient.page.get('/about-us').then((pageResponse) => {
            // Only subscribe to changes when in the editor
            if (getUVEState()) {
                this.subscription = this.editablePageService
                    .listen(pageResponse)
                    .subscribe((response) => {
                        this.pageAsset.set(response?.pageAsset ?? null);
                    });
            } else {
                const { pageAsset } = pageResponse;
                this.pageAsset.set(pageAsset);
            }
        });
    }

    ngOnDestroy() {
        this.subscription?.unsubscribe();
    }
}
```

## Related docs

- [`@dotcms/angular` overview](../README.md)
- [Configuration](configuration.md)
- [Content Components](content-components.md)
- [Troubleshooting](troubleshooting.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
