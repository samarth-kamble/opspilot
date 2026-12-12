import axios from "axios";
import { apiConfig } from "@/config/api";
import { toApiError } from "./errors";

export function createGatewayClient() {
  const client = axios.create({ baseURL: apiConfig.baseUrl, timeout: apiConfig.timeout, withCredentials: true,
    headers: { 'Content-Type': 'application/json' } });
  client.interceptors.request.use((config) => {
    // Only relative API paths may carry credentials; forbid per-request upstream overrides.
    if (config.baseURL !== apiConfig.baseUrl || !config.url?.startsWith('/api/') || config.url.startsWith('//') || config.url.includes('\\')) {
      throw new Error("Invalid API destination.");
    }
    config.headers.set('X-Correlation-ID', config.headers.get('X-Correlation-ID') || crypto.randomUUID());
    return config;
  });
  return client;
}

// Cookie/public operations never pass through the protected refresh interceptor.
export const publicApi = createGatewayClient();
publicApi.interceptors.response.use((response) => response, (error) => Promise.reject(toApiError(error)));
export const cookieHeaders = { 'X-OpsPilot-CSRF': '1' };
