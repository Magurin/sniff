# Sniff demo video: storyboard (≤ 2:45)

Written against 0.5.1 (later builds look the same unless noted). Hard limit for the submission is 3:00; this script aims for **2:45** so there is slack for the end card. It must show the **wallet flow** (connect + sign). Voiceover is English, about 140 words per minute; the script is about 270 words (just under 2 minutes of speech), which leaves room for pauses and on-screen moments.

Judging criteria referenced below:
**U** usefulness for a specific user · **CG** depth of CoinGecko data · **EX** execution · **SOL** Solana integration · **DD** design and demo · **PH** only makes sense on a phone · **B** bonus (Seeker Genesis Token, SKR, dApp Store readiness).

> Before recording, check every scene against the build being filmed. If a step does not work on the recording device (for example a buy that does not land), cut the scene at the last step that works and give the time to the verdict sheet or the token screen. Never show a flow that is faked, and never say something the build does not do.

## Storyboard

On-screen strings in **bold** are the exact labels in the app.

| # | Time | On screen | Voiceover (EN) | Criteria |
|---|---|---|---|---|
| 1 | 0:00–0:08 | Cold open: a chat app (Telegram) is open. A heads-up alert drops in: **Danger · $SYM**, the headline (e.g. "2,144 buyers but only 143 sellers in 24h"), actions **Full report** · **Vote** · **Mute Telegram**. Pull it down to expand: the next red flags and "From Telegram · Data: CoinGecko" on the last line. No Telegram on the phone: use the alert from scene 3 here and cut back to it later. | "Someone in your chat says 'ape now'. Before you even open the message, Sniff has checked the token." | U, PH, CG |
| 2 | 0:08–0:24 | Fresh install, fast cuts through the four onboarding steps: **Welcome** (**Get started**) → what chat alerts do and what leaves the phone → turn on chat alerts (**Open settings** for notification access, **Allow notifications**) → last step, tap **Show me a live check**. There is no wallet step. | "Memecoin traders get dozens of addresses a day. Sniff reads only the chats you pick, finds the token address on the phone, and sends nothing but that address." | U, DD, PH |
| 3 | 0:24–0:40 | Home screen, live demo card: a made-up message in "Alpha calls · simulated chat" with a real address of a **risky new token**; the steps tick (**A chat message arrives**, **Sniff finds the token address**, **Checking CoinGecko on-chain data**); a heads-up **Danger · $SYM** alert pops up at the top with **Full report** and **Vote**. Tap **See why**. | "No crypto chat on your phone? The live check runs a real new Solana token through the same pipeline as a real notification. Danger, in a couple of seconds." | U, CG, EX |
| 4 | 0:40–0:56 | The verdict sheet slides up and fits on one screen: **DANGER** with the red-flag count (e.g. "8 red flags") and the headline, the first two red flags with their values and why they matter, a link to the rest (e.g. "+6 more red flags"; "+N more checks" when notes are hidden too), "Selling $1k now would cost about …", price and liquidity on one line. On Danger the actions are **Vote scam** and **Warn your chat** (primary, red) side by side, **Full report**, and a quiet **Buy anyway** link. Tap **Warn your chat** → the verdict card in the Android share sheet. | "Not a black-box score: the top red flags with their numbers, why they matter, and what selling would cost. Sniff never says 'safe'. On Danger, the red button warns your chat." | CG, U, DD |
| 5 | 0:56–1:16 | Tap the search icon on home: the empty search offers **Try** chips **bonk** · **jup** · **SKR**. Tap **bonk**. The real Bonk is first with **NO RED FLAGS**; each copy carries its own level, and copies that reuse Bonk's ticker or name are labelled **Look-alike of $Bonk** (**Not the real $Bonk** when their own quick check found no red flags; both in the warning colour). Open the Danger or Caution copy picked in the checklist: the token screen leads with the verdict, then its red flags, among them the row **Borrows a famous name** with **BONK** on the right. Scroll once: passed checks → **Cost to sell** → **Community** → price chart. | "Search by ticker: the real token comes first and the copycats are labelled. Open one and Sniff says it borrows Bonk's name, then shows the rest of the evidence, what selling costs and how the community voted." | CG, U |
| 6 | 1:16–1:26 | In Telegram or a browser, long-press a pump.fun link → **Share** → **Sniff it**. The verdict sheet opens **over that app**; the chat is still behind it. | "Already in a chat? Share the link to Sniff. The verdict opens on top of the app you are in." | PH, U, DD |
| 7 | 1:26–1:44 | On the Danger token, **Vote scam** → **Connect wallet** → the wallet's connect dialog (Sniff name and icon) → approve → **Sign in your wallet**: the wallet shows the readable "Sniff vote" message → approve → vote counted. With a Genesis Token wallet: **Counted as Seeker verified**. | "Agree? Vote scam. It is a signed message: free, no transaction, works with an empty wallet. Seeker Genesis Token holders are counted separately, one device one vote." | SOL, B, EX |
| 8 | 1:44–2:10 | On a **NO RED FLAGS** token, **Buy** → **Pay with** SOL or **SKR** (SKR is selectable only when the wallet holds some) → preset (0.01 SOL or 100 SKR) → quote: "You get ≈ X", "at least Y", price impact, route, fee, and the pre-sign line **Simulated on Solana: spends your SOL amount plus fees, gets at least the minimum $SYM** (paid with SKR: "spends only the SKR you chose and SOL for fees, …"). Tap **Buy for …** → **Confirm in your wallet** → sign → **View on Solscan** and **Added to your watchlist: Sniff re-checks it in the background**. If the RPC cannot simulate, the line reads **Basic checks passed; simulation unavailable**: film it as is or retake. | "Like what you see? Buy with SOL or SKR through Jupiter. Before your wallet opens, Sniff decodes the transaction and dry-runs it on Solana, and shows the worst case you can get." | SOL, B, U, EX |
| 9 | 2:10–2:30 | **My wallet**: holdings with verdicts, risky first, the `.skr` name, the **Seeker verified** badge and the SKR balance; tap the badge for the perks (votes count as Seeker-verified, watchlist re-checked every 30 minutes instead of 60). Then the Android home screen: the **Sniff watch** widget with watched tokens, levels and a "worse" marker. | "My wallet checks what you already hold. Seeker owners get a verified badge, their SKR, and faster watchlist checks. And the Sniff watch widget keeps your tokens on the home screen." | B, U, PH |
| 10 | 2:30–2:42 | End card: **Sniff** icon, "Data provided by CoinGecko", repo URL, "Built for Solana Seeker". | "Sniff. Every token address on your phone, checked in a second. Data by CoinGecko, built for Seeker." | DD, B |

Coverage check: U (1–6, 8, 9) · CG (1, 3, 4, 5) · EX (3, 7, 8) · SOL (7, 8) · DD (2, 4, 6, 10) · PH (1, 2, 6, 9) · B (7, 8, 9, 10).

Scenes you can cut if the take runs long: 6 (share over another app; scene 4 already shows the sheet), then the widget half of scene 9.

## Pre-recording checklist (do this right before filming)

- [ ] **Check the tokens on screen for offensive names and images.** The live demo's first token and the "New on Solana" list are random new pools, picked live. Open Sniff, look at the home screen's "New on Solana" list and run the live demo once **before** you start recording. If a name or logo is offensive or a slur, do not film it.
- [ ] **Avoid a bad token in the demo rotation.** The demo goes: risky new token → WIF → BONK → around again, and **Next token** steps through it. If the risky token is bad, wait a few minutes for the "New on Solana" list to change (it is cached for about two minutes) and check again; if it stays bad, film scene 3 without pressing **Next token** on camera and cut away from the home screen list.
- [ ] Check the search results for "bonk" the same way (look-alikes are random tokens too), and pick the copy you will open in scene 5: a Danger or Caution copy whose token screen lists **Borrows a famous name** · **BONK** among its red flags, near the top of the list if possible. On an older copy with a deep pool the same check is only a note under passed checks, which does not make the point; tokens established in their own right are not flagged at all.
- [ ] Check that each verdict you plan to show is still what the script says (verdicts follow the market): the demo token is **DANGER**, the buy token is **NO RED FLAGS**.
- [ ] Captions ready to **burn in** (many judges watch muted).

## Preparation

### Device and build
- [ ] Record on a real Solana Seeker if possible (Seeker wallet, Genesis Token, real Telegram notifications). Fallback: an emulator with a mock wallet (see "Wallets").
- [ ] Install the **release APK from the GitHub Release**, not a debug build, on a clean install (clear app data first so onboarding shows).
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
# post a chat-like notification (Sniff reads only apps on its allow-list, so prefer the live demo)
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
