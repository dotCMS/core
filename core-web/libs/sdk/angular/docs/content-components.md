# Angular SDK: Content Components

Components and directives for rendering and editing individual content: editable text, Block Editor content, and content that shows only in certain editor modes. All components, directives, and services should be imported from `@dotcms/angular`.

## DotCMSEditableText

`DotCMSEditableText` is a component for inline editing of text fields in dotCMS, supporting plain text, text area, and WYSIWYG fields.

| Input        | Type                | Required | Description                                                                                                                                                                                                                 |
|--------------|---------------------|----------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `contentlet` | `T extends DotCMSBasicContentlet`  | ✅       | The contentlet containing the editable field                                                                                                   |
| `fieldName`  | `keyof T`                     | ✅       | Name of the field to edit, which must be a valid key of the contentlet type `T`                                                                |
| `mode`       | `'plain' \| 'minimal' \| 'full'` | ❌       | `plain` (default): Supports text editing. Does not show style controls. <br/> `minimal`: Bold, italic, underline, and link controls. <br/> `full`: Enables a bubble menu with style options. This mode only works with [`WYSIWYG` fields](https://dev.dotcms.com/docs/the-wysiwyg-field). |
| `format`     | `'text' \| 'html'`  | ❌       | The format the editor uses when it loads and saves the field in edit mode: <br/> `text` (default): saved as plain text <br/> `html`: saved with HTML markup <br/> Outside the editor, the field's value is always rendered as HTML.                                                                                                                          |

### Usage

```typescript
import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';

import { DotCMSBasicContentlet } from '@dotcms/types';
import { DotCMSEditableTextComponent } from '@dotcms/angular';

@Component({
    selector: 'app-your-component',
    imports: [RouterLink, DotCMSEditableTextComponent],
    template: `
        <div
            class="flex overflow-hidden relative justify-center items-center w-full h-96 bg-gray-200">
            <img
                class="object-cover w-full"
                [src]="'/dA/' + contentlet().inode"
                [alt]="contentlet().title" />
            <div
                class="flex absolute inset-0 flex-col justify-center items-center p-4 text-center text-white">
                <h2 class="mb-2 text-6xl font-bold text-shadow">
                    <dotcms-editable-text fieldName="title" [contentlet]="contentlet()" />
                </h2>
                <a
                    class="p-4 text-xl bg-red-400 rounded-sm transition duration-300 hover:bg-red-500"
                    [routerLink]="contentlet().link">
                    See more
                </a>
            </div>
        </div>
    `
})
export class MyBannerComponent {
    contentlet = input.required<DotCMSBasicContentlet & { link: string }>();
}
```

### Editor Integration

-   Detects UVE edit mode and enables inline TinyMCE editing
-   Triggers a `Save` [workflow action](https://dev.dotcms.com/docs/workflows) on blur without needing the full content dialog.

## DotCMSBlockEditorRendererNative

`DotCMSBlockEditorRendererNative` is the recommended renderer for [Block Editor](https://dev.dotcms.com/docs/block-editor) content. It emits **clean semantic HTML** — `<ul><li><p>…</p></li></ul>` — with no custom wrapper elements between semantic tags.

> The original `DotCMSBlockEditorRenderer` is deprecated and retained for backward compatibility. See the component's TSDoc and [`MIGRATION.md`](../MIGRATION.md#migrating-to-the-semantic-block-editor-renderer) for the migration path: swap the tag and the import.

### Why it matters

The host element is the real semantic tag (`<ul>`, `<li>`, `<p>`, `<h1>`–`<h6>`, ...) and recursion is done through `ng-template` outlets that render as HTML comment nodes (invisible to the accessibility tree), so `<li>` stays a true DOM child of `<ul>` — the relationship the HTML spec and assistive technology require, and that accessibility scanners flag when broken. This applies inside table cells and grid columns too: `<td><ul><li>…` stays intact.

| Input             | Type                 | Required | Description                                                                                                |
|-------------------|----------------------|----------|------------------------------------------------------------------------------------------------------------|
| `blocks`          | `BlockEditorNode`               | ❌       | The [Block Editor](https://dev.dotcms.com/docs/block-editor) content to render                             |
| `customRenderers` | `CustomRenderer`                | ❌       | Custom rendering functions for specific [block types](https://dev.dotcms.com/docs/block-editor#BlockTypes) |
| `class`           | `string`                        | ❌       | CSS class to apply to the container                                                                        |
| `style`           | `string \| Record<string, string>` | ❌   | Inline styles for the container                                                                            |

### Usage

```typescript
import { Component, input, signal } from '@angular/core';

import { BlockEditorNode, DotCMSBasicContentlet } from '@dotcms/types';
import { DotCMSBlockEditorRendererNativeComponent } from '@dotcms/angular';

const CUSTOM_RENDERERS = {
    customBlock: import('./custom-block.component').then((c) => c.CustomBlockComponent),
    // keys are block types; a heading's level is in `node.attrs.level`
    heading: import('./custom-heading.component').then((c) => c.CustomHeadingComponent)
};

@Component({
    selector: 'app-your-component',
    imports: [DotCMSBlockEditorRendererNativeComponent],
    template: `
        <dotcms-block-editor-renderer-native
            [blocks]="contentlet().myBlockEditorField"
            [customRenderers]="customRenderers()" />
    `
})
export class MyBannerComponent {
    contentlet = input.required<DotCMSBasicContentlet & { myBlockEditorField: BlockEditorNode }>();
    readonly customRenderers = signal(CUSTOM_RENDERERS);
}
```

### Recommendations

-   Should not be used with [`DotCMSEditableText`](#dotcmseditabletext).
-   Keep in mind that the CSS cascade can affect the look and feel of your blocks.

## DotCMSShowWhen

`DotCMSShowWhen` is a `directive` for conditionally showing content based on the current UVE mode. Useful for mode-based behaviors outside of render logic.

| Input  | Type       | Required | Description                                                                                                                                                                                                         |
|--------|------------|----------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `dotCMSShowWhen` (used as `*dotCMSShowWhen="uveMode.EDIT"`) | `UVE_MODE` | ✅ | The `UVE` mode when content should be displayed (nothing is rendered until this input is set): <br/> `UVE_MODE.EDIT`: Only visible in edit mode <br/> `UVE_MODE.PREVIEW`: Only visible in preview mode <br/> `UVE_MODE.LIVE`: Only visible in the editor's live view <br/> Outside the Universal Visual Editor, the content is not shown. |

### Usage

```typescript
import { Component } from '@angular/core';

import { DotCMSShowWhenDirective } from '@dotcms/angular';
import { UVE_MODE } from '@dotcms/types';

@Component({
    selector: 'app-your-component',
    imports: [DotCMSShowWhenDirective],
    template: `
        <div *dotCMSShowWhen="uveMode.EDIT">Only visible in edit mode</div>
    `
})
export class YourComponent {
    readonly uveMode = UVE_MODE;
}
```

📚 Learn more about the `UVE_MODE` enum in the [dotCMS UVE Package Documentation](https://dev.dotcms.com/docs/universal-visual-editor).

## Related docs

- [`@dotcms/angular` overview](../README.md)
- [Configuration](configuration.md)
- [Page Rendering](page-rendering.md)
- [Troubleshooting](troubleshooting.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
