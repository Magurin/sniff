# Sniff demo video — storyboard (≤ 3:00)

Based on the acceptance scenario (PLAN.md §8). Hard limit: **3:00**, must show the **wallet flow** (connect + sign). Voiceover is English, ~140 words per minute; the script below is about 270 words (about 2 minutes of speech), which leaves room for pauses and on-screen moments.

Judging criteria referenced below:
**U** usefulness for a specific user · **CG** depth of CoinGecko data · **EX** execution · **SOL** Solana integration · **DD** design and demo · **PH** only makes sense on a phone · **B** bonus (Seeker Genesis Token, SKR, dApp Store readiness).

> Before recording, check every scene against the shipped build. If a feature did not ship (for example buying or screenshots), cut its scene and give the time to the token screen. Never show a flow that is faked.

## Storyboard

| # | Time | On screen | Voiceover (EN) | Criteria |
|---|---|---|---|---|
| 1 | 0:00–0:12 | Phone on the home screen. A Telegram message arrives from "Alpha Calls": "ape now `<danger mint>`". A second later a Sniff notification drops in: **DANGER** + headline (e.g. "Top 10 wallets hold 82%") + "Data: CoinGecko". | "Someone in your Telegram says 'ape now'. Before you even open the chat, Sniff has already checked the token." | U, PH, CG |
| 2 | 0:12–0:24 | Title card over a blurred chat: **Sniff** — "Check any Solana token address the moment it hits your phone." Then a quick cut of a trader copying an address into a web checker (the old way). | "Memecoin traders get dozens of addresses a day in Telegram, X and Discord. Checking each one means copy, switch apps, paste, wait. Sniff does it where the address lands." | U |
| 3 | 0:24–0:44 | Fresh install → onboarding → **Connect** → wallet (Seed Vault on Seeker) approval sheet → wallet address shown in Sniff. Short screen about notification access and privacy: "only the token address leaves your phone". | "Connect with Seeker Connect: the keys stay in Seed Vault. Notification access is optional, and only the extracted token address ever leaves the phone." | SOL, EX, DD |
| 4 | 0:44–1:08 | Tap the search icon, type "bonk": the real Bonk is first with **NO RED FLAGS**, a look-alike "bonk" is marked **DANGER**. Tap Bonk → token screen: chart, signal list where each fact says why it matters and which CoinGecko endpoint it came from, exit cost for $100 / $1000. Scroll home: Discover lists trending and new tokens with verdict badges. | "Search by ticker and Sniff puts the real token first and flags the copycat. Every verdict is built on CoinGecko on-chain data: liquidity, pool age, holder concentration, authorities, what it would cost to sell a thousand dollars, and why each fact matters." | CG, EX, DD |
| 5 | 1:08–1:28 | In Telegram (or a browser), long-press a pump.fun link → **Share** → Sniff. A bottom sheet with the verdict slides up **over Telegram**; the chat is still visible behind it. | "Already in a chat? Share the link to Sniff. The verdict opens on top of the app you're in, so you never lose the conversation." | PH, U, DD |
| 6 | 1:28–1:50 | Back to the DANGER notification from scene 1 → tap **Open** → token screen: red signals at the top (e.g. active mint authority, top-10 share, thin liquidity, pool under an hour old), each with value and CoinGecko source. | "Here's why that first token was flagged: the mint authority is still active, ten wallets hold most of the supply, and the pool is less than an hour old. Facts, not a black-box score. Sniff never says 'safe'." | CG, U |
| 7 | 1:50–2:12 | Tap **Flag** → choose **Scam** → wallet sign-message sheet shows the readable "Sniff vote" text → approve → community counter increments; on Seeker, the vote shows as **verified** (Genesis Token badge). | "If you agree, flag it. Voting is a signed message, free, and works with an empty wallet. Seeker Genesis Token holders are counted separately: one device, one vote, so the community signal is hard to fake." | SOL, B, EX |
| 8 | 2:12–2:36 | On a NO RED FLAGS token, tap **Buy** → pick **0.01 SOL** → quote "you get ≈ X, at least Y", price impact and the green "Checked: pays from your wallet, buys …" line → wallet signs → success screen with a Solscan link and "Added to your watchlist". (Empty wallet: the clear "not enough SOL" message. On the DANGER token the button reads "Buy anyway".) | "Like what you see? Buy right from the verdict. Before your wallet even opens, Sniff checks Jupiter's transaction against the order and shows the worst case you can get." | SOL, U, EX |
| 9 | 2:36–2:48 | Open **Watchlist**: the bought token is there, "Checked 1m ago". Then the share icon on the DANGER token → verdict card in the share sheet. | "Bought tokens go on your watchlist: Sniff re-checks them in the background and pings you only if they get worse. And you can send the verdict card to the chat before your friends ape in." | U, PH, DD |
| 10 | 2:48–3:00 | End card: **Sniff** icon, "Data provided by CoinGecko", repo URL, "Built for Solana Seeker". | "Sniff. Every token address on your phone, checked in a second. Data by CoinGecko, built for Seeker." | DD, B |

Coverage check: U (1, 2, 5, 6, 8) · CG (1, 4, 6) · EX (3, 4, 7, 8, 9) · SOL (3, 7, 8) · DD (3, 4, 5, 10) · PH (1, 5) · B (7, 10).

## Preparation checklist

### Device and build
- [ ] Record on a real Solana Seeker if possible (Seed Vault, Genesis Token, real Telegram notifications). Fallback: emulator with the mock MWA wallet and the `adb` commands below.
- [ ] Install the **release APK from the GitHub Release**, not a debug build, on a clean install (clear app data first so onboarding shows).
- [ ] Do Not Disturb off; battery saver off; notification sound on or off, consistently.
- [ ] Clean status bar (full battery icon, no unrelated notifications). Dark theme to match the app.
- [ ] Screen recording: Android's built-in recorder, or `scrcpy --record demo.mp4` from a PC. Note `adb shell screenrecord` stops at 3 minutes; record scenes separately and edit.

### Wallets
- [ ] **Throwaway mainnet wallet** with about 0.03 SOL for scene 8. Never use a wallet that holds real funds; never show a seed phrase or private key on screen.
- [ ] Optional second wallet with 0 SOL to film the "not enough SOL" message.
- [ ] On Seeker: confirm the wallet holds the Seeker Genesis Token so the vote shows as verified.
- [ ] Connect and disconnect once before recording so the wallet app has no pending prompts.

### Tokens (pick on recording day — verdicts change with the market)
- [ ] Blue chip for scene 4 and the buy in scene 8: JUP `JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN` (alternative: BONK `DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263`). Check it really shows `NO_RED_FLAGS` in the build being filmed.
- [ ] Fresh pump.fun token that currently shows **DANGER** with clear reasons (scenes 1 and 6). Look one up shortly before recording and check it in Sniff first. Do not buy it.
- [ ] A pump.fun link (`https://pump.fun/coin/<mint>`) for scene 5.
- [ ] Warm the cache: check each token once a minute or two before the take, so the verdict is fast but not stale.

### Telegram
- [ ] A second Telegram account (e.g. Telegram Desktop on a PC) that sends messages to the phone's account, in a chat named "Alpha Calls". Messages you send yourself or post in Saved Messages do not produce notifications.
- [ ] The chat is not muted and message previews are enabled (Telegram → Notifications), otherwise the notification has no text.
- [ ] In Sniff, Telegram is in the list of watched apps.
- [ ] Prepare the messages to paste: `ape now <danger mint>` and a message with the pump.fun link.

### No Telegram on the recording phone?

Use **Try a live demo** on the home screen for scene 1: it makes up a chat message with a real token address, runs it through the same pipeline as a real notification, and the alert lands in the shade within seconds. "Next token" cycles WIF → a risky new token → BONK.

### Emulator fallback commands (PLAN.md §8)
```
adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "check https://pump.fun/coin/<mint>"
adb shell cmd notification post -S bigtext -t "Alpha Calls" sniff_test "ape now <mint>"
```

### Post-production
- [ ] Total length ≤ 3:00, including the end card.
- [ ] Captions burned in or provided (many judges watch muted).
- [ ] "Data provided by CoinGecko" visible whenever CoinGecko data is on screen (it is part of the UI; do not crop it out).
- [ ] No Shazam references, no CoinGecko / Solana logos added in editing; name them in text only.
- [ ] No claims in the voiceover that the shipped build does not do.
- [ ] Upload (YouTube unlisted or similar), put the link in the README and in the submission form.
