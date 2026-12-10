import { Hono } from "hono";
import { analystEnabled, VERSION, type Env } from "./env";
import { ApiError, errorBody, errorResponse } from "./lib/errors";
import { rateLimit } from "./lib/ratelimit";
import { flagRoutes } from "./routes/flags";
import { imgRoutes } from "./routes/img";
import { listRoutes } from "./routes/lists";
import { swapRoutes } from "./routes/swap";
import { tokenRoutes } from "./routes/token";
import { makeServices, type ServiceOverrides, type Services } from "./services";

export interface AppVars {
  services: Services;
}

export function createApp(overrides: ServiceOverrides = {}) {
  // One Services per env object: Workers reuse `env` across requests in an isolate, so the
  // in-memory cache layer and lazily created RPC client survive between requests.
  const perEnv = new WeakMap<object, Services>();
  const app = new Hono<{ Bindings: Env; Variables: AppVars }>();

  app.use("*", async (c, next) => {
    const env = (c.env ?? {}) as Env;
    let s = perEnv.get(env);
    if (!s) {
      s = makeServices(env, overrides);
      perEnv.set(env, s);
    }
    c.set("services", s);
    await next();
  });

  app.use("/v1/*", rateLimit());
  app.route("/img", imgRoutes);

  app.get("/v1/health", (c) => c.json({ ok: true, version: VERSION, analyst: analystEnabled(c.env ?? {}) }));
  app.route("/v1/token", tokenRoutes);
  app.route("/v1", flagRoutes);
  app.route("/v1/swap", swapRoutes);
  app.route("/v1", listRoutes);

  app.notFound((c) => c.json(errorBody("NOT_FOUND", "No such endpoint."), 404));
  app.onError((err, c) => {
    if (err instanceof ApiError) return errorResponse(c, err);
    console.error("unhandled", err);
    return c.json(errorBody("UPSTREAM", "Internal error."), 502);
  });
  return app;
}
