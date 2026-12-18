# dotCMS React SDK

The `@dotcms/react` SDK is the DotCMS official React library. It empowers React developers to build powerful, editable websites and applications in no time.

## Prerequisites & Setup

Before you start, you need a dotCMS environment and an API key. To edit pages visually, you also need the Universal Visual Editor app configured for your front end. [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md) walks through all three, and explains which SDK version to use with your dotCMS instance.

### Installation

```bash
npm install @dotcms/react@latest
```

Requires **React 18+** (declared as a peer dependency).

You also need to install these packages yourself:
- `@dotcms/uve`: Enables interaction with the [Universal Visual Editor](https://dev.dotcms.com/docs/uve-headless-config) for real-time content editing
- `@dotcms/client`: Provides the core client functionality for fetching and managing dotCMS data
- `@dotcms/types`: TypeScript definitions used throughout the API

```bash
npm install @dotcms/uve @dotcms/client @dotcms/types
```

> npm 7+ and pnpm install these automatically as peer dependencies alongside `@dotcms/react`.
> **Yarn Classic (1.x) and npm below v7 do not** — they only print a warning if one is missing,
> so on those package managers you must add them explicitly as shown above.

### dotCMS Client Configuration

```typescript
import { createDotCMSClient } from '@dotcms/client';

type DotCMSClient = ReturnType<typeof createDotCMSClient>;

export const dotCMSClient: DotCMSClient = createDotCMSClient({
    dotcmsUrl: 'https://your-dotcms-instance.com',
    authToken: 'your-auth-token', // Required: an API token with read access
    siteId: 'your-site-id' // Optional site identifier/name
});
```

## Quickstart: Render a Page with dotCMS

The following example demonstrates how to quickly set up a basic dotCMS page renderer in your React application. This example shows how to:

-   Create a component that renders a dotCMS page
-   Map content types to your components (see [Component Mapping](docs/page-rendering.md#component-mapping) to load them lazily)
-   Handle both regular page viewing and editor mode
-   Subscribe to real-time page updates when in the Universal Visual Editor

```tsx
// /src/app/pages/dotcms-page.tsx
import { useState, useEffect } from 'react';
import { DotCMSLayoutBody, useEditableDotCMSPage } from '@dotcms/react';
import { DotCMSPageResponse } from '@dotcms/types';

import { dotCMSClient } from './dotCMSClient';
import { BlogComponent } from './BlogComponent';
import { ProductComponent } from './ProductComponent';

const COMPONENTS_MAP = {
    Blog: BlogComponent,
    Product: ProductComponent
};

const MyPage = () => {
    const [response, setResponse] = useState<DotCMSPageResponse>();
    const { pageAsset } = useEditableDotCMSPage(response) ?? {};

    useEffect(() => {
        dotCMSClient.page.get('/').then((response) => {
            setResponse(response);
        });
    }, []);

    return <DotCMSLayoutBody page={pageAsset} components={COMPONENTS_MAP} mode="development" />;
};

export default MyPage;
```

### Example Project 🚀

Looking to get started quickly? We've got you covered! Our [Next.js starter project](https://github.com/dotCMS/core/tree/main/examples/nextjs) is the perfect launchpad for your dotCMS + Next.js journey. This production-ready template demonstrates everything you need:

📦 Fetch and render dotCMS pages with best practices
🧩 Register and manage components for different content types
🔍 Listing pages with search functionality
📝 Detail pages for blogs
📈 Image and assets optimization for better performance
✨ Enable seamless editing via the Universal Visual Editor (UVE)
⚡️ Leverage React's hooks and state management for optimal performance

> [!TIP]
> This starter project is more than just an example, it follows all our best practices. We highly recommend using it as the base for your next dotCMS + Next.js project!

## Documentation

| Doc | What it covers |
| --- | --- |
| [Configuration](docs/configuration.md) | Proxy configuration for dotCMS images and static assets. |
| [Page Rendering](docs/page-rendering.md) | `DotCMSLayoutBody`, component mapping, server-rendered slots, and `useEditableDotCMSPage`. |
| [Content Components](docs/content-components.md) | `DotCMSEditableText`, `DotCMSBlockEditorRenderer`, `DotCMSShow`, and `useDotCMSShowWhen`. |
| [AI Search](docs/ai-search.md) | The `useAISearch` hook. |
| [Troubleshooting](docs/troubleshooting.md) | Common issues, debugging tips, and where to get help. |
| [Migration from Alpha to 1.0.X](MIGRATION.md) | Upgrading from the alpha releases. |
| [Changelog](CHANGELOG.md) | Notable changes in each release. |

## Support

We offer multiple channels to get help with the dotCMS React SDK:

-   **GitHub Issues**: For bug reports and feature requests, please [open an issue](https://github.com/dotCMS/core/issues/new/choose) in the GitHub repository.
-   **Community Forum**: Join our [community discussions](https://community.dotcms.com/) to ask questions and share solutions.
-   **Stack Overflow**: Use the tag `dotcms-react` when posting questions.
-   **Enterprise Support**: Enterprise customers can access premium support through the [dotCMS Support Portal](https://www.dotcms.com/support).

When reporting issues, please include:

-   SDK version you're using
-   React version
-   Minimal reproduction steps
-   Expected vs. actual behavior

## Contributing

GitHub pull requests are the preferred method to contribute code to dotCMS. We welcome contributions to the dotCMS React SDK! If you'd like to contribute, please follow these steps:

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
