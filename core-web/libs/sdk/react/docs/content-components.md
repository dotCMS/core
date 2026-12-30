# React SDK: Content Components

Components and hooks for rendering and editing individual content: editable text, Block Editor content, and content that shows only in certain editor modes. All components and hooks should be imported from `@dotcms/react`.

## DotCMSEditableText

`DotCMSEditableText` is a component for inline editing of text fields in dotCMS, supporting plain text, text area, and WYSIWYG fields.

| Input        | Type                | Required | Description                                                                                                                                                                                                                 |
| ------------ | ------------------- | -------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `contentlet` | `T extends DotCMSBasicContentlet`  | ✅       | The contentlet containing the editable field                                                                                                   |
| `fieldName`  | `keyof T`                     | ✅       | Name of the field to edit, which must be a valid key of the contentlet type `T`                                                                |
| `mode`       | `'plain' \| 'minimal' \| 'full'` | ❌       | `plain` (default): Supports text editing. Does not show style controls. <br/> `minimal`: Bold, italic, underline, and link controls. <br/> `full`: Enables a bubble menu with style options. This mode only works with [`WYSIWYG` fields](https://dev.dotcms.com/docs/the-wysiwyg-field). |
| `format`     | `'text' \| 'html'`  | ❌       | The format the editor uses when it loads and saves the field in edit mode: <br/> `text` (default): saved as plain text <br/> `html`: saved with HTML markup <br/> Outside the editor, the field's value is always rendered as HTML.                                                                                                                          |

### Usage

```tsx
import type { DotCMSBasicContentlet } from '@dotcms/types';
import { DotCMSEditableText } from '@dotcms/react';

// Mapped components (in DotCMSLayoutBody's `components`) receive the contentlet's fields as props.
const MyBannerComponent = (contentlet: DotCMSBasicContentlet & { link: string }) => {
    const { inode, title, link } = contentlet;

    return (
        <div className="flex overflow-hidden relative justify-center items-center w-full h-96 bg-gray-200">
            <img className="object-cover w-full" src={`/dA/${inode}`} alt={title} />
            <div className="flex absolute inset-0 flex-col justify-center items-center p-4 text-center text-white">
                <h2 className="mb-2 text-6xl font-bold text-shadow">
                    <DotCMSEditableText fieldName="title" contentlet={contentlet} />
                </h2>
                <a
                    href={link}
                    className="p-4 text-xl bg-red-400 rounded-sm transition duration-300 hover:bg-red-500">
                    See more
                </a>
            </div>
        </div>
    );
};

export default MyBannerComponent;
```

### Editor Integration

-   Detects UVE edit mode and enables inline TinyMCE editing
-   Triggers a `Save` [workflow action](https://dev.dotcms.com/docs/workflows) on blur without needing full content dialog.

## DotCMSBlockEditorRenderer

`DotCMSBlockEditorRenderer` is a component for rendering [Block Editor](https://dev.dotcms.com/docs/block-editor) content from dotCMS with support for custom block renderers.

| Input             | Type                 | Required | Default | Description                                                                                                |
| ----------------- | -------------------- | -------- | ------- | ---------------------------------------------------------------------------------------------------------- |
| `blocks`          | `BlockEditorNode`    | ✅       | -       | The [Block Editor](https://dev.dotcms.com/docs/block-editor) content to render                             |
| `customRenderers` | `CustomRenderer`     | ❌       | -       | Custom rendering functions for specific [block types](https://dev.dotcms.com/docs/block-editor#BlockTypes) |
| `className`       | `string`             | ❌       | -       | CSS class to apply to the container                                                                        |
| `style`           | `CSSProperties`      | ❌       | -       | Inline styles for the container                                                                            |
| `isDevMode`       | `boolean`            | ❌       | `false` | When `true`, shows a visible error message if the `blocks` data is invalid. When `false` (default), invalid blocks render nothing silently. |

### Usage

```tsx
import type { BlockEditorNode, DotCMSBasicContentlet } from '@dotcms/types';
import { DotCMSBlockEditorRenderer } from '@dotcms/react';

import { MyCustomBannerBlock } from './MyCustomBannerBlock';
import { MyCustomHeading } from './MyCustomHeading';

const CUSTOM_RENDERERS = {
    customBannerBlock: MyCustomBannerBlock,
    heading: MyCustomHeading // keys are block types; `node.attrs.level` holds the heading level
};

type Article = DotCMSBasicContentlet & { YOUR_BLOCK_EDITOR_FIELD: BlockEditorNode };

const DetailPage = ({ contentlet }: { contentlet: Article }) => {
    return (
        <DotCMSBlockEditorRenderer
            blocks={contentlet.YOUR_BLOCK_EDITOR_FIELD}
            customRenderers={CUSTOM_RENDERERS}
        />
    );
};
```

### Next.js Server Components

`DotCMSBlockEditorRenderer` can be used directly in a Next.js server component — it has no hooks or browser dependencies:

```tsx
// app/article/page.tsx — server component
import { DotCMSBlockEditorRenderer } from '@dotcms/react';
import type { BlockEditorNode, DotCMSBasicContentlet } from '@dotcms/types';

type Article = DotCMSBasicContentlet & { myBlockEditorField: BlockEditorNode };

export default async function ArticlePage() {
    const { pageAsset } = await getDotCMSPage('/article');
    // contentlets are grouped by container UUID (e.g. 'uuid-1')
    const [article] = pageAsset.containers['<container-id>'].contentlets['uuid-1'] as Article[];
    const blocks = article.myBlockEditorField;

    return (
        <DotCMSBlockEditorRenderer
            blocks={blocks}
            isDevMode={process.env.NODE_ENV === 'development'}
        />
    );
}
```

### Recommendations

-   Should not be used with [`DotCMSEditableText`](#dotcmseditabletext)
-   Take into account the CSS cascade can affect the look and feel of your blocks.
-   `DotCMSBlockEditorRenderer` only works with [Block Editor fields](https://dev.dotcms.com/docs/block-editor). For other fields, use [`DotCMSEditableText`](#dotcmseditabletext).

📘 For advanced examples, customization options, and best practices, refer to the [DotCMSBlockEditorRenderer README](https://github.com/dotCMS/core/tree/main/core-web/libs/sdk/react/src/lib/next/components/DotCMSBlockEditorRenderer).

## DotCMSShow

`DotCMSShow` is a component for conditionally rendering content based on the current UVE mode. Useful for mode-based behaviors outside of render logic.

| Input      | Type        | Required | Description                                                                                                                                                                                                         |
| ---------- | ----------- | -------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `children` | `ReactNode` | ✅       | Content to be conditionally rendered                                                                                                                                                                                |
| `when`     | `UVE_MODE`  | ❌ (default `UVE_MODE.EDIT`) | The `UVE` mode when content should be displayed: <br/> `UVE_MODE.EDIT`: Only visible in edit mode <br/> `UVE_MODE.PREVIEW`: Only visible in preview mode <br/> `UVE_MODE.LIVE`: Only visible in the editor's live view <br/> Outside the Universal Visual Editor, the content is not shown. |

### Usage

```tsx
import { UVE_MODE } from '@dotcms/types';
import { DotCMSShow } from '@dotcms/react';

const MyComponent = () => {
    return (
        <DotCMSShow when={UVE_MODE.EDIT}>
            <div>This will only render in UVE EDIT mode</div>
        </DotCMSShow>
    );
};
```

📚 Learn more about the `UVE_MODE` enum in the [dotCMS UVE Package Documentation](https://dev.dotcms.com/docs/universal-visual-editor).

## useDotCMSShowWhen

`useDotCMSShowWhen` is a hook for conditionally showing content based on the current UVE mode. Useful for mode-based behaviors outside of render logic.

| Param  | Type       | Required | Description                                                                                                                                                                                                         |
| ------ | ---------- | -------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `when` | `UVE_MODE` | ✅       | The `UVE` mode when content should be displayed: <br/> `UVE_MODE.EDIT`: Only visible in edit mode <br/> `UVE_MODE.PREVIEW`: Only visible in preview mode <br/> `UVE_MODE.LIVE`: Only visible in the editor's live view <br/> Outside the Universal Visual Editor, the content is not shown. |

### Usage

```tsx
import { UVE_MODE } from '@dotcms/types';
import { useDotCMSShowWhen } from '@dotcms/react';

const MyEditButton = () => {
    const isEditMode = useDotCMSShowWhen(UVE_MODE.EDIT); // returns a boolean

    if (isEditMode) {
        return <button>Edit</button>;
    }

    return null;
};
```

## Related docs

- [`@dotcms/react` overview](../README.md)
- [Configuration](configuration.md)
- [Page Rendering](page-rendering.md)
- [AI Search](ai-search.md)
- [Troubleshooting](troubleshooting.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
