# React SDK: Troubleshooting

Solutions to common problems with `@dotcms/react`, and how to get more help.

## Common Issues & Solutions

### Universal Visual Editor (UVE)

1. **UVE Not Loading**: Page loads but UVE controls are not visible
    - **Possible Causes**:
        - Incorrect UVE configuration
        - Missing API token permissions
        - Missing the `useEditableDotCMSPage` hook to enable UVE.
    - **Solutions**:
        - Verify UVE app configuration in dotCMS admin
        - Check API token has edit permissions
        - Ensure `dotcmsUrl` matches your instance URL exactly

### Missing Content

1. **Components Not Rendering**: Empty spaces where content should appear

    - **Possible Causes**:
        - Missing component mappings
        - Incorrect content type variable names
    - **Solutions**:
        - Check component registration in `components` prop
        - Verify content type variable names match exactly
        - Enable `development` mode to show placeholders for unmapped content types

2. **Asset Loading Issues**: Images or files not loading
    - **Possible Causes**:
        - Proxy configuration issues
        - CORS restrictions
    - **Solutions**:
        - Verify proxy settings in `vite.config.ts`
        - Check network tab for CORS errors
        - Ensure `/dA` path is properly configured

### Development Setup

1. **Build Errors**: `npm install` fails

    - **Solutions**:
        - Clear npm cache: `npm cache clean --force`
        - Delete `node_modules` and reinstall
        - Verify Node.js version compatibility

2. **Runtime Errors**: Console errors about missing imports or components not rendering
    - **Solutions**:
        - Check all imports are from `@dotcms/react`
        - Verify all peer dependencies are installed
        - Update to latest compatible versions

### Next.js App Router Integration

1. **Server Component Errors**: Errors about React class components in Server Components

    - **Possible Causes**:
        - Using dotCMS components directly in Server Components
        - Missing 'use client' directive
        - Incorrect data fetching pattern
    - **Solutions**:

        1. Split your code into Server and Client Components:

            ```tsx
            // app/page.tsx (Server Component)
            import { DotCMSPage } from '@/components/DotCMSPage';
            import { dotCMSClient } from '@/lib/dotCMSClient';

            export default async function Page() {
                const pageResponse = await dotCMSClient.page.get('/index');
                return <DotCMSPage pageResponse={pageResponse} />;
            }
            ```

            ```tsx
            // components/DotCMSPage.tsx (Client Component)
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

        2. Always fetch data in Server Components for better performance
        3. Use Client Components only for rendering dotCMS interactive components

## Debugging Tips

1. **Enable Development Mode**

    ```tsx
    <DotCMSLayoutBody
        page={pageAsset}
        components={COMPONENTS_MAP}
        mode="development"
    />
    ```

    This will:

    - Show detailed error messages
    - Highlight unmapped components

2. **Check Browser Console**

    - Check for errors in the browser console
    - Check for errors in the browser network tab

3. **Network Monitoring**
    - Use browser dev tools to monitor API calls
    - Check for 401/403 errors (auth issues)
    - Verify asset loading paths

## Still Having Issues?

If you're still experiencing problems after trying these solutions:

1. Search existing [GitHub issues](https://github.com/dotCMS/core/issues)
2. Ask questions on the [community forum](https://community.dotcms.com/) to engage with other users.
3. Create a new issue with:
    - Detailed reproduction steps
    - Environment information
    - Error messages
    - Code samples

## Related docs

- [`@dotcms/react` overview](../README.md)
- [Configuration](configuration.md)
- [Page Rendering](page-rendering.md)
- [Content Components](content-components.md)
- [AI Search](ai-search.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
