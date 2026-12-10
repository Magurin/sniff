# Sniff demo video: storyboard (≤ 2:45)

Written against 0.5.2 (later builds look the same unless noted). Hard limit for the submission is 3:00; this script aims for **2:45** so there is slack for the end card. It must show the **wallet flow** (connect + sign). Voiceover is English, about 140 words per minute; the script is about 280 words (2 minutes of speech), which leaves room for pauses and on-screen moments.

Judging criteria referenced below:
**U** usefulness for a specific user · **CG** depth of CoinGecko data · **EX** execution · **SOL** Solana integration · **DD** design and demo · **PH** only makes sense on a phone · **B** bonus (Seeker Genesis Token, SKR, dApp Store readiness).

> Before recording, check every scene against the build being filmed. If a step does not work on the recording device (for example a buy that does not land), cut the scene at the last step that works and give the time to the verdict sheet or the token screen. Never show a flow that is faked, and never say something the build does not do.

## Storyboard

On-screen strings in **bold** are the exact labels in the app.

| # | Time | On screen | Voiceover (EN) | Criteria |
|---|---|---|---|---|
| 1 | 0:00–0:08 | Cold open: a chat app (Telegram) is open. A heads-up alert drops in: **Danger · $SYM**, the headline (e.g. "2,144 buyers but only 143 sellers in 24h"), actions **Full report** · **Vote** · **Mute Telegram**. Pull it down to expand: the next red flags and "From Telegram · Data: CoinGecko" on the last line. No chat app on the device: use the scene 3 alert here; it has only **Full report** · **Vote** (no Mute) and ends "From Live demo · Data: CoinGecko", so change the VO to "A token address lands on your phone. Before you even open the message, Sniff has checked it." | "Someone in your chat says 'ape now'. Before you even open the message, Sniff has checked the token." | U, PH, CG |
| 2 | 0:08–0:26 | Fresh install, fast cuts through the four onboarding steps: **Know the token before you buy it** (**Get started**) → what chat alerts do and what leaves the phone → turn on chat alerts (**Open settings** for notification access, **Allow notifications**) → last step, tap **Show me a live check**. There is no wallet step. | "Traders get dozens of token addresses a day. Sniff reads notifications from Telegram, X, Discord and the other apps on its list, finds the address on the phone, and only the address leaves the phone for the check." | U, DD, PH |
| 3 | 0:26–0:42 | Home screen, live demo card: a made-up message in "Alpha calls · simulated chat" with a real address of a **risky new token**; the steps tick (**A chat message arrives**, **Sniff finds the token address**, **Checking CoinGecko on-chain data**); a heads-up **Danger · $SYM** alert pops up at the top with **Full report** and **Vote**. Tap **See why**. | "No crypto chat on your phone? The live check takes a real new Solana token from CoinGecko's on-chain pool data and runs it through the same pipeline as a real notification. Danger, in seconds." | U, CG, EX |
| 4 | 0:42–0:56 | The verdict sheet slides up and fits on one screen: **DANGER** with the red-flag count (e.g. "8 red flags") and the headline, the first two red flags with their values, and for the first one why it matters, a link to the rest (e.g. "+6 more red flags"; "+N more checks" when notes are hidden too), "Selling $1k now would cost about …" (on a liquid token the line reads "Selling $1k now would cost less than 1%"), price and liquidity on one line. On Danger the actions are **Vote scam** and **Warn your chat** (primary, red) side by side, **Full report**, and a quiet **Buy anyway** link. Tap **Warn your chat** → the verdict card in the Android share sheet. | "Not a black-box score: every red flag is a CoinGecko on-chain fact with its number. Sniff never says 'safe'. On Danger, the red button warns your chat." (Add "and what selling would cost" after "its number" only when the take shows a material sell cost, not "less than 1%".) | CG, U, DD |
| 5 | 0:56–1:16 | Tap the search icon on home: the empty search offers **Try** chips **bonk** · **jup** · **SKR**. Tap **SKR** (fallback: **bonk**). The real Seeker token is first with **NO RED FLAGS**; the two copies are **DANGER** and labelled **Look-alike of $SKR**. Open the first copy: DANGER, "Pool claims $19.9M of liquidity that is not real" (the figure follows the market); hold for a second on a red-flag row so its source line "CoinGecko · tokens/{mint}…" is readable; scroll the red flags to **Borrows a famous name** · **SKR**, then the checks-passed row and the **Price** chart. **Cost to sell** appears only when the pool can be sold into; the **Community** row reads "No community votes yet" until someone votes. | "Search by ticker. The real Seeker token comes first; the fakes that copy its name are labelled. Open one: the liquidity it claims is not real, and Sniff says it borrows SKR's name." | CG, U |
| 6 | 1:16–1:26 | In Chrome or Telegram, long-press a pump.fun link → **Share** → **Sniff it**. The verdict sheet opens **over that app**; the chat is still behind it. | "Already in a chat? Share the link to Sniff. The verdict opens on top of the app you are in." | PH, U, DD |
| 7 | 1:26–1:44 | On the Danger token tap **Vote scam**: the panel **Scam or legit? $SYM** opens with **Scam** picked → **Connect wallet** → the wallet's connect dialog (Sniff name and icon) → approve → back in Sniff tap the red **Vote scam** (it shows **Sign in your wallet** while the wallet displays the readable "Sniff vote" message) → approve → **Vote counted**. Genesis wallet: **Your vote counts as Seeker-verified** before signing, **Counted as Seeker verified** after. Record connect and sign as two clips and cut the wallet-app transitions. | "Agree? Vote scam. It is a signed message: free, no transaction, works with an empty wallet. Seeker Genesis Token holders are counted separately, one device one vote." | SOL, B, EX |
| 8 | 1:44–2:16 | On **JUP** (**NO RED FLAGS**), the first 6 s or so stay on the token screen: tap the "checks passed" row (the expanded rows show their sources, among them "CoinGecko · tokens/{mint}/holders_chart" and "CoinGecko · tokens/{mint}/trades"), scroll to **Holders** (count, the Top 10 / 11–20 / 21–40 / Rest bar, top holders, 7d trend) and **Activity**. Then **Buy** → **Pay with** SOL or **SKR** (SKR is selectable only when the wallet holds some) → preset (0.01 SOL or 100 SKR) → quote: "You get ≈ X", "at least Y", price impact, route, fee, and the pre-sign line **Simulated on Solana: spends your SOL amount plus fees, gets at least the minimum $SYM** (paid with SKR: "spends only the SKR you chose and SOL for fees, …"). Tap **Buy for …** → **Confirm in your wallet** → sign → **Swap executed**, **View on Solscan** and **Added to your watchlist: Sniff re-checks it in the background**. If the RPC cannot simulate, the line reads **Basic checks passed; simulation unavailable**: film it as is or retake. A burned-in caption here may name only endpoints from the README's endpoint table. | "Across the app Sniff reads eighteen CoinGecko endpoints: pools, price history, top holders, top traders, trades and liquidity events. Like it? Buy with SOL or SKR through Jupiter; Sniff dry-runs the transaction on Solana before your wallet opens." | CG, SOL, B, U, EX |
| 9 | 2:16–2:36 | **My wallet**: holdings with verdicts, risky first, the `.skr` name, the **Seeker verified** badge and the SKR balance; tap the badge for the perks (votes count as Seeker-verified, watchlist re-checked every 30 minutes instead of 60). Then the Android home screen: the **Sniff watch** widget with watched tokens and their levels (the ▲ worse marker appears only after a real deterioration; do not stage it). | "My wallet checks what you already hold. Seeker owners get a verified badge, their SKR, and faster watchlist checks. And the Sniff watch widget keeps your tokens on the home screen." | B, U, PH |
| 10 | 2:36–2:45 | End card: **Sniff** icon, "Data provided by CoinGecko", repo URL, "Built for Solana Seeker". | "Sniff. Every token address on your phone, checked in seconds. Data by CoinGecko, built for Seeker." | DD, B |

Coverage check: U (1–6, 8, 9) · CG (1, 3, 4, 5, 8) · EX (3, 7, 8) · SOL (7, 8) · DD (2, 4, 6, 10) · PH (1, 2, 6, 9) · B (7, 8, 9, 10).

If the take runs long, trim scene 10 to 8 s, the permission taps in scene 2 and the perks sheet in scene 9 first. Keep scene 6 and the widget: on an emulator they are the only shots of Sniff outside its own window.

## Pre-recording checklist (do this right before filming)

- [ ] **Check the tokens on screen for offensive names and images.** The live demo's first token and the "New on Solana" list are random new pools, picked live. Open Sniff, look at the home screen's "New on Solana" list and run the live demo once **before** you start recording. If a name or logo is offensive or a slur, do not film it.
- [ ] **Avoid a bad token in the demo rotation.** The demo shows the risky new token first only when "New on Solana" has finished loading and holds one; otherwise the first alert is a quiet WIF. **Next token** then moves on through the rotation (the risky token, WIF and BONK); on the 0.5.2 release APK that takes three taps, with WIF and BONK shown in between (WIF can come up twice in a row; the demo is not stuck). If the risky token is bad, wait a few minutes for the "New on Solana" list to change (it is cached for about two minutes) and check again; if it stays bad, film scene 3 without pressing **Next token** on camera and cut away from the home screen list.
- [ ] **Let "New on Solana" finish loading before the demo take;** if the first alert is not Danger, tap **Next token** until it is.
- [ ] Re-check the SKR search results on recording day for offensive names and logos too (look-alikes are random tokens), and pick the copy you will open in scene 5: a Danger copy whose token screen lists **Borrows a famous name** · **SKR** among its red flags, near the top of the list if possible. The bonk alternative is BONK2.0, the only copy with a **Cost to sell** card. On an older copy with a deep pool the same check is only a note under passed checks, which does not make the point; tokens established in their own right are not flagged at all.
- [ ] Re-measure search for `sol`, `pump` and `coin` right before recording; do not type on camera a query that takes more than a few seconds or fails.
- [ ] Check that each verdict you plan to show is still what the script says (verdicts follow the market): the demo token is **DANGER**, the buy token is **NO RED FLAGS**.
- [ ] Film **Holders** on JUP, not on the demo's Danger token: a pool hours old has no holder data.
- [ ] Captions ready to **burn in** (many judges watch muted).

## Preparation

### Device and build
- [ ] Record on a real Solana Seeker if possible (Seeker wallet, Genesis Token, real Telegram notifications). Fallback: an emulator with a mock wallet (see "Wallets").
- [ ] Install the **release APK from the GitHub Release**, not a debug build, on a clean install (clear app data first so onboarding shows).
- [ ] On a real phone do "Allow restricted settings" off camera before the take (or install with `adb install`), otherwise scene 2's notification-access step and scene 1's real Telegram alert stall. Android 13 or later greys out the "Sniff token alerts" switch for an APK installed from a browser or file manager: tap it once, then Settings > Apps > Sniff > three-dot menu > Allow restricted settings.
- [ ] Do Not Disturb off; battery saver off; notification sound on or off, consistently.
- [ ] Clean status bar (full battery icon, no unrelated notifications). Dark theme to match the app.
- [ ] Place the **Sniff watch** widget on the home screen and watch two or three tokens before the take, so scene 9 has content.
- [ ] Screen recording: Android's built-in recorder, or `scrcpy --record demo.mp4` from a PC. `adb shell screenrecord` stops at 3 minutes; record scenes separately and edit.

### Wallets
- [ ] **Real phone:** the Seeker wallet, Phantom or Solflare (any Mobile Wallet Adapter wallet). **Emulator:** Solana Mobile's mock wallet (`mock-mwa-wallet`, the one Sniff's wallet code was verified against) or the `fakewallet` sample from the Mobile Wallet Adapter repo. Both can connect and sign the vote message.
- [ ] **Throwaway mainnet wallet** with about 0.03 SOL (or some SKR) for scene 8. Never use a wallet that holds real funds; never show a seed phrase or private key on screen. A mock wallet on the emulator has no funds: film scene 8 up to the quote and the pre-sign line, or show the "Not enough SOL" message, and do not pretend the swap landed.
- [ ] On Seeker: confirm the wallet holds the Seeker Genesis Token so the vote shows as Seeker verified and My wallet shows the badge. Without one, drop the badge from the voiceover in scenes 7 and 9.
- [ ] Connect and disconnect once before recording so the wallet app has no pending prompts.

### Tokens (pick on recording day)
- [ ] Buy token for scene 8: JUP `JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN` or BONK `DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263`. Check it really shows **NO RED FLAGS** in the build being filmed.
- [ ] Danger token for scenes 1, 4 and 7: the live demo's risky token, or a fresh pump.fun token that currently shows **DANGER** with clear reasons. Do not buy it.
- [ ] A pump.fun link (`https://pump.fun/coin/<mint>`) for scene 6.
- [ ] Warm the cache: check each token a minute or two before the take, so the verdict is fast but not stale.

### Telegram (scenes 1 and 6, optional)
- [ ] A second Telegram account (for example Telegram Desktop on a PC) that sends messages to the phone's account. Messages you send yourself or post in Saved Messages do not produce notifications.
- [ ] The chat is not muted and message previews are enabled (Telegram → Notifications), otherwise the notification has no text.
- [ ] In Sniff, Telegram is in the list of watched apps (it is by default).
- [ ] Prepare the messages to paste: `ape now <danger mint>` and a message with the pump.fun link.

### Emulator shortcuts
```
# share a link to Sniff (scene 6)
adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "check https://pump.fun/coin/<mint>"
# post a chat-like notification (debug builds only: the release APK ignores notifications posted by adb; prefer the live demo)
adb shell cmd notification post -S bigtext -t "Alpha Calls" sniff_test "ape now <mint>"
```

### Post-production
- [ ] Total length ≤ 2:45 (hard limit 3:00), including the end card.
- [ ] Captions **burned in**.
- [ ] "Data provided by CoinGecko" visible whenever CoinGecko data is on screen (it is part of the UI; do not crop it out).
- [ ] No CoinGecko / Solana logos added in editing; name them in text only.
- [ ] No claims in the voiceover that the shipped build does not do.
- [ ] Upload (YouTube unlisted or similar), put the link in the README ("Demo video"), on the website and in the submission form.
- [ ] Optional dApp Store preview video (`.mp4`, ≤ 30 MB), then update the "Preview video" row in [`dapp-store.md`](dapp-store.md) (line 49).
