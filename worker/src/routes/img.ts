import { Hono } from "hono";
import type { Env } from "../env";
import { errorBody } from "../lib/errors";

/**
 * GET /img?u=<https url> — token logo proxy.
 *
 * CoinGecko's image CDN is unreachable from some networks while our Worker is not, so the app
 * loads logos through here. Only CoinGecko / GeckoTerminal image hosts, only raster images
 * (png, jpeg, webp, gif: no SVG, which can carry script), no redirects, at most 2 MB counted while
 * streaming, cached at the edge for a day. Mounted outside `/v1` with its own rate-limit bucket.
 */
export const IMG_HOSTS = new Set([
  "coin-images.coingecko.com",
  "assets.coingecko.com",
  "assets.geckoterminal.com",
]);

export const IMG_TYPES = new Set(["image/png", "image/jpeg", "image/webp", "image/gif"]);

const MAX_BYTES = 2 * 1024 * 1024;
const TTL_SEC = 86_400;

/**
 * The URL to fetch, normalised (it doubles as the edge cache key): https on an allowed host, no
 * credentials, port or fragment, a sane path, and query parameters sorted (CoinGecko uses a bare
 * `?1704266489` version stamp).
 */
export function allowedImageUrl(raw: string | undefined): URL | null {
  if (!raw || raw.length > 512) return null;
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    return null;
  }
  if (url.protocol !== "https:" || url.username || url.password || url.port) return null;
  if (!IMG_HOSTS.has(url.hostname)) return null;
  if (!/^\/[A-Za-z0-9._~\/%-]*$/.test(url.pathname) || url.pathname.includes("..")) return null;
  url.hash = "";
  // Sort raw `a=b` segments (URLSearchParams would rewrite a bare `?123` as `?123=`).
  const parts = url.search.slice(1).split("&").filter(Boolean).sort();
  url.search = parts.length ? `?${parts.join("&")}` : "";
  return url;
}

function notAnImage() {
  return Response.json(errorBody("NOT_FOUND", "No image at this URL."), { status: 404 });
}

/** Passes bytes through, failing the stream past `max` bytes (content-length can be absent or wrong). */
function capped(body: ReadableStream<Uint8Array>, max: number): ReadableStream<Uint8Array> {
  let n = 0;
  return body.pipeThrough(
    new TransformStream<Uint8Array, Uint8Array>({
      transform(chunk, ctl) {
        n += chunk.byteLength;
        if (n > max) ctl.error(new Error("image too large"));
        else ctl.enqueue(chunk);
      },
    }),
  );
}

export const imgRoutes = new Hono<{ Bindings: Env }>();

imgRoutes.get("/", async (c) => {
  const url = allowedImageUrl(c.req.query("u"));
  if (!url) return c.json(errorBody("BAD_REQUEST", "u must be a CoinGecko image URL."), 400);
  const key = url.toString();

  let upstream: Response;
  try {
    upstream = await fetch(key, {
      headers: { accept: "image/png,image/jpeg,image/webp,image/gif" },
      redirect: "manual",
      // Workers edge cache; ignored by other runtimes.
      cf: { cacheTtl: TTL_SEC, cacheEverything: true, cacheKey: key },
    } as RequestInit);
  } catch {
    return c.json(errorBody("UPSTREAM", "Image host did not respond."), 502);
  }
  const type = (upstream.headers.get("content-type") ?? "").split(";")[0]!.trim().toLowerCase();
  const length = Number(upstream.headers.get("content-length") ?? "0");
  // Redirects (3xx, or "opaqueredirect") are not followed: a redirect could lead off the allowed hosts.
  if (upstream.status !== 200 || !IMG_TYPES.has(type) || !(length <= MAX_BYTES) || !upstream.body) {
    await upstream.body?.cancel().catch(() => undefined);
    return notAnImage();
  }
  return new Response(capped(upstream.body, MAX_BYTES), {
    status: 200,
    headers: {
      "content-type": type,
      "cache-control": `public, max-age=${TTL_SEC}`,
      "x-content-type-options": "nosniff",
      "content-security-policy": "default-src 'none'; sandbox",
    },
  });
});
