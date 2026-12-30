# Angular SDK: Configuration

Advanced configuration for `@dotcms/angular` projects. For installation and the basic client setup, see the [overview](../README.md).

## Custom HTTP Client Configuration

For advanced use cases, you can provide a custom HTTP client implementation that leverages Angular's `HttpClient`:

```ts
import { ApplicationConfig } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpHeaders, provideHttpClient } from '@angular/common/http';
import { provideDotCMSClient } from '@dotcms/angular';
import { BaseHttpClient, DotRequestOptions } from '@dotcms/types';
import { firstValueFrom } from 'rxjs';
import { environment } from './environments/environment';

// Custom HTTP client using Angular's HttpClient
class AngularHttpClient extends BaseHttpClient {
  constructor(private http: HttpClient) {
    super();
  }

  // Forward the method, body, headers (including Authorization) and credentials mode that the SDK
  // passes in `options`, and throw DotHttpError on failure, as the BaseHttpClient contract requires.
  async request<T>(url: string, options: DotRequestOptions = {}): Promise<T> {
    try {
      return await firstValueFrom(
        this.http.request<T>(options.method ?? 'GET', url, {
          body: options.body,
          headers: new HttpHeaders(options.headers as Record<string, string>),
          withCredentials: options.credentials === 'include'
        })
      );
    } catch (error) {
      if (error instanceof HttpErrorResponse) {
        throw error.status === 0
          ? this.createNetworkError(error)
          : this.createHttpError(error.status, error.statusText, undefined, error.error);
      }
      throw this.createNetworkError(error instanceof Error ? error : new Error(String(error)));
    }
  }
}

// Configure with custom HTTP client
export const appConfig: ApplicationConfig = {
  providers: [
    provideHttpClient(), // Ensure Angular's HttpClient is available
    provideDotCMSClient({
      dotcmsUrl: environment.dotcmsUrl,
      authToken: environment.authToken,
      siteId: environment.siteId,
      httpClient: (http: HttpClient) => new AngularHttpClient(http)
    })
  ]
};
```

## Proxy Configuration for Static Assets

Configure a proxy to leverage the powerful dotCMS image API, allowing you to resize and serve optimized images efficiently. This enhances application performance and improves user experience, making it a strategic enhancement for your project.

### 1. Create a Proxy Configuration

Create a `proxy.conf.json` file in your project:

```json
// proxy.conf.json
{
    "/dA": {
        "target": "http://localhost:8080", // Your dotCMS instance URL
        "secure": false, // Set to true if using HTTPS
        "changeOrigin": true // Required for hosting scenarios
    }
}
```

### 2. Update Angular Configuration

Add the proxy configuration to your `angular.json`:

```json
// angular.json
{
    "projects": {
        "my-app": {
            "architect": {
                "serve": {
                    "builder": "@angular/build:dev-server",
                    "options": {
                        "proxyConfig": "src/proxy.conf.json"
                    }
                }
            }
        }
    }
}
```

### 3. Usage in Components

Once configured, image URLs in your components will automatically be proxied to your dotCMS instance:

>📚 Learn more about [Image Resizing and Processing in dotCMS with Angular](https://www.dotcms.com/blog/image-resizing-and-processing-in-dotcms-with-angular-and-nextjs).

```typescript
// /components/my-dotcms-image.component.ts
@Component({
    template: `
        <img [src]="'/dA/' + contentlet.inode" alt="Asset from dotCMS" />
    `
})
class MyDotCMSImageComponent {
    @Input() contentlet: DotCMSBasicContentlet;
}
```

## Using dotCMS Images with Angular's `NgOptimizedImage` Directive (Recommended)

To optimize images served from dotCMS in your Angular app, we recommend using the built-in `NgOptimizedImage` directive. This integration supports automatic image preloading, lazy loading, and improved performance.

We provide a helper function `provideDotCMSImageLoader()` to configure image loading with your dotCMS instance.

### Setup

Add the image loader to your `app.config.ts`:

```ts
// src/app/app.config.ts
import { ApplicationConfig } from '@angular/core';
import { provideDotCMSClient, provideDotCMSImageLoader } from '@dotcms/angular';
import { environment } from './environments/environment';

export const appConfig: ApplicationConfig = {
  providers: [
    provideDotCMSClient({
      dotcmsUrl: environment.dotcmsUrl,
      authToken: environment.authToken,
      siteId: environment.siteId
    }),
    provideDotCMSImageLoader(environment.dotcmsUrl)
  ]
};
```

### Usage

Once configured, you can use the `NgOptimizedImage` directive to render dotCMS images:

```ts
// src/components/my-dotcms-image.component.ts
@Component({
  selector: 'my-dotcms-image',
  imports: [NgOptimizedImage], // from '@angular/common'
  template: `
    <img [ngSrc]="imagePath" alt="Asset from dotCMS" width="400" height="300" />
  `,
  standalone: true
})
export class MyDotCMSImageComponent {
  @Input() contentlet!: DotCMSBasicContentlet;

  get imagePath() {
    return this.contentlet.image.versionPath;
  }
}
```

### Custom Quality Control

You can control the image quality using the `loaderParams` attribute. This is particularly useful for optimizing performance or achieving specific visual requirements:

```ts
// src/components/optimized-image.component.ts
@Component({
  selector: 'optimized-image',
  imports: [NgOptimizedImage], // from '@angular/common'
  template: `
    <!-- High quality for hero images -->
    <img
      [ngSrc]="heroImagePath"
      alt="Hero image"
      width="1200"
      height="600"
      [loaderParams]="{ quality: 85 }" />

    <!-- Lower quality for thumbnails -->
    <img
      [ngSrc]="thumbnailPath"
      alt="Thumbnail"
      width="200"
      height="150"
      [loaderParams]="{ quality: 30 }" />

    <!-- Custom language and quality -->
    <img
      [ngSrc]="imagePath"
      alt="Localized image"
      width="400"
      height="300"
      [loaderParams]="{ quality: 60, languageId: '2' }" />
  `,
  standalone: true
})
export class OptimizedImageComponent {
  @Input() heroImagePath!: string;
  @Input() thumbnailPath!: string;
  @Input() imagePath!: string;
}
```

**Quality Parameter Details:**
- **Range**: 1-100 (where 100 is highest quality)
- **Default**: 50 (balanced performance and quality)
- **Usage**: Pass via `loaderParams` object: `{ quality: 75 }`
- **Performance**: Lower values = smaller file sizes = faster loading

The image loader automatically handles:
- **Automatic resizing** based on the requested image width
- **Quality optimization** with a default quality of 50 for better performance
- **Language-specific images** via `loaderParams.languageId` (defaults to `1`)
- **Images not hosted in dotCMS** via `loaderParams.isOutsideSRC: true`, which uses `ngSrc` unchanged
- **Responsive images** that adapt to different screen sizes
- **Custom quality control** via the `loaderParams` attribute

> 📚 Learn more about [`NgOptimizedImage`](https://angular.dev/guide/image-optimization)

## Related docs

- [`@dotcms/angular` overview](../README.md)
- [Page Rendering](page-rendering.md)
- [Content Components](content-components.md)
- [Troubleshooting](troubleshooting.md)
- [Getting Set Up with the dotCMS SDKs](https://github.com/dotCMS/core/blob/main/core-web/libs/sdk/docs/getting-set-up.md)
