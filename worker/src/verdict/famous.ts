// Famous Solana tokens whose names copycats borrow (`borrowed_name`, contract v1.4). A static list: the check runs
// at fast depth with no network call. Each entry is the real token's mint and the words that point at it.

export interface FamousToken {
  symbol: string;
  name: string;
  /** The real token's Solana mint: a token with this mint is never a copycat of it. */
  mint: string;
  /**
   * Words or phrases that name it, lowercase. A token borrows the name when its name or ticker contains one of them
   * as whole words ("Bonk Level Saviour", "BONK2.0"), or equals one once spaces and punctuation are dropped
   * ("Dog Wif Hat" = "dogwifhat"). Generic words (orca, drift, goat, sol) are left out on purpose. Look-alike
   * Cyrillic/Greek letters, zero-width and combining characters and 0/1/3/4/5/7 digit swaps are folded first
   * ("BОNK", "BO​NK", "B0NK", "W1F"), alongside the name as written.
   */
  terms: string[];
  /**
   * Name prefixes the issuer itself uses for its own products ("Jupiter Lend USDC", "Jito Staked SOL"). Only an
   * exemption together with a GeckoTerminal check mark, a CoinGecko listing and an established pool
   * (`borrowedName`), because a scammer can copy a prefix.
   */
  issuerPrefixes?: string[];
}

export const FAMOUS: FamousToken[] = [
  { symbol: "BONK", name: "Bonk", mint: "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263", terms: ["bonk"] },
  { symbol: "JUP", name: "Jupiter", mint: "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN", terms: ["jup", "jupiter"], issuerPrefixes: ["jupiter lend", "jupiter staked", "jupiter perps"] },
  { symbol: "WIF", name: "dogwifhat", mint: "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm", terms: ["wif", "dogwifhat"] },
  { symbol: "PENGU", name: "Pudgy Penguins", mint: "2zMMhcVQEXDtdE6vsFS7S7D5oUodfJHE8vd1gnBouauv", terms: ["pengu", "pudgy penguins"] },
  { symbol: "TRUMP", name: "Official Trump", mint: "6p6xgHyF7AeE6TZkSmFsko444wqoP15icUSqi2jfGiPN", terms: ["trump"] },
  { symbol: "MELANIA", name: "Official Melania Meme", mint: "FUAfBo2jgks6gB4Z4LfZkqSZgzNucisEHqnNebaRxM1P", terms: ["melania"] },
  { symbol: "POPCAT", name: "Popcat", mint: "7GCihgDB8fe6KNjn2MYtkzZcRjQy3t9GHdC8uHYmW2hr", terms: ["popcat"] },
  { symbol: "FARTCOIN", name: "Fartcoin", mint: "9BB6NFEcjBCtnNLFko2FqVQBq8HHM13kCyYcdQbgpump", terms: ["fartcoin"] },
  { symbol: "MEW", name: "cat in a dogs world", mint: "MEW1gQWJ3nEXg2qgERiKu7FAFj79PHvQVREQUzScPP5", terms: ["mew", "cat in a dogs world"] },
  { symbol: "PNUT", name: "Peanut the Squirrel", mint: "2qEHjDLDLbuBgRYvsxhc5D6uDWAivNFZGan56P1tpump", terms: ["pnut", "peanut the squirrel"] },
  { symbol: "MOODENG", name: "Moo Deng", mint: "ED5nyyWEzpPPiWimP8vYm7sD7TD3LAt3Q3gRTWHzPJBY", terms: ["moodeng", "moo deng"] },
  { symbol: "GOAT", name: "Goatseus Maximus", mint: "CzLSujWBLFsSjncfkh59rUFqvafWcY5tzedWJSuypump", terms: ["goatseus"] },
  { symbol: "AI16Z", name: "ai16z", mint: "HeLp6NuQkmYB4pYWo2zYs22mESHXPQYzXbB8n4V98jwC", terms: ["ai16z"] },
  { symbol: "GIGA", name: "Gigachad", mint: "63LfDmNb3MQ8mw9MtZ2To9bEA2M71kZUUGq5tiJxcqj9", terms: ["gigachad"] },
  { symbol: "CHILLGUY", name: "Just a chill guy", mint: "Df6yfrKC8kZE3KNkrHERKzAetSxbrWeniQfyJY4Jpump", terms: ["chillguy", "just a chill guy"] },
  { symbol: "JTO", name: "Jito", mint: "jtojtomepa8beP8AuQc6eXt5FriJwfFMwQx2v2f9mCL", terms: ["jto", "jito"], issuerPrefixes: ["jito staked"] },
  { symbol: "PYTH", name: "Pyth Network", mint: "HZ1JovNiVvGrGNiiYvEozEVgZ58xaU3RKwX8eACQBCt3", terms: ["pyth"] },
  { symbol: "RAY", name: "Raydium", mint: "4k3Dyjzvzp8eMZWUXbBCjEvwSkkk59S5iCNLY3QrkX6R", terms: ["raydium"] },
  { symbol: "USDC", name: "USD Coin", mint: "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", terms: ["usdc", "usd coin"] },
  { symbol: "USDT", name: "Tether", mint: "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB", terms: ["usdt", "tether"] },
  { symbol: "SKR", name: "Seeker", mint: "SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3", terms: ["skr"] },
];

/** Lowercase runs of letters and of digits: "BONK2.0" -> ["bonk", "2", "0"], "$WIF" -> ["wif"]. */
export function words(s: string | null | undefined): string[] {
  return (s ?? "").normalize("NFKC").toLowerCase().match(/\p{L}+|\p{N}+/gu) ?? [];
}

/** Letters and digits only, lowercase: "Dog Wif Hat" -> "dogwifhat". */
function squash(s: string | null | undefined): string {
  return words(s).join("");
}

/** Cyrillic and Greek letters that look like Latin ones (lowercase), as copycats use them: "BОNK" with a Cyrillic О. */
const CONFUSABLE: Record<string, string> = {
  а: "a", в: "b", е: "e", к: "k", м: "m", н: "h", о: "o", р: "p", с: "c", т: "t", у: "y", х: "x", і: "i", ј: "j", ѕ: "s",
  α: "a", β: "b", ε: "e", ι: "i", κ: "k", ν: "v", ο: "o", ρ: "p", τ: "t", υ: "u", χ: "x",
};

/** Digits swapped in for letters ("B0NK", "U5DC"); "1" is tried as both "l" and "i" ("W1F"). */
const DIGIT_AS_LETTER: Record<string, string> = { "0": "o", "3": "e", "4": "a", "5": "s", "7": "t" };

/** Without zero-width / BiDi format characters and combining marks: "BO​NK" -> "BONK", "B́ONK" -> "BONK". */
function stripInvisible(s: string): string {
  return s.normalize("NFKC").normalize("NFKD").replace(/[\p{Cf}\p{M}]/gu, "").normalize("NFC");
}

/** [stripInvisible], lowercased, look-alike letters and digit swaps mapped to Latin letters. */
function fold(s: string, one: "l" | "i"): string {
  return [...stripInvisible(s).toLowerCase()].map((c) => CONFUSABLE[c] ?? (c === "1" ? one : DIGIT_AS_LETTER[c]) ?? c).join("");
}

/**
 * The ways a name or ticker is read: as written, without invisible characters and marks, and with look-alike
 * letters and digit swaps folded. Each is matched on its own, so folding never hides a match the raw text has
 * ("BONK0" stays ["bonk", "0"]) and terms with digits ("ai16z") still match through the raw reading.
 */
function readings(s: string | null | undefined): string[] {
  if (!s) return [];
  const out = new Set([s, stripInvisible(s), fold(s, "l"), fold(s, "i")]);
  return [...out];
}

function containsPhrase(hay: string[], phrase: string[]): boolean {
  if (!phrase.length || phrase.length > hay.length) return false;
  outer: for (let i = 0; i + phrase.length <= hay.length; i++) {
    for (let j = 0; j < phrase.length; j++) if (hay[i + j] !== phrase[j]) continue outer;
    return true;
  }
  return false;
}

/** The term of `t` that `name` or `symbol` uses, or null. */
export function borrowedTerm(t: FamousToken, name: string | null | undefined, symbol: string | null | undefined): string | null {
  const read = [...readings(name), ...readings(symbol)];
  const fields = read.map(words);
  const squashed = read.map(squash);
  for (const term of t.terms) {
    const tw = words(term);
    const ts = tw.join("");
    if (fields.some((f) => containsPhrase(f, tw)) || squashed.includes(ts)) return term;
  }
  return null;
}

/** The famous token whose name or ticker this token borrows (first in list order); null for the famous tokens themselves. */
export function famousBorrowed(mint: string, name: string | null | undefined, symbol: string | null | undefined): { famous: FamousToken; term: string } | null {
  if (FAMOUS.some((t) => t.mint === mint)) return null;
  for (const t of FAMOUS) {
    const term = borrowedTerm(t, name, symbol);
    if (term) return { famous: t, term };
  }
  return null;
}

/** The famous token whose issuer prefix ("jupiter lend") this name starts with, as whole words; null otherwise. */
export function issuerPrefixed(name: string | null | undefined): FamousToken | null {
  const w = words(name);
  for (const t of FAMOUS)
    for (const prefix of t.issuerPrefixes ?? []) {
      const pw = words(prefix);
      if (pw.length <= w.length && pw.every((x, i) => w[i] === x)) return t;
    }
  return null;
}
