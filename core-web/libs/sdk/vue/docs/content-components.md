# Vue SDK: Content Components

Components, composables and utilities for rendering and editing individual content: editable text, Block Editor content, and content that shows only in certain editor modes. All components, composables and utilities are imported from `@dotcms/vue`.

## DotCMSEditableText

`DotCMSEditableText` enables inline editing of a single text field in dotCMS. Inside the UVE in edit mode it mounts a TinyMCE editor; everywhere else it renders the field's current value.

| Prop         | Type                          | Required | Default   | Description                                                        |
| ------------ | ----------------------------- | -------- | --------- | ------------------------------------------------------------------ |
| `contentlet` | `T extends DotCMSBasicContentlet` | ✅   | -         | The contentlet containing the editable field                       |
| `fieldName`  | `keyof T`                     | ✅       | -         | Name of the field to edit (must be a valid key of the contentlet)  |
| `mode`       | `'plain' \| 'minimal' \| 'full'` | ❌    | `'plain'` | TinyMCE toolbar preset. `full` enables the full style bubble menu.  |
| `format`     | `'text' \| 'html'`            | ❌       | `'text'`  | The format the editor uses when it loads and saves the field in edit mode: `text` saves plain text, `html` keeps markup. Outside the editor, the value is always rendered as HTML. |

### Usage

```vue
<script setup lang="ts">
import { DotCMSEditableText } from '@dotcms/vue';
import type { DotCMSBasicContentlet } from '@dotcms/types';

// Receives the whole contentlet, so use it as a child component. Components in
// DotCMSLayoutBody's `components` map get the contentlet's fields as separate props instead.
const props = defineProps<{ contentlet: DotCMSBasicContentlet }>();
</script>

<template>
    <div class="banner">
        <img :src="`/dA/${contentlet.inode}`" :alt="contentlet.title" />
        <h2>
            <DotCMSEditableText :contentlet="contentlet" field-name="title" />
        </h2>
    </div>
</template>
```

### Editor Integration

-   Detects UVE edit mode and enables inline TinyMCE editing.
-   Sends the edited content back to the editor on blur, without opening the full content dialog.
-   The TinyMCE script is loaded from your dotCMS instance (`dotCMSHost`), so no extra TinyMCE install is required.

## DotCMSBlockEditorRenderer

`DotCMSBlockEditorRenderer` renders [Block Editor](https://dev.dotcms.com/docs/block-editor) content from dotCMS, with support for custom block renderers.

| Prop              | Type                        | Required | Default | Description                                                     |
| ----------------- | --------------------------- | -------- | ------- | --------------------------------------------------------------- |
| `blocks`          | `BlockEditorNode`           | ✅       | -       | The Block Editor field value to render                          |
| `customRenderers` | `CustomRenderer`            | ❌       | -       | Custom Vue components for specific block types / content types  |
| `className`       | `string`                    | ❌       | -       | CSS class applied to the container                              |
| `style`           | `CSSProperties`             | ❌       | -       | Inline styles for the container                                 |
| `isDevMode`       | `boolean`                   | ❌       | `false` | When `true`, shows a visible message for invalid/unknown blocks |

> **`className`/`style` vs native `class`/`style`:** the `className` and `style`
> props mirror the React SDK so the same code shape works across frameworks. This
> component renders the content container, or, when `isDevMode` is true, an
> error box for invalid blocks (nothing at all for invalid blocks otherwise); a
> native `class` falls through to whichever one renders. To style the content
> container specifically, use the `className` and `style` props:
>
> ```vue
> <DotCMSBlockEditorRenderer
>     :blocks="contentlet.myBlockEditorField"
>     class-name="prose max-w-none"
>     :style="{ marginTop: '1rem' }" />
> ```

### Usage

A custom renderer is a Vue component that receives the block as a `node` prop and the rendered children in its default `<slot />`.

```vue
<!-- CustomHeading.vue -->
<script setup lang="ts">
import type { CustomRendererProps } from '@dotcms/vue';

defineProps<CustomRendererProps>();
</script>

<template>
    <h1 class="my-heading"><slot /></h1>
</template>
```

```vue
<!-- DetailPage.vue -->
<script setup lang="ts">
import { DotCMSBlockEditorRenderer, type CustomRenderer } from '@dotcms/vue';
import type { BlockEditorNode, DotCMSBasicContentlet } from '@dotcms/types';

import CustomHeading from './CustomHeading.vue';

const props = defineProps<{ contentlet: DotCMSBasicContentlet & { myBlockEditorField: BlockEditorNode } }>();

const customRenderers: CustomRenderer = {
    heading: CustomHeading
};
</script>

<template>
    <DotCMSBlockEditorRenderer
        :blocks="contentlet.myBlockEditorField"
        :custom-renderers="customRenderers" />
</template>
```

### Recommendations

-   Should not be used together with [`DotCMSEditableText`](#dotcmseditabletext) on the same field.
-   Be mindful that the CSS cascade can affect the look and feel of your blocks.
-   Only works with [Block Editor fields](https://dev.dotcms.com/docs/block-editor). For other text fields, use [`DotCMSEditableText`](#dotcmseditabletext).

## DotCMSShow

`DotCMSShow` conditionally renders its slot content based on the current UVE mode — useful for editor-only affordances like Edit or Reorder buttons.

| Prop   | Type       | Required | Default          | Description                                              |
| ------ | ---------- | -------- | ---------------- | -------------------------------------------------------- |
| `when` | `UVE_MODE` | ❌       | `UVE_MODE.EDIT`  | The UVE mode in which the slot content should be shown. Outside the Universal Visual Editor, the content is not shown. |

### Usage

```vue
<script setup lang="ts">
import { DotCMSShow } from '@dotcms/vue';
import { UVE_MODE } from '@dotcms/types';
</script>

<template>
    <DotCMSShow :when="UVE_MODE.EDIT">
        <button>Edit</button>
    </DotCMSShow>
</template>
```

📚 Learn more about the `UVE_MODE` enum in the [dotCMS UVE documentation](https://dev.dotcms.com/docs/universal-visual-editor).

## useDotCMSShowWhen

`useDotCMSShowWhen` returns a reactive boolean for whether the current UVE mode matches — useful for mode-based logic outside of the template.

| Param  | Type       | Required | Description                        |
| ------ | ---------- | -------- | ---------------------------------- |
| `when` | `UVE_MODE` (or a ref/getter of one) | ✅ | The UVE mode to check against. Outside the Universal Visual Editor, the value is always `false`. |

### Usage

```vue
<script setup lang="ts">
import { useDotCMSShowWhen } from '@dotcms/vue';
import { UVE_MODE } from '@dotcms/types';

const isEditMode = useDotCMSShowWhen(UVE_MODE.EDIT); // Readonly<Ref<boolean>>
</script>

<template>
    <button v-if="isEditMode">Edit</button>
</template>
```

## useDotCMSPageContext

`useDotCMSPageContext` gives a component rendered inside `DotCMSLayoutBody` (a mapped content-type component, or anything it renders) access to the page without prop drilling. It returns a `ComputedRef<DotCMSPageContextValue>` with:

| Field               | Type                         | Description                                                                 |
| ------------------- | ---------------------------- | --------------------------------------------------------------------------- |
| `pageAsset`         | `DotCMSPageAsset`            | The page being rendered (updates live in the UVE)                           |
| `mode`              | `DotCMSPageRendererMode`     | The `mode` passed to `DotCMSLayoutBody`                                     |
| `isDevMode`         | `boolean`                    | Whether development behavior is on (see [Layout Body Modes](page-rendering.md#layout-body-modes)) |
| `isAnalyticsActive` | `boolean`                    | Whether dotCMS Analytics is active                                          |
| `userComponents`    | `Record<string, Component>`  | The `components` map passed to `DotCMSLayoutBody`                           |
| `slots`             | `Record<string, Slot>`       | Per-contentlet slots passed to `DotCMSLayoutBody`, keyed by identifier       |

Outside `DotCMSLayoutBody` it returns an empty context (an empty `pageAsset`, `isDevMode: false`).

```vue
<script setup lang="ts">
import { computed } from 'vue';
import { useDotCMSPageContext } from '@dotcms/vue';

const ctx = useDotCMSPageContext();
const pageTitle = computed(() => ctx.value.pageAsset.page?.title);
</script>

<template>
    <p v-if="ctx.isDevMode">Page: {{ pageTitle }}</p>
</template>
```

`DOTCMS_PAGE_CONTEXT` (the injection key) and `provideDotCMSPageContext` are also exported, for code that renders the layout tree itself; `DotCMSLayoutBody` already provides the context, so most apps don't need them.

## toPlain

`toPlain` deep-unwraps a Vue reactive value (refs / reactive proxies) into a plain, structured-clone-safe object. Use it before passing reactive data to UVE editor actions (`editContentlet`, `enableBlockEditorInline`, …) from `@dotcms/uve`, which send their argument to the editor via `postMessage`.

```vue
<script setup lang="ts">
import { toPlain } from '@dotcms/vue';
import { editContentlet } from '@dotcms/uve';
import type { DotCMSBasicContentlet } from '@dotcms/types';

const props = defineProps<{ contentlet: DotCMSBasicContentlet }>();

const onEdit = () => editContentlet(toPlain(props.contentlet));
</script>
```

## Related docs

- [`@dotcms/vue` overview](../README.md)
- [Configuration](configuration.md)
- [Page Rendering](page-rendering.md)
- [Troubleshooting](troubleshooting.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
