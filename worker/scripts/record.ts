// Records raw CoinGecko responses as test fixtures (worker/test/fixtures/cg/<label>/<name>.json).
//
//   pnpm tsx scripts/record.ts <label> <mint> [fast|full]        token + info (+ full-depth endpoints)
//   pnpm tsx scripts/record.ts --get <path> <outfile>              one onchain path (e.g. /networks/solana/trending_pools)
//   pnpm tsx scripts/record.ts --main <path> <outfile>             one main-API path (e.g. /coins/msol)
//
// Needs COINGECKO_API_KEY (Pro/Analyst) in .dev.vars. Every request is one API credit; the count is printed.
// Non-2xx answers are saved as <name>.<status>.json, as the test fake expects.
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";

const ROOT = join(import.meta.dirname, "..");
const FIXTURES = join(ROOT, "test", "fixtures", "cg");
const ONCHAIN = "https://pro-api.coingecko.com/api/v3/onchain";
const MAIN = "https://pro-api.coingecko.com/api/v3";
const NET = "/networks/solana";

function key(): string {
  const file = join(ROOT, ".dev.vars");
  const line = existsSync(file) ? readFileSync(file, "utf8").split(/\r?\n/).find((l) => l.startsWith("COINGECKO_API_KEY=")) : undefined;
  const k = process.env.COINGECKO_API_KEY ?? line?.slice("COINGECKO_API_KEY=".length).trim().replace(/^"|"$/g, "");
  if (!k) throw new Error("COINGECKO_API_KEY is required (.dev.vars or environment)");
  return k;
}

let calls = 0;
async function get(url: string): Promise<{ status: number; body: string }> {
  calls++;
  const res = await fetch(url, { headers: { accept: "application/json", "x-cg-pro-api-key": key() } });
  return { status: res.status, body: await res.text() };
}

function save(file: string, r: { status: number; body: string }): void {
  const out = r.status === 200 ? file : file.replace(/\.json$/, `.${r.status}.json`);
  mkdirSync(dirname(out), { recursive: true });
  let body = r.body;
  try {
    body = JSON.stringify(JSON.parse(r.body), null, 2);
  } catch {
    /* keep raw */
  }
  writeFileSync(out, body + "\n");
  console.log(`${r.status} ${out}`);
}

async function recordToken(label: string, mint: string, depth: string): Promise<void> {
  const dir = join(FIXTURES, label);
  const token = await get(`${ONCHAIN}${NET}/tokens/${mint}?include=top_pools&include_composition=true`);
  save(join(dir, "token.json"), token);
  save(join(dir, "info.json"), await get(`${ONCHAIN}${NET}/tokens/${mint}/info`));
  if (depth !== "full" || token.status !== 200) return;
  const t = JSON.parse(token.body);
  const pools = (t.included ?? []).filter((p: { type: string }) => p.type === "pool");
  const main = pools.sort((a: any, b: any) => Number(b.attributes.reserve_in_usd) - Number(a.attributes.reserve_in_usd))[0];
  if (main) save(join(dir, "pool.json"), await get(`${ONCHAIN}${NET}/pools/${main.attributes.address}?include=base_token,quote_token,dex&include_volume_breakdown=true&include_composition=true`));
  save(join(dir, "top_holders.json"), await get(`${ONCHAIN}${NET}/tokens/${mint}/top_holders?holders=40&include_pnl_details=true`));
  save(join(dir, "holders_chart.json"), await get(`${ONCHAIN}${NET}/tokens/${mint}/holders_chart?days=7`));
  save(join(dir, "top_traders.json"), await get(`${ONCHAIN}${NET}/tokens/${mint}/top_traders?traders=10`));
  save(join(dir, "token_ohlcv_hour.json"), await get(`${ONCHAIN}${NET}/tokens/${mint}/ohlcv/hour?limit=168&currency=usd`));
}

const args = process.argv.slice(2);
if (args[0] === "--get" || args[0] === "--main") {
  const [, path, out] = args;
  if (!path || !out) throw new Error("usage: --get|--main <path> <outfile>");
  save(resolve(ROOT, out), await get(`${args[0] === "--get" ? ONCHAIN : MAIN}${path}`));
} else {
  const [label, mint, depth = "fast"] = args;
  if (!label || !mint) throw new Error("usage: <label> <mint> [fast|full]");
  await recordToken(label, mint, depth);
}
console.log(`${calls} API call(s)`);
