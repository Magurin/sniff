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
   * ("Dog Wif Hat" = "dogwifhat"). Generic words (orca, drift, goat, sol) are left out on purpose.
   */
  terms: string[];
}

export const FAMOUS: FamousToken[] = [
  { symbol: "BONK", name: "Bonk", mint: "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263", terms: ["bonk"] },
  { symbol: "JUP", name: "Jupiter", mint: "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN", terms: ["jup", "jupiter"] },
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
  { symbol: "JTO", name: "Jito", mint: "jtojtomepa8beP8AuQc6eXt5FriJwfFMwQx2v2f9mCL", terms: ["jto", "jito"] },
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
  const fields = [words(name), words(symbol)];
  const squashed = [squash(name), squash(symbol)];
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
