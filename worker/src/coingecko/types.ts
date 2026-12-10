// Response shapes of the CoinGecko onchain API (docs.coingecko.com, `/onchain/networks/solana/...`).
// Only the fields Sniff reads are typed; every field is optional/nullable on purpose:
// CoinGecko omits fields for young tokens (e.g. holders.distribution_percentage = null).

export type Dec = string | null | undefined;

export interface Ref {
  id: string;
  type: string;
}

export interface Windowed<T> {
  m5?: T;
  m15?: T;
  m30?: T;
  h1?: T;
  h6?: T;
  h24?: T;
}

export interface TxCounts {
  buys?: number;
  sells?: number;
  buyers?: number;
  sellers?: number;
  unique_traders?: number;
}

export interface LaunchpadDetails {
  graduation_percentage?: number | null;
  completed?: boolean | null;
  completed_at?: string | null;
  migrated_destination_pool_address?: string | null;
}

export interface PoolAttributes {
  address: string;
  name?: string;
  pool_created_at?: string | null;
  base_token_price_usd?: Dec;
  quote_token_price_usd?: Dec;
  base_token_balance?: Dec;
  base_token_liquidity_usd?: Dec;
  quote_token_balance?: Dec;
  quote_token_liquidity_usd?: Dec;
  fdv_usd?: Dec;
  market_cap_usd?: Dec;
  price_change_percentage?: Windowed<Dec>;
  transactions?: Windowed<TxCounts>;
  volume_usd?: Windowed<Dec>;
  buy_volume_usd?: Windowed<Dec>;
  sell_volume_usd?: Windowed<Dec>;
  reserve_in_usd?: Dec;
  locked_liquidity_percentage?: Dec;
  launchpad_details?: LaunchpadDetails | null;
}

export interface PoolResource {
  id: string;
  type: "pool";
  attributes: PoolAttributes;
  relationships?: {
    base_token?: { data?: Ref };
    quote_token?: { data?: Ref };
    dex?: { data?: Ref };
  };
}

export interface TokenAttributes {
  address: string;
  name?: string;
  symbol?: string;
  decimals?: number | null;
  image_url?: string | null;
  coingecko_coin_id?: string | null;
  total_supply?: Dec;
  price_usd?: Dec;
  fdv_usd?: Dec;
  total_reserve_in_usd?: Dec;
  volume_usd?: Windowed<Dec>;
  market_cap_usd?: Dec;
  launchpad_details?: LaunchpadDetails | null;
}

/** GET /tokens/{address}?include=top_pools&include_composition=true */
export interface TokenResponse {
  data: {
    id: string;
    type: "token";
    attributes: TokenAttributes;
    relationships?: { top_pools?: { data?: Ref[] } };
  };
  included?: Array<PoolResource | { id: string; type: string; attributes?: unknown }>;
}

/** GET /tokens/{address}/info */
export interface TokenInfoResponse {
  data: {
    id: string;
    type: string;
    attributes: {
      address: string;
      name?: string;
      symbol?: string;
      decimals?: number | null;
      image_url?: string | null;
      coingecko_coin_id?: string | null;
      gt_score?: number | null;
      gt_verified?: boolean | null;
      holders?: {
        count?: number | null;
        distribution_percentage?: {
          top_10?: Dec;
          "11_20"?: Dec;
          "21_40"?: Dec;
          rest?: Dec;
        } | null;
        last_updated?: string | null;
      } | null;
      /** "yes" | "no" (docs); older payloads may carry an address or null. */
      mint_authority?: string | null;
      freeze_authority?: string | null;
      /** "yes" | "no" | "unknown" */
      is_honeypot?: string | boolean | null;
      developer_address?: string | null;
      developer_holding_percentage?: Dec;
      launchpad_details?: LaunchpadDetails | null;
    };
  };
}

/** GET /pools/{address}?include=base_token,quote_token,dex&include_volume_breakdown=true */
export interface PoolResponse {
  data: PoolResource;
  included?: Array<{ id: string; type: string; attributes?: Record<string, unknown> }>;
}

/** GET /pools/{pool}/ohlcv/{timeframe} — ohlcv_list: [ts, o, h, l, c, v], newest first */
export interface OhlcvResponse {
  data: {
    id?: string;
    type?: string;
    attributes: { ohlcv_list: Array<[number, number, number, number, number, number]> };
  };
  meta?: unknown;
}

export interface TradeAttributes {
  block_timestamp: string;
  tx_hash: string;
  tx_from_address?: string;
  kind: "buy" | "sell";
  volume_in_usd?: Dec;
  from_token_address?: string;
  to_token_address?: string;
  pool_address?: string;
  is_anomalous?: boolean;
}

/** GET /tokens/{mint}/trades (Analyst) and GET /pools/{pool}/trades (any plan) */
export interface TradesResponse {
  data: Array<{ id: string; type: "trade"; attributes: TradeAttributes }>;
  meta?: { next_cursor?: string | null };
}

export interface TopHolder {
  rank: number;
  address: string;
  label?: string | null;
  amount?: Dec;
  percentage?: Dec;
  value?: Dec;
  average_buy_price_usd?: Dec;
  unrealized_pnl_usd?: Dec;
  unrealized_pnl_percentage?: Dec;
  realized_pnl_usd?: Dec;
  realized_pnl_percentage?: Dec;
  explorer_url?: string;
}

/** GET /tokens/{mint}/top_holders (Analyst) */
export interface TopHoldersResponse {
  data: {
    id: string;
    type: string;
    attributes: { last_updated_at?: string; holders: TopHolder[] };
  };
}

/** GET /tokens/{mint}/holders_chart (Analyst) */
export interface HoldersChartResponse {
  data: {
    id: string;
    type: string;
    attributes: { token_holders_list: Array<[string, number]> };
  };
  meta?: unknown;
}

export interface TopTrader {
  address: string;
  name?: string | null;
  label?: string | null;
  type?: string | null;
  realized_pnl_usd?: Dec;
  unrealized_pnl_usd?: Dec;
  token_balance?: Dec;
  total_buy_count?: number | null;
  total_sell_count?: number | null;
  total_buy_token_amount?: Dec;
  total_sell_token_amount?: Dec;
  total_buy_usd?: Dec;
  total_sell_usd?: Dec;
}

/** GET /tokens/{mint}/top_traders (Analyst) */
export interface TopTradersResponse {
  data: { id: string; type: string; attributes: { traders: TopTrader[] } };
}

/** GET /pools/{pool}/liquidity_events (Analyst; PumpSwap and Meteora DAMM v2 only) */
export interface LiquidityEventsResponse {
  data: Array<{
    id: string;
    type: "liquidity_event";
    attributes: {
      block_timestamp: string;
      tx_hash: string;
      tx_from_address?: string;
      kind: "add" | "remove";
      base_token_address?: string;
      base_token_amount?: Dec;
      quote_token_address?: string;
      quote_token_amount?: Dec;
      volume_in_usd?: Dec;
    };
  }>;
  meta?: { next_cursor?: string | null };
}

/** Included token resource (pool lists with include=base_token). */
export interface TokenResource {
  id: string;
  type: "token";
  attributes: TokenAttributes;
}

/** GET /networks/solana/trending_pools, /new_pools, /search/pools (with include=base_token) */
export interface PoolListResponse {
  data: PoolResource[];
  included?: Array<TokenResource | { id: string; type: string; attributes?: unknown }>;
}

/** GET /networks/solana/tokens/multi/{addresses}?include=top_pools */
export interface TokensMultiResponse {
  data: Array<TokenResponse["data"]>;
  included?: Array<PoolResource | { id: string; type: string; attributes?: unknown }>;
}

export function isToken(r: { type: string }): r is TokenResource {
  return r.type === "token";
}

export function isPool(r: { type: string }): r is PoolResource {
  return r.type === "pool";
}

/** "solana_<address>" -> "<address>" */
export function idToAddress(id: string | undefined): string | null {
  if (!id) return null;
  const i = id.indexOf("_");
  return i >= 0 ? id.slice(i + 1) : id;
}
