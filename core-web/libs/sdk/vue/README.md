# dotCMS Vue SDK

The `@dotcms/vue` SDK is the dotCMS official Vue 3 library. It empowers Vue developers to build powerful, editable websites and applications in no time, with full support for the Universal Visual Editor (UVE).

## Prerequisites & Setup

Before you start, you need a dotCMS environment and an API key. To edit pages visually, you also need the Universal Visual Editor app configured for your front end. [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md) walks through all three, and explains which SDK version to use with your dotCMS instance.

When configuring the UVE app, point it at your Vue app's URL (e.g. `http://localhost:5173`):

```json
{ "config": [{ "pattern": "(.*)", "url": "http://localhost:5173" }] }
```

### Installation

```bash
npm install @dotcms/vue@latest
```

Requires **Vue 3.4+** (declared as a peer dependency). The install also brings in
`@tinymce/tinymce-vue` (powers inline text editing in [`DotCMSEditableText`](docs/content-components.md#dotcmseditabletext)),
but you need to install these packages yourself:

-   `@dotcms/uve`: Enables interaction with the [Universal Visual Editor](https://dev.dotcms.com/docs/uve-headless-config) for real-time content editing
-   `@dotcms/client`: Provides the core client functionality for fetching and managing dotCMS data
-   `@dotcms/types`: TypeScript definitions used throughout the API

```bash
npm install @dotcms/uve @dotcms/client @dotcms/types
```

> npm 7+ and pnpm install these automatically as peer dependencies alongside `@dotcms/vue`.
> **Yarn Classic (1.x) and npm below v7 do not** — they only print a warning if one is missing,
> so on those package managers you must add them explicitly as shown above.

### dotCMS Client Configuration

Install the dotCMS Vue plugin once at startup. It builds the client and provides
it to the whole app, so components retrieve it with `useDotCMSClient()` instead
of importing a module-level singleton — the Vue analog of Angular's
`provideDotCMSClient`.

```ts
// main.ts
import { createApp } from 'vue';
import { createDotCMSVue } from '@dotcms/vue';

import App from './App.vue';

const app = createApp(App);

app.use(
    createDotCMSVue({
        dotcmsUrl: import.meta.env.VITE_DOTCMS_HOST,
        authToken: import.meta.env.VITE_DOTCMS_AUTH_TOKEN, // Required: an API token with read access
        siteId: import.meta.env.VITE_DOTCMS_SITE_ID, // Optional site identifier/name
        requestOptions: {
            // Applies to content and navigation requests; page.get() forwards only `headers`.
            cache: 'no-cache'
        }
    })
);

app.mount('#app');
```

Then, in any component (top-level `await` in `<script setup>` needs a `<Suspense>` ancestor):

```vue
<script setup lang="ts">
import { useDotCMSClient } from '@dotcms/vue';

const client = useDotCMSClient();
const { pageAsset } = await client.page.get('/');
</script>
```

> **Using the client outside a component?** Code that runs before/outside a
> component `setup` — e.g. a Vue Router page loader — can't call
> `useDotCMSClient()`. Keep a reference to the plugin and read its `.client`:
>
> ```ts
> export const dotCMSVue = createDotCMSVue({ ...config });
> export const dotCMSClient = dotCMSVue.client; // same instance the plugin provides
> ```

If you prefer to manage the client yourself, `createDotCMSClient` from
`@dotcms/client` is still available and works with all of this SDK's components
and composables — the plugin is a convenience, not a requirement.

```typescript
import { createDotCMSClient } from '@dotcms/client';

export const dotCMSClient = createDotCMSClient({
    dotcmsUrl: import.meta.env.VITE_DOTCMS_HOST,
    authToken: import.meta.env.VITE_DOTCMS_AUTH_TOKEN,
    siteId: import.meta.env.VITE_DOTCMS_SITE_ID,
    requestOptions: { cache: 'no-cache' }
});
```

## Quickstart: Render a Page with dotCMS

The following example shows how to quickly set up a basic dotCMS page renderer in your Vue application. It demonstrates how to:

-   Fetch a dotCMS page and render it with `DotCMSLayoutBody`
-   Map content types to your own Vue components
-   Keep the page editable and live-updating inside the Universal Visual Editor

Because a Vue composable must be called synchronously in `setup`, the recommended pattern splits fetching from rendering: a **fetcher** loads the page, then mounts a **renderer** child that receives the resolved page and calls `useEditableDotCMSPage`.

```vue
<!-- PageView.vue — fetches the page, then mounts the renderer -->
<script setup lang="ts">
import { shallowRef, onMounted } from 'vue';

import PageRenderer from './PageRenderer.vue';
import { dotCMSClient } from './dotCMSClient';

// shallowRef keeps the response a plain object (see toPlain / reactivity note below).
const pageResponse = shallowRef<Awaited<ReturnType<typeof dotCMSClient.page.get>> | null>(null);

onMounted(async () => {
    pageResponse.value = await dotCMSClient.page.get('/');
});
</script>

<template>
    <PageRenderer v-if="pageResponse" :page-response="pageResponse" />
</template>
```

```vue
<!-- PageRenderer.vue — renders the resolved page -->
<script setup lang="ts">
import { DotCMSLayoutBody, useEditableDotCMSPage } from '@dotcms/vue';
import { computed } from 'vue';

import Blog from './content-types/Blog.vue';
import Product from './content-types/Product.vue';

const props = defineProps<{ pageResponse: unknown }>();

const pageComponents = {
    Blog,
    Product
};

// Returns a reactive ref that live-updates while editing in the UVE.
const page = useEditableDotCMSPage(props.pageResponse as never);
const pageAsset = computed(() => page.value?.pageAsset);
</script>

<template>
    <DotCMSLayoutBody v-if="pageAsset" :page="pageAsset" :components="pageComponents" />
</template>
```

### Example Project 🚀

Looking to get started quickly? Our [Vue.js starter project](https://github.com/dotCMS/core/tree/main/examples/vuejs) is the perfect launchpad. This Vite + TypeScript + Tailwind template demonstrates everything you need:

📦 Fetch and render dotCMS pages with best practices
🧩 Map components to different content types
🔍 Listing pages with search functionality
📝 Detail pages with the block editor
📈 Image and asset optimization for better performance
✨ Seamless editing via the Universal Visual Editor (UVE)
⚡️ Vue Composition API + reactive live updates

## Documentation

| Doc | What it covers |
| --- | --- |
| [Configuration](docs/configuration.md) | The `createDotCMSVue` plugin and `useDotCMSClient`, proxy configuration, and `createDotCMSImageLoader`. |
| [Page Rendering](docs/page-rendering.md) | `DotCMSLayoutBody`, component mapping, per-contentlet slots, and `useEditableDotCMSPage`. |
| [Content Components](docs/content-components.md) | `DotCMSEditableText`, `DotCMSBlockEditorRenderer`, `DotCMSShow`, `useDotCMSShowWhen`, and `toPlain`. |
| [Troubleshooting](docs/troubleshooting.md) | Common issues, debugging tips, and where to get help. |

## Support

We offer multiple channels to get help with the dotCMS Vue SDK:

-   **GitHub Issues**: For bug reports and feature requests, please [open an issue](https://github.com/dotCMS/core/issues/new/choose).
-   **Community Forum**: Join our [community discussions](https://community.dotcms.com/).
-   **Enterprise Support**: Enterprise customers can access premium support through the [dotCMS Support Portal](https://www.dotcms.com/support).

When reporting issues, please include:

-   SDK version you're using
-   Vue version
-   Minimal reproduction steps
-   Expected vs. actual behavior

## Contributing

GitHub pull requests are the preferred method to contribute code to dotCMS. We welcome contributions to the dotCMS Vue SDK! If you'd like to contribute, please:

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
