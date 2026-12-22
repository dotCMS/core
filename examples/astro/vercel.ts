import type { VercelConfig } from "@vercel/config/v1";

const dotCMSHost = process.env.PUBLIC_DOTCMS_HOST;

if (!dotCMSHost) {
  throw new Error(
    "PUBLIC_DOTCMS_HOST is required: add it to the environment variables of your Vercel project.",
  );
}

export const config: VercelConfig = {
  rewrites: [
    {
      // Serve dotCMS assets (images, videos, etc.) from the configured instance.
      source: "/dA/:path*",
      destination: `${new URL(dotCMSHost).origin}/dA/:path*`,
    },
  ],
};
