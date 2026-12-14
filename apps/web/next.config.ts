import type { NextConfig } from "next";
import { accountSettingsLinks, mergedAccountSections } from "./features/account/routes";

const nextConfig: NextConfig = {
  async redirects() {
    const workspace = "/workspace/:organizationSlug/settings";
    return accountSettingsLinks.flatMap(({ section, href }) =>
      Object.entries(mergedAccountSections).filter(([, target]) => target === section)
        .flatMap(([previous]) => [
          { source: `/account/${previous}`, destination: href, permanent: false },
          { source: `${workspace}/${previous}`, destination: `${workspace}/${section}`, permanent: false },
        ]),
    );
  },
  /* config options here */
  experimental: {
    agentFeedback: true,
    // Next.js 16.5.1 Turbopack can omit the internal Instant Insights boundary
    // from the client manifest. Keep validation opt-in until that is resolved.
    instantInsights: { validationLevel: "manual-warning" },
  },
  cacheComponents: true,
  partialPrefetching: true,
  turbopack: {
    rules: {
      "*.css": {
        loaders: ["@tailwindcss/turbopack"],
        as: "*.css",
      },
    },
  },
};

export default nextConfig;
