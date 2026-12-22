import { cloudflarePool, cloudflareTest } from "@cloudflare/vitest-plugin";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [cloudflareTest({ wrangler: { configPath: "./wrangler.jsonc" } })],
  test: {
    pool: cloudflarePool({ wrangler: { configPath: "./wrangler.jsonc" } })
  }
});
