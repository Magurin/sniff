// Shape validator for the /verdict response, written from contracts/api.md.
// It is checked against contracts/fixtures/verdict-*.json too, so it cannot drift from the frozen contract.

type Check = (v: unknown, path: string, errs: string[]) => void;

export const str: Check = (v, p, e) => void (typeof v !== "string" && e.push(`${p}: expected string, got ${JSON.stringify(v)}`));
export const decStr: Check = (v, p, e) => void (typeof v !== "string" || !/^-?\d+(\.\d+)?$/.test(v) ? e.push(`${p}: expected decimal string, got ${JSON.stringify(v)}`) : 0);
export const int: Check = (v, p, e) => void (!Number.isInteger(v) && e.push(`${p}: expected integer, got ${JSON.stringify(v)}`));
export const bool: Check = (v, p, e) => void (typeof v !== "boolean" && e.push(`${p}: expected boolean`));
export const iso: Check = (v, p, e) => void (typeof v !== "string" || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?Z$/.test(v) ? e.push(`${p}: expected ISO UTC, got ${JSON.stringify(v)}`) : 0);
export const nullable = (c: Check): Check => (v, p, e) => (v === null ? undefined : c(v, p, e));
export const oneOf = (...vals: string[]): Check => (v, p, e) => void (!vals.includes(v as string) && e.push(`${p}: ${JSON.stringify(v)} not in ${vals.join("|")}`));
/** Marks a key that may be absent (v1.1 additions are optional for v1.0 payloads). */
const OPTIONAL = Symbol("optional");
type OptionalCheck = Check & { [OPTIONAL]?: true };
export const optional = (c: Check): OptionalCheck => Object.assign((v: unknown, p: string, e: string[]) => c(v, p, e), { [OPTIONAL]: true as const });
export const obj = (shape: Record<string, OptionalCheck>): Check => (v, p, e) => {
  if (!v || typeof v !== "object" || Array.isArray(v)) return void e.push(`${p}: expected object`);
  const o = v as Record<string, unknown>;
  for (const k of Object.keys(shape)) {
    if (!(k in o)) {
      if (!shape[k]![OPTIONAL]) e.push(`${p}.${k}: missing`);
    } else shape[k]!(o[k], `${p}.${k}`, e);
  }
  for (const k of Object.keys(o)) if (!(k in shape)) e.push(`${p}.${k}: not in contract`);
};
export const arr = (item: Check): Check => (v, p, e) => {
  if (!Array.isArray(v)) return void e.push(`${p}: expected array`);
  v.forEach((x, i) => item(x, `${p}[${i}]`, e));
};

export const SIGNAL_IDS = [
  "mint_authority", "freeze_authority", "honeypot", "liquidity", "pool_age", "top10_share", "dev_share",
  "sell_pressure", "fdv_liquidity", "gt_score", "launchpad", "exit_cost", "unique_buyers", "holders_trend",
  "top_holders_labeled", "insider_pnl", "early_traders_exited", "large_sells", "liquidity_removed", "price_spike",
  // v1.2
  "few_sellers", "price_crash", "drawdown", "fake_liquidity", "impersonation", "lp_unlocked", "top40_share", "bonding_curve",
  // v1.4
  "borrowed_name",
];

const verdict = obj({
  mint: str,
  resolvedFrom: oneOf("token", "pool"),
  token: obj({ name: str, symbol: str, decimals: int, imageUrl: nullable(str), coingeckoCoinId: nullable(str), gtVerified: bool }),
  market: obj({
    priceUsd: nullable(decStr),
    fdvUsd: nullable(decStr),
    liquidityUsd: nullable(decStr),
    volume24hUsd: nullable(decStr),
    priceChange: obj({ m5: nullable(decStr), h1: nullable(decStr), h24: nullable(decStr) }),
    mainPool: nullable(obj({ address: str, dex: str, name: str, createdAt: nullable(iso) })),
  }),
  verdict: obj({
    level: oneOf("DANGER", "CAUTION", "NO_RED_FLAGS", "UNKNOWN"),
    score: (v, p, e) => (int(v, p, e), typeof v === "number" && (v < 0 || v > 100) ? e.push(`${p}: out of 0..100`) : 0),
    headline: str,
    depth: oneOf("fast", "full"),
    partial: optional(bool),
    fastLevel: optional(oneOf("DANGER", "CAUTION", "NO_RED_FLAGS", "UNKNOWN")),
  }),
  signals: arr(obj({ id: oneOf(...SIGNAL_IDS), severity: oneOf("danger", "warn", "ok", "info"), title: str, detail: str, value: nullable(str), source: str, why: optional(nullable(str)) })),
  exit: obj({ impactPct100: nullable(decStr), impactPct1000: nullable(decStr) }),
  community: obj({ scam: int, legit: int, verifiedScam: int, verifiedLegit: int }),
  attribution: obj({ text: oneOf("Data provided by CoinGecko"), url: oneOf("https://www.coingecko.com") }),
  asOf: iso,
  cacheTtlSec: int,
});

const SEV_ORDER = { danger: 0, warn: 1, info: 2, ok: 3 } as const;

/** Returns a list of contract violations (empty = valid). */
export function verdictErrors(v: unknown, opts: { checkOrder?: boolean; requireWhy?: boolean } = { checkOrder: true, requireWhy: true }): string[] {
  const errs: string[] = [];
  verdict(v, "$", errs);
  if (errs.length) return errs;
  const signals = (v as { signals: Array<{ id: string; severity: keyof typeof SEV_ORDER; why?: string | null }> }).signals;
  // Sniff's engine gives every signal a `why` (v1.1), even though clients must tolerate it missing.
  if (opts.requireWhy) signals.forEach((s, i) => void (typeof s.why !== "string" || !s.why ? errs.push(`$.signals[${i}].why: missing`) : 0));
  for (let i = 1; opts.checkOrder && i < signals.length; i++) {
    const a = signals[i - 1]!;
    const b = signals[i]!;
    if (SEV_ORDER[a.severity] > SEV_ORDER[b.severity] || (a.severity === b.severity && a.id > b.id))
      errs.push(`$.signals: not sorted at ${i} (${a.severity}/${a.id} before ${b.severity}/${b.id})`);
  }
  if (/\b(safe|guarantee)/i.test(JSON.stringify(v))) errs.push("$: contains a forbidden word (safe/guaranteed)");
  // v1.2: a full verdict is never below its fastLevel; a partial one is never NO_RED_FLAGS.
  const vd = (v as { verdict: { level: string; depth: string; partial?: boolean; fastLevel?: string } }).verdict;
  const rank: Record<string, number> = { UNKNOWN: 0, NO_RED_FLAGS: 1, CAUTION: 2, DANGER: 3 };
  if (vd.fastLevel !== undefined && vd.depth !== "full") errs.push("$.verdict.fastLevel: only on full verdicts");
  if (vd.fastLevel !== undefined && rank[vd.level]! < rank[vd.fastLevel]!) errs.push(`$.verdict.level ${vd.level} is below fastLevel ${vd.fastLevel}`);
  if (vd.partial === true && vd.level === "NO_RED_FLAGS") errs.push("$.verdict: a partial verdict is NO_RED_FLAGS");
  return errs;
}

// ---------------------------------------------------------------- v1.1 list shapes

const LEVELS = ["DANGER", "CAUTION", "NO_RED_FLAGS", "UNKNOWN"];
const ATTR = obj({ text: oneOf("Data provided by CoinGecko"), url: oneOf("https://www.coingecko.com") });
const rawInt: Check = (v, p, e) => void (typeof v !== "string" || !/^\d+$/.test(v) ? e.push(`${p}: expected raw integer string`) : 0);

const itemShape = {
  mint: str,
  name: str,
  symbol: str,
  imageUrl: nullable(str),
  poolAddress: nullable(str),
  dex: nullable(str),
  poolCreatedAt: nullable(iso),
  priceUsd: nullable(decStr),
  priceChangeH24: nullable(decStr),
  liquidityUsd: nullable(decStr),
  volume24hUsd: nullable(decStr),
  level: nullable(oneOf(...LEVELS)),
  headline: nullable(str),
};

const tokenListItem = obj(itemShape);
const walletItem = obj({ ...itemShape, amountUi: decStr, amountRaw: rawInt, decimals: int, valueUsd: nullable(decStr) });
/** v1.2: search items may name the better-established token they imitate. */
const searchItem = obj({ ...itemShape, lookalikeOf: optional(nullable(obj({ symbol: str, mint: str }))) });
const watchItem = obj({
  mint: str,
  level: nullable(oneOf(...LEVELS)),
  headline: nullable(str),
  signalIds: arr(str),
  depth: oneOf("fast"),
  asOf: iso,
});

const SHAPES = {
  discover: obj({ list: oneOf("trending", "new"), items: arr(tokenListItem), attribution: ATTR, asOf: iso }),
  search: obj({ q: str, items: arr(searchItem), attribution: ATTR }),
  watch: obj({ items: arr(watchItem), attribution: ATTR }),
  wallet: obj({ wallet: str, items: arr(walletItem), truncated: bool, attribution: ATTR }),
  name: obj({ address: str, skr: nullable(str) }),
  // v1.3
  seeker: obj({
    wallet: str,
    genesis: obj({ holder: bool, mint: nullable(str) }),
    skr: nullable(obj({ amountUi: decStr, amountRaw: rawInt, valueUsd: nullable(decStr) })),
    skrName: nullable(str),
    attribution: ATTR,
  }),
};

/** Contract violations of a v1.1 list/name response (empty = valid). */
export function shapeErrors(kind: keyof typeof SHAPES, v: unknown): string[] {
  const errs: string[] = [];
  SHAPES[kind](v, "$", errs);
  if (/\b(safe|guarantee)/i.test(JSON.stringify(v))) errs.push("$: contains a forbidden word (safe/guaranteed)");
  return errs;
}
