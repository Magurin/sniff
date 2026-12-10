import { Hono, type Context } from "hono";
import { analystEnabled, VERSION, type Env } from "./env";
import { ApiError, errorBody, errorResponse } from "./lib/errors";
import { rateLimit } from "./lib/ratelimit";
import { flagRoutes } from "./routes/flags";
import { imgRoutes } from "./routes/img";
import { listRoutes } from "./routes/lists";
import { seekerRoutes } from "./routes/seeker";
import { swapRoutes } from "./routes/swap";
import { tokenRoutes } from "./routes/token";
import { forRequest, makeServices, type ServiceOverrides, type Services } from "./services";

export interface AppVars {
  services: Services;
}

type AppContext = Context<{ Bindings: Env; Variables: AppVars }>;

function waitUntilOf(c: AppContext): ((p: Promise<unknown>) => void) | undefined {
  try {
    const ctx = c.executionCtx;
    return (p) => ctx.waitUntil(p);
  } catch {
    // No ExecutionContext (app.request in tests): writes are awaited inline instead.
    return undefined;
  }
}

/** Errors for which a stale cached copy beats an error page (contract v1.2). */
function upstreamTrouble(err: unknown): boolean {
  return err instanceof ApiError && (err.code === "UPSTREAM" || err.code === "RATE_LIMITED");
}

export function createApp(overrides: ServiceOverrides = {}) {
  // One Services per env object: Workers reuse `env` across requests in an isolate, so the
  // in-memory cache layer and lazily created RPC client survive between requests.
  const perEnv = new WeakMap<object, Services>();
  const app = new Hono<{ Bindings: Env; Variables: AppVars }>();

  app.use("*", async (c, next) => {
    const env = (c.env ?? {}) as Env;
    let base = perEnv.get(env);
    if (!base) {
      base = makeServices(env, overrides);
      perEnv.set(env, base);
    }
    const waitUntil = waitUntilOf(c);
    const s = forRequest(base, waitUntil);
    c.set("services", s);
    await next();

    // Stale-on-error for GET responses (contract v1.2): when the route failed on CoinGecko or another
    // upstream and the response it would have cached is at most STALE_SEC past its TTL, serve that
    // copy with `"stale": true`. The route's response key is, by convention, the first edge-cached key
    // it looked up and missed (see RequestScope.firstMiss). Our own RATE_LIMITED throws before any lookup.
    const key = s.scope?.firstMiss;
    if (c.req.method === "GET" && key && upstreamTrouble(c.error)) {
      const stale = await s.cache.getStale<unknown>(key);
      if (stale && typeof stale === "object" && !Array.isArray(stale)) {
        console.warn("serving stale", key, (c.error as ApiError).message);
        c.res = undefined;
        c.res = c.json({ ...(stale as Record<string, unknown>), stale: true }, 200);
      }
    }

    // CoinGecko daily budget: share this isolate's count now and then (two Cache API calls).
    const budget = base.cg.budget;
    if (budget?.shouldSync() && s.scope && s.scope.used <= s.scope.limit - 2) {
      s.scope.used += 2;
      const p = budget.sync(base.edge);
      if (waitUntil) waitUntil(p);
      else await p;
    }
  });

  app.use("/v1/*", rateLimit());
  app.use("/img", rateLimit());
  app.route("/img", imgRoutes);

  app.get("/v1/health", (c) => c.json({ ok: true, version: VERSION, analyst: analystEnabled(c.env ?? {}) }));
  app.route("/v1/token", tokenRoutes);
  app.route("/v1", flagRoutes);
  app.route("/v1/swap", swapRoutes);
  app.route("/v1", listRoutes);
  app.route("/v1/seeker", seekerRoutes);

  app.notFound((c) => c.json(errorBody("NOT_FOUND", "No such endpoint."), 404));
  app.onError((err, c) => {
    if (err instanceof ApiError) return errorResponse(c, err);
    console.error("unhandled", err);
    return c.json(errorBody("UPSTREAM", "Internal error."), 502);
  });
  return app;
}
