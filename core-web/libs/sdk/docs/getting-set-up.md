# Getting Set Up with the dotCMS SDKs

Before you use any of the dotCMS JavaScript SDKs, you need a dotCMS environment to connect to and an API key. To edit pages visually in the Universal Visual Editor, you also need its app configured for your front end. This page covers all three, and explains which SDK version to use with your dotCMS instance.

## Get a dotCMS Environment

### Which SDK Version Should I Use?

dotCMS SDKs are published in lockstep with dotCMS itself: every `@dotcms/*` package ships
at the **exact same version number** as the dotCMS release it was built for (e.g. dotCMS
`26.07.14-01` → `@dotcms/client@26.7.14-1`, `@dotcms/react@26.7.14-1`, and so on).

**Simple rule of thumb: use the SDK version that matches your dotCMS instance's version.**

You don't have to upgrade the SDK every time dotCMS releases a new version (or vice versa).
Most releases don't change anything the SDKs rely on, so an older SDK usually keeps working
fine against a newer dotCMS instance. Occasionally, though, a release does include a real
breaking change — and if your SDK is older than that point, it will stop working correctly.

To help with this, your dotCMS instance advertises the oldest SDK version it still supports,
and the SDK checks itself against it automatically. Once dotCMS declares a minimum, an SDK
that's too old logs a console error telling you to upgrade. The check doesn't run in every
setup, though, so no message doesn't guarantee compatibility — see
[How the Version Check Works](#how-the-version-check-works) for the details.

**Recommendation:** pin your SDKs to the same version as your dotCMS instance, and only bump
them when you upgrade dotCMS — or when the console tells you to.

> **On an LTS release?** LTS releases don't currently get their own matching SDK version.
> Until that's addressed, use the SDK version published for the closest regular release at
> or before your LTS version.
>
> Want more background on how dotCMS releases and support windows work? See
> [Release & Support Lifecycle](https://dev.dotcms.com/docs/release-support-lifecycle).

### How the Version Check Works

dotCMS adds two headers to REST and GraphQL responses for requests that carry valid credentials (a logged-in session or a valid auth token). The SDK sends its configured auth token on every request, so as long as that token is valid, SDK requests receive them. Requests without valid credentials — including ones with an expired or revoked token — get neither header by default.

| Header             | Meaning                                                                 |
| ------------------- | ------------------------------------------------------------------------ |
| `X-DotCMS-Version`  | The exact version of the dotCMS instance that served the response       |
| `X-DotCMS-Min-SDK`  | The oldest `@dotcms/*` SDK version this dotCMS instance still supports  |

Both headers use the same `YY.MM.DD-N` naming convention as dotCMS releases, where `-N` counts builds made on the same day (so `26.10.28-02` is the second build from October 28, 2026). The `@dotcms/*` packages use the same scheme, except that npm drops leading zeros: dotCMS `26.11.02-01` is published as `@dotcms/client@26.11.2-1`.

`X-DotCMS-Min-SDK` can also be `0.0.0`, which means the dotCMS instance hasn't declared a minimum SDK version yet. In that case no SDK version counts as too old, so the upgrade error below can't appear.

`@dotcms/client`'s built-in HTTP client (`FetchHttpClient`) reads these headers off responses it already gets — no extra network calls — and compares them, as numeric version segments (e.g. `26.10.5-1` is treated as newer than `26.7.21-1`, never as a string comparison), against the SDK's own version. It makes two separate comparisons:

- If the SDK's own version is **older** than `X-DotCMS-Min-SDK`, it logs one `console.error`:
    ```
    [dotCMS SDK] SDK <your-version> is not supported by dotCMS <server-version> (minimum required: <min-sdk-version>). Upgrade required: <docs link>
    ```
- If the SDK's own version is **newer** than `X-DotCMS-Version`, it logs one `console.warn`. This usually means your SDK was built against a newer dotCMS environment (e.g. local dev) than the one it's currently talking to, and it may be calling APIs that instance doesn't have yet.

Each message is logged at most once per page load in the browser, or once per server process in Node.js/SSR — not on every request.

The check never changes request or response behavior, and in several cases it logs nothing:

- **Either header is missing** (for example, an older dotCMS instance that doesn't send them yet, or a request without valid credentials): neither comparison runs.
- **A header's version can't be parsed**: only the comparison that uses it is skipped. For example, an LTS server version such as `26.7.14_lts_v1` skips the "newer" warning, but a parseable `X-DotCMS-Min-SDK` can still trigger the upgrade error.
- **The SDK itself is a prerelease build** published under the `next` tag (e.g. `26.11.17-1-next.3119`): its own version can't be parsed, so neither comparison runs.
- **You replaced the built-in HTTP client**: the check runs only inside `FetchHttpClient`, so a custom `httpClient` skips it entirely (see [HTTP Client Configuration](../client/README.md#http-client-configuration)).

> [!TIP]
> **Troubleshooting:** if you run into any issue with the SDKs, check your logs for `[dotCMS SDK]` messages — the browser console for client-side code, your server logs for Node.js/SSR. Because each message is logged only once, look back to the start of the page load or server process, not just the most recent requests. **No message doesn't confirm compatibility**: for any of the reasons above, the check may not have run. If there's no message, compare your installed `@dotcms/*` version against your dotCMS version directly.

`@dotcms/react`, `@dotcms/angular` and `@dotcms/vue` make their requests through `@dotcms/client`, so they get this check automatically as long as you keep its default `FetchHttpClient`. If you supply your own transport — for example, an Angular `HttpClient`-based adapter passed to the provider's `httpClient` option — the check doesn't run.

> [!NOTE]
> If you're self-hosting and have customized [CORS headers](https://dev.dotcms.com/docs/cors-header-configuration), make sure browser-side SDK requests can still see `X-DotCMS-Version` and `X-DotCMS-Min-SDK` — otherwise the version check silently stops seeing them. The global default (`Access-Control-Expose-Headers: *`) exposes both, so most instances need no changes.
>
> These cases assume your cross-origin requests already succeed. If they're blocked outright — for example, because the `Authorization` header isn't allowed, or because a credentialed request gets `Access-Control-Allow-Origin: *` — fix that first; see [CORS header configuration](https://dev.dotcms.com/docs/cors-header-configuration). Then watch for these cases:
>
> - **A custom mapping for a REST resource** replaces the global defaults entirely rather than merging with them. Even if you only meant to change the allowed origin, add both headers to that mapping's `Access-Control-Expose-Headers` (or keep it at `*`).
> - **A custom `graphql` mapping** is merged with the defaults, so only an explicit `Access-Control-Expose-Headers` override needs both headers. Note that GraphQL responses served from the GraphQL cache send their own fixed wildcard CORS headers, so `api.cors.graphql.*` overrides don't apply to those responses.
> - **`credentials: 'include'`** in your `requestOptions`: browsers don't honor `Access-Control-Expose-Headers: *` for credentialed requests, so list both headers explicitly. (`client.page.get()` forwards only the `headers` from `requestOptions`, so this setting doesn't affect page requests.)

### Environment Setup

**For Production Use:**

-   ☁️ [Cloud hosting options](https://www.dotcms.com/pricing) - managed solutions with SLA
-   🛠️ [Self-hosted options](https://dev.dotcms.com/docs/current-releases) - deploy on your infrastructure

**For Testing & Development:**

-   🧑🏻‍💻 [dotCMS demo site](https://demo.dotcms.com/dotAdmin/#/public/login) - perfect for trying out the SDK
-   📘 [Learn how to use the demo site](https://dev.dotcms.com/docs/demo-site)
-   📝 Read-only access, ideal for building proof-of-concepts

**For Local Development:**

-   🐳 [Docker setup guide](https://github.com/dotCMS/core/tree/main/docker/docker-compose-examples/single-node-demo-site)
-   💻 [Local installation guide](https://dev.dotcms.com/getting-started/setup/run-locally)

## Configure The Universal Visual Editor App

For a step-by-step guide on setting up the Universal Visual Editor, check out our [easy-to-follow instructions](https://dev.dotcms.com/docs/uve-headless-config) and get started in no time!

## Create a dotCMS API Key

> [!TIP]
> Make sure your API Token has read-only permissions for Pages, Folders, Assets, and Content. Using a key with minimal permissions follows security best practices.

This integration requires an API Key with read-only permissions for security best practices:

1. Go to the **dotCMS admin panel**.
2. Click on **System** > **Users**.
3. Select the user you want to create the API Key for.
4. Go to **API Access Key** and generate a new key.

For detailed instructions, please refer to the [dotCMS API Documentation - Read-only token](https://dev.dotcms.com/docs/rest-api-authentication#ReadOnlyToken).

## Related docs

- [`@dotcms/client`](../client/README.md)
- [`@dotcms/react`](../react/README.md)
- [`@dotcms/angular`](../angular/README.md)
- [`@dotcms/vue`](../vue/README.md)
- [`@dotcms/uve`](../uve/README.md)
