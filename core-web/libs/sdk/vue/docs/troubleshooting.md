# Vue SDK: Troubleshooting

Solutions to common problems with `@dotcms/vue`, and how to get more help.

## Common Issues & Solutions

### Universal Visual Editor (UVE)

1. **UVE not loading**: the page renders but the editor tools/overlays don't appear.
    - **Possible causes**: incorrect UVE app configuration; missing `useEditableDotCMSPage`; the app is not running inside the UVE iframe.
    - **Solutions**: verify the UVE app URL matches your Vue dev server; ensure the page tree is wrapped with `useEditableDotCMSPage`; confirm `data-dot-object="contentlet"` attributes are present on rendered contentlets (they appear in UVE edit mode, or outside the editor with `mode="development"`).

2. **`DataCloneError: could not be cloned`** when loading in the editor.
    - **Cause**: a Vue reactive Proxy was sent to the editor via `postMessage`.
    - **Solutions**: store the page response in a `shallowRef`, not a deep `ref`; use [`toPlain`](content-components.md#toplain) before calling UVE editor actions with reactive data.

3. **Content edits don't update the page live.**
    - **Cause**: usually a duplicate Vue instance — if `vue` is bundled into a consumer copy, the SDK's reactivity is a different instance from your app's. Ensure a single `vue` is installed.

### Missing Content

1. **Components not rendering**: empty spaces where content should appear.
    - **Solutions**: check the `components` map registration; verify content type variable names match exactly (case-sensitive); use `mode="development"` to show placeholders for unmapped content types.

2. **Prop validation warnings** (e.g. *Invalid prop: type check failed for prop "modDate"*).
    - **Cause**: a content-type component declares props by extending the full contentlet type; dotCMS ships some system fields with types that differ from the defs.
    - **Solution**: declare only the specific fields your component reads.

### Development Setup

1. **`npm install` fails**: clear the npm cache (`npm cache clean --force`), delete `node_modules`, and reinstall; verify your Node.js version.

2. **Runtime errors about missing imports**: check that all SDK imports come from `@dotcms/vue`, and that peer dependencies (`vue`, `@dotcms/client`, `@dotcms/uve`, `@dotcms/types`) are installed.

## Debugging Tips

1. **Enable development mode**

    ```vue
    <DotCMSLayoutBody :page="pageAsset" :components="components" mode="development" />
    ```

    This shows detailed messages, renders fallbacks for unmapped components, and highlights empty containers.

2. **Check the browser console and network tab** for errors, and watch for 401/403 (auth) responses.

3. **Inspect the DOM** inside the UVE iframe — contentlets should carry `data-dot-object="contentlet"` and containers `data-dot-object="container"` in edit mode.

## Still Having Issues?

If you're still experiencing problems after trying these solutions:

1. Search existing [GitHub issues](https://github.com/dotCMS/core/issues)
2. Ask questions on the [community forum](https://community.dotcms.com/)
3. Create a new issue with detailed reproduction steps, environment information, error messages, and code samples

## Related docs

- [`@dotcms/vue` overview](../README.md)
- [Configuration](configuration.md)
- [Page Rendering](page-rendering.md)
- [Content Components](content-components.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
