import { Hono } from "hono";
import type { Env } from "../env";
import { errorBody } from "../lib/errors";

/**
 * GET /img?u=<https url> — token logo proxy.
 *
 * CoinGecko's image CDN is unreachable from some networks while our Worker is not, so the app
 * loads logos through here. Only CoinGecko / GeckoTerminal image hosts are allowed, only images
 * are passed through, and responses are cached at the edge for a day. Mounted outside `/v1` so
 * logo loads do not spend the per-IP API rate limit.
 */
export const IMG_HOSTS = new Set([
  "coin-images.coingecko.com",
  "assets.coingecko.com",
  "assets.geckoterminal.com",
]);

const MAX_BYTES = 2 * 1024 * 1024;
const TTL_SEC = 86_400;

export function allowedImageUrl(raw: string | undefined): URL | null {
  if (!raw || raw.length > 512) return null;
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    return null;
  }
  if (url.protocol !== "https:" || url.username || url.password || url.port) return null;
  return IMG_HOSTS.has(url.hostname) ? url : null;
}

export const imgRoutes = new Hono<{ Bindings: Env }>();

imgRoutes.get("/", async (c) => {
  const url = allowedImageUrl(c.req.query("u"));
  if (!url) return c.json(errorBody("BAD_REQUEST", "u must be a CoinGecko image URL."), 400);

  let upstream: Response;
  try {
    upstream = await fetch(url.toString(), {
      headers: { accept: "image/*" },
      // Workers edge cache; ignored by other runtimes.
      cf: { cacheTtl: TTL_SEC, cacheEverything: true },
    } as RequestInit);
  } catch {
    return c.json(errorBody("UPSTREAM", "Image host did not respond."), 502);
  }
  const type = upstream.headers.get("content-type") ?? "";
  const length = Number(upstream.headers.get("content-length") ?? "0");
  if (!upstream.ok || !type.startsWith("image/") || length > MAX_BYTES) {
    return c.json(errorBody("NOT_FOUND", "No image at this URL."), 404);
  }
  return new Response(upstream.body, {
    status: 200,
    headers: {
      "content-type": type,
      "cache-control": `public, max-age=${TTL_SEC}`,
      "x-content-type-options": "nosniff",
    },
  });
});
