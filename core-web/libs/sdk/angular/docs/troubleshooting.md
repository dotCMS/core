# Angular SDK: Troubleshooting

Solutions to common problems with `@dotcms/angular`, and how to get more help.

## Common Issues & Solutions

### Build Errors

1. **`Unsupported change detection strategy`**: `ng build` or `ng serve` fails with this error, pointing at `node_modules/@dotcms/angular/fesm2022/dotcms-angular.mjs`
    - **Cause**: your app is on an Angular older than 21.2. `@dotcms/angular` 26.8.7-1 and later use `ChangeDetectionStrategy.Eager`, which Angular 21.1 and older can't read, even though releases up to 26.9.23-1 declared support for Angular 17 and up.
    - **Solutions**:
        - On Angular 21.0 or 21.1: update your app to Angular 21.2 or newer, a minor update within Angular 21.
        - On Angular 20 or older: upgrade your app to Angular 21.2 or newer. No current release supports older versions.

### Universal Visual Editor (UVE)

1. **UVE Not Loading**: Page loads but UVE controls are not visible
    - **Possible Causes**:
        - Incorrect UVE configuration
        - Missing API token permissions
        - Missing the `DotCMSEditablePageService` call to enable UVE.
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
        - Verify proxy settings in `angular.json`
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
        - Check all imports are from `@dotcms/angular`
        - Verify all peer dependencies are installed
        - Update to latest compatible versions

## Debugging Tips

1. **Enable Development Mode**

    ```typescript
    <dotcms-layout-body
        [page]="pageAsset()"
        [components]="components()"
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

- [`@dotcms/angular` overview](../README.md)
- [Configuration](configuration.md)
- [Page Rendering](page-rendering.md)
- [Content Components](content-components.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
