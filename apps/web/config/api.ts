const configuredUrl = process.env.NEXT_PUBLIC_API_URL || "http://localhost:8080";
const parsedUrl = new URL(configuredUrl);
if (!['http:', 'https:'].includes(parsedUrl.protocol) || parsedUrl.username || parsedUrl.password || parsedUrl.search || parsedUrl.hash) {
  throw new Error("Configure a valid public Gateway URL.");
}

const timeout = Number(process.env.NEXT_PUBLIC_API_TIMEOUT_MS || 15000);
if (!Number.isFinite(timeout) || timeout < 1000 || timeout > 60000) throw new Error("Configure a valid API timeout.");

export const apiConfig = {
  baseUrl: configuredUrl.replace(/\/$/, ""),
  timeout,
  oauth: {
    google: process.env.NEXT_PUBLIC_GOOGLE_OAUTH_ENABLED === "true",
    github: process.env.NEXT_PUBLIC_GITHUB_OAUTH_ENABLED === "true",
  },
} as const;
