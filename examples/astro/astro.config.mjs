import { config } from "dotenv";
import { defineConfig } from "astro/config";
import react from "@astrojs/react";
import vercel from "@astrojs/vercel";
import tailwindcss from "@tailwindcss/vite";

// Astro loads env files into `import.meta.env`, but Node.js reads this setting
// from `process.env`. Only this one is copied, so Astro can still pick up edits
// to the others while the dev server is running.
const { parsed: env } = config({
  path: [".env.local", ".env"],
  processEnv: {},
});

if (env?.NODE_TLS_REJECT_UNAUTHORIZED) {
  process.env.NODE_TLS_REJECT_UNAUTHORIZED ??= env.NODE_TLS_REJECT_UNAUTHORIZED;
}

export default defineConfig({
  integrations: [react()],
  output: "server",
  adapter: vercel(),
  vite: {
    plugins: [tailwindcss()],
  },
});
