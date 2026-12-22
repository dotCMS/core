import type { APIRoute } from "astro";

/**
 * Redirects dotCMS assets (images, videos, etc.) to the configured instance, so
 * components and rich text can use the relative `/dA/` paths dotCMS returns.
 * Learn more: https://dev.dotcms.com/docs/image-resizing-and-processing#simpleShortyResize
 */
export const GET: APIRoute = ({ url, redirect }) => {
  const asset = new URL(
    `${url.pathname}${url.search}`,
    import.meta.env.PUBLIC_DOTCMS_HOST,
  );

  return redirect(asset.href, 302);
};
