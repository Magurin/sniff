/** Parses a CoinGecko decimal string (may have 100+ digits) into a finite number, or null. */
export function num(v: unknown): number | null {
  if (v === null || v === undefined || v === "") return null;
  const n = typeof v === "number" ? v : Number(v);
  return Number.isFinite(n) ? n : null;
}

function trimZeros(s: string): string {
  if (!s.includes(".")) return s;
  return s.replace(/0+$/, "").replace(/\.$/, "");
}

/** Plain decimal string with up to `decimals` fractional digits, no exponent. */
export function fixed(n: number | null, decimals = 2): string | null {
  if (n === null || !Number.isFinite(n)) return null;
  const s = trimZeros(n.toFixed(decimals));
  return s === "-0" ? "0" : s;
}

/** Decimal string with `sig` significant digits, no exponent (for token prices like 0.0000019). */
export function sig(n: number | null, digits = 6): string | null {
  if (n === null || !Number.isFinite(n)) return null;
  if (n === 0) return "0";
  const abs = Math.abs(n);
  const magnitude = Math.floor(Math.log10(abs));
  const decimals = Math.min(20, Math.max(0, digits - 1 - magnitude));
  return trimZeros(n.toFixed(decimals));
}

/** Compact USD for human text: $6.2k, $18.4M, $950. */
export function usdShort(n: number): string {
  const abs = Math.abs(n);
  const fmt = (v: number, suffix: string) => `$${trimZeros(v.toFixed(v >= 100 ? 0 : 1))}${suffix}`;
  if (abs >= 1e9) return fmt(n / 1e9, "B");
  if (abs >= 1e6) return fmt(n / 1e6, "M");
  if (abs >= 1e3) return fmt(n / 1e3, "k");
  return `$${trimZeros(n.toFixed(abs >= 10 ? 0 : 2))}`;
}

/** Percent for human text: 82%, 4.8%, 0.05%. */
export function pctShort(n: number): string {
  const abs = Math.abs(n);
  const d = abs >= 10 ? 0 : abs >= 1 ? 1 : 2;
  return `${trimZeros(n.toFixed(d))}%`;
}

export function ratioShort(n: number): string {
  return `${trimZeros(n.toFixed(n >= 10 ? 0 : 1))}x`;
}

/** ISO-8601 UTC without milliseconds. */
export function isoNow(now: number = Date.now()): string {
  return new Date(now).toISOString().replace(/\.\d{3}Z$/, "Z");
}

export function ageShort(ms: number): string {
  const min = Math.max(0, Math.round(ms / 60_000));
  if (min < 60) return `${min}m`;
  const h = Math.round(min / 60);
  if (h < 48) return `${h}h`;
  return `${Math.round(h / 24)}d`;
}

/** raw integer string + decimals -> decimal string, exact (no float). */
export function toUi(raw: string, decimals: number): string {
  if (!/^\d+$/.test(raw)) return "0";
  if (decimals <= 0) return raw.replace(/^0+(?=\d)/, "");
  const padded = raw.padStart(decimals + 1, "0");
  const int = padded.slice(0, -decimals).replace(/^0+(?=\d)/, "");
  const frac = padded.slice(-decimals).replace(/0+$/, "");
  return frac ? `${int}.${frac}` : int;
}
