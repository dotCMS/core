# React SDK: Configuration

Optional configuration for `@dotcms/react` projects. For installation and the basic client setup, see the [overview](../README.md).

## Proxy Configuration for Static Assets

Configure a proxy to leverage the powerful dotCMS image API, allowing you to resize and serve optimized images efficiently. This enhances application performance and improves user experience, making it a strategic enhancement for your project.

### 1. Configure Vite

```ts
// vite.config.ts
import { defineConfig } from 'vite';
import dns from 'node:dns';

dns.setDefaultResultOrder('verbatim');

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

>📚 Learn more about [Image Resizing and Processing in dotCMS with Angular and Next.js](https://www.dotcms.com/blog/image-resizing-and-processing-in-dotcms-with-angular-and-nextjs).

```typescript
// /components/my-dotcms-image.tsx
import type { DotCMSBasicContentlet } from '@dotcms/types';

export const MyDotCMSImageComponent = ({ inode, title }: DotCMSBasicContentlet) => {
    return <img src={`/dA/${inode}`} alt={title} />;
}
```

## Related docs

- [`@dotcms/react` overview](../README.md)
- [Page Rendering](page-rendering.md)
- [Content Components](content-components.md)
- [AI Search](ai-search.md)
- [Troubleshooting](troubleshooting.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
