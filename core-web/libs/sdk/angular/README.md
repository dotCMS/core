# dotCMS Angular SDK

The `@dotcms/angular` SDK is the official dotCMS Angular library. It empowers Angular developers to build powerful, editable websites and applications in no time.

## Prerequisites & Setup

Before you start, you need a dotCMS environment and an API key. To edit pages visually, you also need the Universal Visual Editor app configured for your front end. [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md) walks through all three, and explains which SDK version to use with your dotCMS instance.

### Installation

`@dotcms/angular` requires **Angular 21.2 or newer** (`@angular/core`, `@angular/common` and `@angular/router`). It is built with Angular 21.2, so a single version works on every Angular from 21.2 up. On an older Angular, npm 7+ refuses the install with a peer-dependency error, and package managers that don't enforce peer dependencies only warn.

```bash
npm install @dotcms/angular@latest
```

You also need to install these packages yourself:
- `@dotcms/uve`: Enables interaction with the [Universal Visual Editor](https://dev.dotcms.com/docs/uve-headless-config) for real-time content editing
- `@dotcms/client`: Provides the core client functionality for fetching and managing dotCMS data
- `@dotcms/types`: TypeScript definitions used throughout the API

```bash
npm install @dotcms/uve @dotcms/client @dotcms/types
```

> npm 7+ and pnpm install these automatically as peer dependencies alongside `@dotcms/angular`.
> **Yarn Classic (1.x) and npm below v7 do not** — they only print a warning if one is missing,
> so on those package managers you must add them explicitly as shown above.

### Configuration

#### Basic Configuration

The recommended way to configure the DotCMS client in your Angular application is to use the `provideDotCMSClient` function in your `app.config.ts`:

```ts
import { ApplicationConfig } from '@angular/core';
import { provideDotCMSClient } from '@dotcms/angular';
import { environment } from './environments/environment'; // Assuming your environment variables are here

export const appConfig: ApplicationConfig = {
  providers: [
    provideDotCMSClient({
      dotcmsUrl: environment.dotcmsUrl,
      authToken: environment.authToken,
      siteId: environment.siteId
    })
  ]
};
```

To make requests through Angular's `HttpClient` instead of `fetch`, see [Custom HTTP Client Configuration](docs/configuration.md#custom-http-client-configuration).

#### Using the Client

Then, you can inject the `DotCMSClient` into your components or services:

```ts
import { Component, inject } from '@angular/core';
import { DotCMSClient } from '@dotcms/angular';

@Component({
  selector: 'app-my-component',
  template: `<!-- Your component template -->`
})
export class MyComponent {
  dotcmsClient = inject(DotCMSClient);

  ngOnInit() {
    this.dotcmsClient.page
        .get('/about-us')
        .then(({ pageAsset }) => {
            console.log(pageAsset);
        });
  }
}
```

## Quickstart: Render a Page with dotCMS

The following example demonstrates how to quickly set up a basic dotCMS page renderer in your Angular application. This example shows how to:

-   Create a standalone component that renders a dotCMS page
-   Set up dynamic component loading for different content types
-   Handle both regular page viewing and editor mode
-   Subscribe to real-time page updates when in the Universal Visual Editor

```typescript
// /src/app/pages/dotcms-page.component.ts
import { Component, DestroyRef, inject, OnInit, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import {
    DotCMSClient,
    DotCMSEditablePageService,
    DotCMSLayoutBodyComponent
} from '@dotcms/angular';
import { getUVEState } from '@dotcms/uve';
import { DotCMSPageAsset, DotCMSPageResponse } from '@dotcms/types';

const DYNAMIC_COMPONENTS = {
    Blog: import('./blog.component').then(c => c.BlogComponent),
    Product: import('./product.component').then(c => c.ProductComponent)
};

@Component({
    selector: 'app-pages',
    standalone: true,
    imports: [DotCMSLayoutBodyComponent],
    providers: [DotCMSEditablePageService],
    template: `
        @if (pageAsset()) {
            <dotcms-layout-body
                [page]="pageAsset()!"
                [components]="components()"
            />
        } @else {
            <div>Loading...</div>
        }
    `
})
export class PagesComponent implements OnInit {
    private readonly dotCMSClient = inject(DotCMSClient);
    private readonly editablePageService = inject(DotCMSEditablePageService);
    private readonly destroyRef = inject(DestroyRef);
    readonly components = signal(DYNAMIC_COMPONENTS);
    readonly pageAsset = signal<DotCMSPageAsset | null>(null);

    ngOnInit() {
        this.dotCMSClient.page
            .get('/my-page')
            .then((pageResponse) => {
                if (getUVEState()) {
                    this.#subscribeToPageUpdates(pageResponse);
                    return;
                }

                this.pageAsset.set(pageResponse.pageAsset);
            });
    }

    #subscribeToPageUpdates(pageResponse: DotCMSPageResponse) {
        this.editablePageService
            .listen(pageResponse)
            .pipe(takeUntilDestroyed(this.destroyRef)) // removes the editor listener when the component is destroyed
            .subscribe((response) => this.pageAsset.set(response?.pageAsset ?? null));
    }
}
```

### Example Project 🚀

Looking to get started quickly? We've got you covered! Our [Angular starter project](https://github.com/dotCMS/core/tree/main/examples/angular) is the perfect launchpad for your dotCMS + Angular journey. This production-ready template demonstrates everything you need:

📦 Fetch and render dotCMS pages with best practices
🧩 Register and manage components for different content types
🔍 Listing pages with search functionality
📝 Detail pages for blogs
📈 Image and assets optimization for better performance
✨ Enable seamless editing via the Universal Visual Editor (UVE)
⚡️ Leverage Angular's dependency injection and signals for optimal performance

> [!TIP]
> This starter project is more than just an example, it follows all our best practices. We highly recommend using it as the base for your next dotCMS + Angular project!

## Documentation

| Doc | What it covers |
| --- | --- |
| [Configuration](docs/configuration.md) | Custom HTTP clients, proxy configuration, and dotCMS images with `NgOptimizedImage`. |
| [Page Rendering](docs/page-rendering.md) | `DotCMSLayoutBody`, component mapping, and `DotCMSEditablePageService`. |
| [Content Components](docs/content-components.md) | `DotCMSEditableText`, `DotCMSBlockEditorRendererNative`, and `DotCMSShowWhen`. |
| [Troubleshooting](docs/troubleshooting.md) | Common issues, debugging tips, and where to get help. |
| [Changelog](CHANGELOG.md) | Notable changes in each release. |

## Support

We offer multiple channels to get help with the dotCMS Angular SDK:

-   **GitHub Issues**: For bug reports and feature requests, please [open an issue](https://github.com/dotCMS/core/issues/new/choose) in the GitHub repository.
-   **Community Forum**: Join our [community discussions](https://community.dotcms.com/) to ask questions and share solutions.
-   **Stack Overflow**: Use the tag `dotcms-angular` when posting questions.
-   **Enterprise Support**: Enterprise customers can access premium support through the [dotCMS Support Portal](https://www.dotcms.com/support).

When reporting issues, please include:

-   SDK version you're using
-   Angular version
-   Minimal reproduction steps
-   Expected vs. actual behavior

## Contributing

GitHub pull requests are the preferred method to contribute code to dotCMS. We welcome contributions to the dotCMS Angular SDK! If you'd like to contribute, please follow these steps:

1. Fork the repository [dotCMS/core](https://github.com/dotCMS/core)
2. Create a feature branch (`git checkout -b feature/amazing-feature`)
3. Commit your changes (`git commit -m 'Add some amazing feature'`)
4. Push to the branch (`git push origin feature/amazing-feature`)
5. Open a Pull Request

Please ensure your code follows the existing style and includes appropriate tests.

## Licensing

dotCMS is available under either the [Business Source License 1.1 (BSL)](https://www.dotcms.com/bsl) or a commercial license.

Under the BSL, dotCMS can be used at no cost by individual developers, small businesses or agencies under $5M in total finances, and by larger organizations in non-production environments. Every BSL release automatically converts to GPL v3 four years after its release date. For full terms and FAQs, visit [dotcms.com/bsl](https://www.dotcms.com/bsl) and [dotcms.com/bsl-faq](https://www.dotcms.com/bsl-faq).

Production use in larger organizations, along with access to managed cloud, SLAs, support, and enterprise capabilities, is available under a commercial license from dotCMS. For details on commercial plans, features, and support options, see [dotcms.com/pricing](https://www.dotcms.com/pricing).
