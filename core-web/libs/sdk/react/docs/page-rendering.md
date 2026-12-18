# React SDK: Page Rendering

Render dotCMS pages in React and keep them editable in the Universal Visual Editor. All components and hooks should be imported from `@dotcms/react`.

## DotCMSLayoutBody

`DotCMSLayoutBody` is a component used to render the layout for a DotCMS page, supporting both production and development modes.

| Input        | Type                     | Required | Default        | Description                                    |
| ------------ | ------------------------ | -------- | -------------- | ---------------------------------------------- |
| `page`       | `DotCMSPageAsset \| undefined` | ✅ | -            | The page asset containing the layout to render (`undefined` until it loads) |
| `components` | `Record<string, React.ComponentType<any>>` | ✅ | `{}`  | [Map of content type → React component](#component-mapping)          |
| `mode`       | `DotCMSPageRendererMode` | ❌       | `'production'` | [Rendering mode ('production' or 'development')](#layout-body-modes) |
| `slots`      | `Record<string, ReactNode>` | ❌    | `{}`           | Pre-rendered server component nodes keyed by contentlet identifier. See [`buildSlots`](#buildslots). |

### Next.js App Router

`DotCMSLayoutBody` requires a `"use client"` parent because `components` is a map of React component functions, which React cannot serialize across the server→client boundary. The recommended pattern is to fetch data in the server page and pass the plain result to a client wrapper:

```tsx
// page.tsx — server component, fetches data only
export default async function Page() {
    const pageContent = await getDotCMSPage(path);
    return <PageView pageContent={pageContent} />;
}
```

```tsx
// PageView.tsx — "use client", owns components and renders layout
'use client';

export function PageView({ pageContent }) {
    const { pageAsset } = useEditableDotCMSPage(pageContent) ?? {};
    return <DotCMSLayoutBody page={pageAsset} components={pageComponents} />;
}
```

In a server component, `@dotcms/react` resolves to a server-safe build (the `react-server` export condition) that includes only `DotCMSLayoutBody`, `DotCMSBlockEditorRenderer`, `buildSlots` and the types. The hooks (`useEditableDotCMSPage`, `useDotCMSShowWhen`, `useAISearch`), `DotCMSShow` and `DotCMSEditableText` are not in it; import them from a `"use client"` file.

### Usage

```tsx
import type { DotCMSPageResponse } from '@dotcms/types';
import { DotCMSLayoutBody } from '@dotcms/react';

import { MyBlogCard } from './MyBlogCard';
import { DotCMSProductComponent } from './DotCMSProductComponent';

const COMPONENTS_MAP = {
    Blog: MyBlogCard,
    Product: DotCMSProductComponent
};

const MyPage = ({ pageAsset }: DotCMSPageResponse) => {
    return <DotCMSLayoutBody page={pageAsset} components={COMPONENTS_MAP} />;
};
```

### buildSlots

Use `buildSlots` when you have Next.js async server components that need to fetch their own data. Since async server components can't be called from inside a client component tree, pre-render them on the server and pass the result into the layout via `slots`:

```tsx
import { buildSlots, DotCMSLayoutBody } from '@dotcms/react';

// BlogListContainer is an async server component that fetches its own data
const slots = await buildSlots(pageContent.pageAsset.containers, {
    BlogList: BlogListContainer,
});

<DotCMSLayoutBody page={pageAsset} components={pageComponents} slots={slots} />
```

The layout renders the pre-rendered slot node for a contentlet if one exists, otherwise falls back to the matching entry in `components`.

### Layout Body Modes

-   `production`: Performance-optimized mode that only renders content with explicitly mapped components, leaving unmapped content empty.
-   `development`: Debug-friendly mode that renders placeholders for unmapped content types and empty containers, and logs an error to the console when a container is missing from the page data. Inside the UVE, the `mode` prop is ignored: development behavior is on in Edit mode and off in Preview and Live.

### Component Mapping

The `DotCMSLayoutBody` component uses a `components` prop to map content type variable names to React components. This allows you to render different components for different content types.

**Load the mapped components dynamically.** A static map makes every component reachable from the client entry, so a visitor downloads all of them on every route — even the ones that page never renders. Wrapping each in a dynamic import gives each component its own chunk, fetched only when a page actually contains that content type.

In Next.js, use `next/dynamic`:

```tsx
import dynamic from 'next/dynamic';

import { CustomNoComponent } from './Empty';

export const pageComponents = {
    Blog: dynamic(() => import('./MyBlogCard')),
    Product: dynamic(() => import('./DotCMSProductComponent')),
    // The fallback for unmapped content types stays eager: it should render without
    // waiting on a network round-trip, and it is small.
    CustomNoComponent
};
```

Anywhere else — Astro, Vite, plain React — use `React.lazy`:

```tsx
import { lazy } from 'react';

export const pageComponents = {
    Blog: lazy(() => import('./MyBlogCard')),
    Product: lazy(() => import('./DotCMSProductComponent'))
};
```

`next/dynamic` brings its own Suspense boundary. `React.lazy` does not, but you do not need to add one: `DotCMSLayoutBody` wraps every contentlet in a Suspense boundary, so a lazy component can be mapped directly.

-   Keys (e.g., `Blog`, `Product`): Match your [content type variable names](https://dev.dotcms.com/docs/content-types#VariableNames) in dotCMS
-   Values: any React component type — including the result of `next/dynamic` or `React.lazy`

> [!TIP]
> Always use the exact content type variable name from dotCMS as the key. You can find this in the Content Types section of your dotCMS admin panel.

> [!WARNING]
> Avoid re-exporting your content-type components from a barrel (`export * from './Banner'`). Anything importing that barrel makes every component statically reachable, which puts them all back in the initial bundle no matter how the map loads them.

### Migrating an existing app to dynamic mapping

Earlier versions of our examples showed a static component map, so an app built from them ships **every** mapped component on **every** route. If you have dozens of content types, that is the single biggest thing you can fix — and upgrading the SDK does not fix it for you, because the map lives in your code.

Measured on the Next.js example with 135 mapped content types, one realistic component each:

| Component map | Initial route JS | Mapped components in the initial bundle |
| --- | --- | --- |
| Static imports | 892.7 KB raw / 250.4 KB gzip | **135 of 135** |
| `next/dynamic` | 792.6 KB raw / 238.1 KB gzip | **0 of 135** |

Every mapped component leaves the initial route and is fetched only when a page contains that content type. How much weight that removes depends on your components: the 100 KB above is what 135 modest ones cost, and real component libraries are usually heavier.

To migrate:

1. Wrap each entry in the map with `next/dynamic` (or `React.lazy` outside Next.js). Keep the unmatched-type fallback eager.
2. Delete any barrel that re-exports your content-type components, and import them directly where you need them elsewhere. A single `export * from './Banner'` re-exports every component from one module and undoes the whole change.
3. Do the same for the `customRenderers` map you pass to `DotCMSBlockEditorRenderer` if it maps more than a handful of components.
4. Rebuild and confirm. The quickest check is to map a component no page uses, give it a unique string, and grep the production client chunks for that string — it should appear only in its own chunk. `examples/scripts/check-initial-bundle.mjs` in this repository does exactly that for the Next.js and Astro examples and can be pointed at your build.

`next/dynamic` keeps server rendering on by default, so this does not change what the crawler sees.

## useEditableDotCMSPage

`useEditableDotCMSPage` is a hook that enables real-time page updates when using the Universal Visual Editor.

| Param          | Type                 | Required | Description                                   |
| -------------- | -------------------- | -------- | --------------------------------------------- |
| `pageResponse` | `DotCMSComposedPageResponse \| undefined` | ✅ | The page response from `client.page.get()`. Pass `undefined` while it loads; the hook returns `undefined` until it has a page asset. |

### Service Lifecycle & Operations

When you use the hook, it:

1. Initializes the UVE with your page data
2. Sets up communication channels with the editor
3. Tracks content changes in real-time
4. Updates your page automatically when:
    - Content is edited inline
    - Blocks are added or removed
    - Layout changes are made
    - Components are moved
5. Cleans up all listeners and connections on destroy

### Usage

```tsx
'use client';

import { useEditableDotCMSPage, DotCMSLayoutBody } from '@dotcms/react';
import type { DotCMSPageResponse } from '@dotcms/types';

const COMPONENTS_MAP = {
    Blog: BlogComponent,
    Product: ProductComponent
};

export function DotCMSPage({ pageResponse }: { pageResponse: DotCMSPageResponse }) {
    const { pageAsset } = useEditableDotCMSPage(pageResponse) ?? {};
    return <DotCMSLayoutBody page={pageAsset} components={COMPONENTS_MAP} />;
}
```

## Related docs

- [`@dotcms/react` overview](../README.md)
- [Configuration](configuration.md)
- [Content Components](content-components.md)
- [AI Search](ai-search.md)
- [Troubleshooting](troubleshooting.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
