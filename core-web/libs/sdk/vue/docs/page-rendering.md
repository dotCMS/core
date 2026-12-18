# Vue SDK: Page Rendering

Render dotCMS pages in Vue and keep them editable in the Universal Visual Editor. All components, composables and utilities are imported from `@dotcms/vue`.

## DotCMSLayoutBody

`DotCMSLayoutBody` renders the layout for a dotCMS page (rows → columns → containers → contentlets), dispatching each contentlet to the mapped component. It supports both production and development modes.

| Prop         | Type                       | Required | Default        | Description                                                          |
| ------------ | -------------------------- | -------- | -------------- | -------------------------------------------------------------------- |
| `page`       | `DotCMSPageAsset`          | ✅       | -              | The page asset containing the layout to render                       |
| `components` | `Record<string, Component>`| ✅       | -              | [Map of content type → Vue component](#component-mapping)            |
| `mode`       | `DotCMSPageRendererMode`   | ❌       | `'production'` | [Rendering mode ('production' or 'development')](#layout-body-modes) |

### Usage

```vue
<script setup lang="ts">
import { DotCMSLayoutBody } from '@dotcms/vue';
import type { DotCMSPageAsset } from '@dotcms/types';

import Blog from './content-types/Blog.vue';
import Product from './content-types/Product.vue';

defineProps<{ page: DotCMSPageAsset }>();

const components = {
    Blog,
    Product
};
</script>

<template>
    <DotCMSLayoutBody :page="page" :components="components" />
</template>
```

### Layout Body Modes

-   `production`: Performance-optimized mode that only renders content with explicitly mapped components, leaving unmapped content empty.
-   `development`: Debug-friendly mode that renders a fallback for unmapped content types and shows visual indicators for empty containers and missing mappings. **Inside the UVE, the `mode` prop is ignored:** development behavior (editor `data-dot-*` metadata, fallbacks, empty-container placeholders) is on in Edit mode and off in Preview and Live.

### Component Mapping

The `components` prop maps content type variable names to Vue components. Each contentlet's fields are passed to the matched component as props.

```typescript
const components = {
    Blog: MyBlogCard,
    Product: MyProductCard,
    CustomNoComponent: MyFallback // optional: rendered for unmapped types in dev mode
};
```

-   Keys (e.g. `Blog`, `Product`): must match your [content type variable names](https://dev.dotcms.com/docs/content-types#VariableNames) in dotCMS (they are case-sensitive — e.g. `webPageContent`, `calendarEvent`).
-   Values: the Vue component that renders that content type. Declare a typed props interface for the fields you use — do **not** spread the full `DotCMSBasicContentlet` type onto a component, as Vue runtime-validates every declared prop and dotCMS ships some fields (e.g. `language`, `modDate`) with types that differ from the type defs.
-   The special `CustomNoComponent` key is the fallback rendered when no mapping exists.

> [!TIP]
> Always use the exact content type variable name from dotCMS as the key. You can find it in the Content Types section of your dotCMS admin panel.

### Per-contentlet slots

Beyond mapping by content type, you can override a **specific** contentlet by
its `identifier` using a named slot: `#contentlet-<identifier>`. When present,
the slot renders instead of the mapped component — the Vue analog of the React
SDK's `slots` prop, useful for one-off custom markup or a pre-rendered node.

The contentlet is exposed as the slot's scope prop.

```vue
<template>
    <DotCMSLayoutBody :page="page" :components="components">
        <!-- Renders instead of the Blog component for this one contentlet -->
        <template #contentlet-a1b2c3d4="{ contentlet }">
            <FeaturedBlog :blog="contentlet" />
        </template>
    </DotCMSLayoutBody>
</template>
```

Contentlets without a matching slot fall back to the `components` mapping as usual.

## useEditableDotCMSPage

`useEditableDotCMSPage` wires a page into the Universal Visual Editor and returns a reactive ref that live-updates as an editor makes changes. Outside the UVE it is a pass-through — the returned ref simply holds the initial response.

| Param          | Type                          | Required | Description                                   |
| -------------- | ----------------------------- | -------- | --------------------------------------------- |
| `pageResponse` | `DotCMSComposedPageResponse`  | ✅       | The page response from `client.page.get()`, or a ref/getter of one; when it changes, the UVE re-initializes for the new page |

**Returns** a `Ref<DotCMSComposedPageResponse>` — access `.value.pageAsset` and `.value.content`.

When you use the composable, it:

1. Initializes the UVE with your page data
2. Keeps the editor navigation in sync
3. Subscribes to content changes and swaps in the new page automatically when content is edited, blocks are added/removed, layout changes, or components are moved
4. Cleans up all listeners on unmount

### Usage

```vue
<script setup lang="ts">
import { DotCMSLayoutBody, useEditableDotCMSPage } from '@dotcms/vue';
import { computed } from 'vue';

const props = defineProps<{ pageResponse: unknown }>();

const page = useEditableDotCMSPage(props.pageResponse as never);
const pageAsset = computed(() => page.value?.pageAsset);

const components = {
    /* content-type → component map */
};
</script>

<template>
    <DotCMSLayoutBody v-if="pageAsset" :page="pageAsset" :components="components" />
</template>
```

> [!IMPORTANT]
> Store the page response in a `shallowRef` (not a deep `ref`). A deep `ref` wraps the whole page in reactive Proxies, which the UVE cannot `postMessage` to the editor (`DataCloneError`). See [`toPlain`](content-components.md#toplain).

## Related docs

- [`@dotcms/vue` overview](../README.md)
- [Configuration](configuration.md)
- [Content Components](content-components.md)
- [Troubleshooting](troubleshooting.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
