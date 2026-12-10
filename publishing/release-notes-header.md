Sniff is a native Android app for the Solana Seeker that turns any Solana token address on your phone (a chat notification, a shared link or screenshot, the clipboard, a QR code) into a plain-English verdict (Danger, Caution, No red flags) built on CoinGecko on-chain data, with the facts behind it.

**Install:** Android 8.0+ (Seeker or any arm64/x86_64 device), allow installs from this source. On Android 13 or later an APK installed from a browser or file manager cannot get notification access straight away: the "Sniff token alerts" switch is greyed out. Tap it once (Android says "Restricted setting"), then open Settings > Apps > Sniff > three-dot menu (top right) > Allow restricted settings, confirm, go back and turn the switch on. Not needed after `adb install`. The live check, share, paste and search work without it.

**Judge quick test (60 seconds)**, no crypto chats, account or funds needed:

1. Install the APK below and open Sniff.
2. Go through onboarding (four steps, no wallet) and tap **Show me a live check** on the last one.
3. Within seconds a heads-up **Danger · $SYM** alert pops up for a real risky new Solana token (Caution when it finds less; verdicts follow the market), with **Full report** and **Vote**. If the first alert is a quiet "No red flags · $WIF" (the new-token list was still loading), tap **Next token** until a Danger alert comes up.
4. Tap **See why**: the verdict sheet shows the top red flags with their values, why the first one matters, and a link to the rest; on Danger the actions are **Vote scam**, **Warn your chat** and **Buy anyway**.
5. Type `bonk` in the home field: the real Bonk comes first; copies that reuse its ticker or name are labelled **Look-alike of $Bonk**, or **Not the real $Bonk** when their own quick check found no red flags (both in the warning colour).
6. Optional: tap **Vote scam** (on a Caution token or on the alert the button is **Vote**: pick **Scam** in the panel), tap **Connect wallet** and approve (Seeker wallet, Phantom or Solflare; on an emulator, Solana Mobile's mock wallet), then tap the red **Vote scam** and approve the message. A vote is a signed message: no transaction, no SOL needed.

**Links:** [README](https://github.com/Magurin/sniff#readme) · [website](https://magurin.github.io/sniff/) · demo video: coming soon

**What's new in 0.5.2**
- A token that is not established and jumps hundreds of percent in a day is now at least **Caution**, and a young pool's passed check reads "Pool under a week old" instead of "Established pool".
- Red-flag values are counts, not ratios: "Few sellers 26/1,970", "Few distinct buyers 12/wallet", "Top traders still holding 5/5".
- Passed checks no longer overclaim: "Fair liquidity" below $250k, "Moderate exit cost" from 1%, "Below its 7-day peak" after a big fall.
- If a CoinGecko call fails during the full check, the verdict is marked as partial and re-checked within seconds instead of being served as complete.
- The Danger sheet puts "+N more red flags" right under the shown ones, in the Danger colour; onboarding names the apps whose notifications are read.
- The watchlist re-checks lists of 20-50 tokens in the background without stalling; search grades the look-alikes first.

Backend 0.5.2. Backtest re-graded on the same recorded answers: 104/110, no level changed.

APK signed with the release key (certificate SHA-256 `7ebe603076aa20e54c631d5825075b4066cc22e78f2fd80daeb90a6d633b24ec`); installs over 0.4.x and 0.5.x.
File SHA-256: `8bd51275c34d504bf07146cc2cc30e33738c49d9f962b50cc726604a5042bae8`

Data provided by CoinGecko.
