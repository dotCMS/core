# Vue SDK: Configuration

Configuration reference for `@dotcms/vue` projects. For installation and the basic client setup, see the [overview](../README.md).

## createDotCMSVue / useDotCMSClient

`createDotCMSVue(config)` returns a Vue plugin that builds a dotCMS client and
provides it app-wide. `useDotCMSClient()` retrieves that client from any
component. See [dotCMS Client Configuration](../README.md#dotcms-client-configuration) for
the full setup.

```ts
import { createDotCMSVue } from '@dotcms/vue';

const plugin = createDotCMSVue({ dotcmsUrl, authToken /* …DotCMSClientConfig */ });
app.use(plugin);
```

| Export                    | Signature                                            | Description                                                                                     |
| ------------------------- | ---------------------------------------------------- | ----------------------------------------------------------------------------------------------- |
| `createDotCMSVue(config)` | `(config: DotCMSClientConfig) => DotCMSVuePlugin`    | Vue plugin for `app.use()`. `config` is the same object accepted by `createDotCMSClient`.       |
| `useDotCMSClient()`       | `() => DotCMSClient`                                 | Returns the provided client. Throws if the plugin was not installed. Call it inside `setup`.    |
| `DotCMSVuePlugin.client`  | `DotCMSClient`                                        | The created client instance, for use outside components (e.g. router loaders).                  |

## Proxy Configuration for Static Assets

Configure a proxy to leverage the powerful dotCMS image API, allowing you to resize and serve optimized images efficiently. This enhances application performance and improves the user experience.

### 1. Configure Vite

```ts
// vite.config.ts
import { defineConfig } from 'vite';

export default defineConfig({
    server: {
        proxy: {
            '/dA': {
                target: 'https://your-dotcms-instance.com',
                changeOrigin: true
            }
        }
    }
});
```

Learn more about Vite configuration [here](https://vitejs.dev/config/).

### 2. Usage in Components

Once configured, image URLs in your components will automatically be proxied to your dotCMS instance:

> 📚 Learn more about [Image Resizing and Processing in dotCMS](https://www.dotcms.com/blog/image-resizing-and-processing-in-dotcms-with-angular-and-nextjs).

```vue
<script setup lang="ts">
import type { DotCMSBasicContentlet } from '@dotcms/types';

defineProps<{ contentlet: DotCMSBasicContentlet }>();
</script>

<template>
    <img :src="`/dA/${contentlet.inode}`" :alt="contentlet.title" />
</template>
```

## createDotCMSImageLoader

`createDotCMSImageLoader(dotcmsUrl?)` returns a function that turns a dotCMS asset identifier (or path) into an optimized image URL via the dotCMS image API (the `/dA/` route, which handles resizing and optimization). It's the Vue analog of Angular's `provideDotCMSImageLoader` — Vue has no `IMAGE_LOADER` token, so you call the returned function directly.

Absolute `http(s)://…` URLs are returned unchanged, so mixing dotCMS assets with external/stock imagery just works.

| Argument    | Type     | Required | Default | Description                                                                              |
| ----------- | -------- | -------- | ------- | ---------------------------------------------------------------------------------------- |
| `dotcmsUrl` | `string` | ❌       | `''`    | Base URL of your dotCMS instance. Omit (empty) for site-relative `/dA/…` behind a proxy. |

The returned loader is `(src: string, options?) => string`, where `options` is `{ width?, quality?, languageId? }` (`quality` defaults to `50`, `languageId` to `'1'`).

```ts
import { createDotCMSImageLoader } from '@dotcms/vue';

// Absolute (production)
const image = createDotCMSImageLoader(import.meta.env.VITE_DOTCMS_HOST);
image(contentlet.inode, { width: 800 });
// → https://demo.dotcms.com/dA/<inode>/800w/50q?language_id=1

// Site-relative (dev proxy) — omit the host so the Vite /dA proxy handles it
const proxied = createDotCMSImageLoader();
proxied(contentlet.inode, { width: 800 }); // → /dA/<inode>/800w/50q?language_id=1
```

```vue
<script setup lang="ts">
import { createDotCMSImageLoader } from '@dotcms/vue';
import type { DotCMSBasicContentlet } from '@dotcms/types';

const props = defineProps<{ contentlet: DotCMSBasicContentlet }>();

const image = createDotCMSImageLoader(import.meta.env.VITE_DOTCMS_HOST);
</script>

<template>
    <img :src="image(contentlet.inode, { width: 800 })" :alt="contentlet.title" />
</template>
```

## Related docs

- [`@dotcms/vue` overview](../README.md)
- [Page Rendering](page-rendering.md)
- [Content Components](content-components.md)
- [Troubleshooting](troubleshooting.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
