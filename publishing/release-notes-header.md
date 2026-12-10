Sniff is a native Android app for the Solana Seeker that turns any Solana token address on your phone (a chat notification, a shared link or screenshot, the clipboard, a QR code) into a plain-English verdict (Danger, Caution, No red flags) built on CoinGecko on-chain data, with the facts behind it.

**Install:** Android 8.0+ (Seeker or any arm64/x86_64 device), allow installs from this source. On Android 13 or later an APK installed from a browser or file manager cannot get notification access straight away: the "Sniff token alerts" switch is greyed out. Tap it once (Android says "Restricted setting"), then open Settings > Apps > Sniff > three-dot menu (top right) > Allow restricted settings, confirm, go back and turn the switch on. Not needed after `adb install`. The live check, share, paste and search work without it.

**Judge quick test (60 seconds)**, no crypto chats, account or funds needed:

1. Install the APK below and open Sniff.
2. Go through onboarding (four steps, no wallet) and tap **Show me a live check** on the last one.
3. Within seconds a heads-up **Danger · $SYM** alert pops up for a real risky new Solana token (Caution when it finds less; verdicts follow the market), with **Full report** and **Vote**. If the first alert is a quiet "No red flags · $WIF" (the new-token list did not load within 8 seconds, or holds no risky token right now), tap **Next token**: the risky token comes next as soon as one is known.
4. Tap **See why**: the verdict sheet shows the top red flags with their values, why the first one matters, and a link to the rest; on Danger the actions are **Vote scam**, **Warn your chat** and **Buy anyway**.
5. Type `bonk` in the home field: the real Bonk comes first; copies that reuse its ticker or name are labelled **Look-alike of $Bonk**, or **Not the real $Bonk** when their own quick check found no red flags (both in the warning colour).
6. Optional: tap **Vote scam** (on a Caution token or on the alert the button is **Vote**: pick **Scam** in the panel), tap **Connect wallet** and approve (Seeker wallet, Phantom or Solflare; on an emulator, Solana Mobile's mock wallet), then tap the red **Vote scam** and approve the message. A vote is a signed message: no transaction, no SOL needed.

**Links:** [README](https://github.com/Magurin/sniff#readme) · [website](https://magurin.github.io/sniff/) · demo video: coming soon

**What's new in 0.5.3**
- Search no longer shows a fake-reserve copy with the liquidity its pool claims: every result shows what its pool can really pay out (a copy claiming $211M shows $30) and such copies go to the bottom. Searches for short words such as `sol` or `pump` now answer within about 9 seconds instead of failing; badges still missing fill in when the search is repeated half a minute later.
- Wrapped SOL, USDC and USDT are no longer flagged for the odd pools CoinGecko lists under them, and a verified token is not marked down for its mint authority just because CoinGecko's record of it could not be read for a moment.
- A crash within the last hour is a red flag ("Price -76% in 1 hour"), even while the token is still up on the day. A token that has left its launchpad for PumpSwap, Raydium, Orca or Meteora DLMM no longer reads "Still on a bonding curve".
- Checks say what the numbers show: a warning with hundreds of sellers reads "Fewer sellers than buyers" instead of "Few sellers", "Many buys per wallet" replaces "Few distinct buyers", and a holder count that fell by a fifth over the week reads "Holders declining", not "stable".
- Live check: the first run waits for the risky new token (up to 8 seconds) and shows it first; after a connection, rate-limit or CoinGecko failure, **Try again** checks the same token again.
- Full report: when the full check does not load, a row under the verdict says so and retries on tap ("Full check didn't load (Can't reach Sniff). Tap to retry").
- Fixes: tapping the back arrow twice no longer leaves a blank screen; big moves read "+411,057%" instead of "+411057.3%"; links wrapped inside other links (percent-encoded) are recognised; onboarding says what to do when Android greys out the notification-access switch ("Allow restricted settings").

Backend 0.5.3. Backtest re-graded on the same recorded answers: 104/110, no level changed.

APK signed with the release key (certificate SHA-256 `7ebe603076aa20e54c631d5825075b4066cc22e78f2fd80daeb90a6d633b24ec`); installs over 0.4.x and 0.5.x.
File SHA-256: `e853ee6276f0d245eaa1cc9c5a71fb3aca1ff46e66342ff0f97cd5444bdfbc4c`

Data provided by CoinGecko.
