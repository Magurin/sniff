Sniff is a native Android app for the Solana Seeker that turns any Solana token address on your phone (a chat notification, a shared link or screenshot, the clipboard, a QR code) into a plain-English verdict (Danger, Caution, No red flags) built on CoinGecko on-chain data, with the facts behind it.

**Install:** Android 8.0+ (Seeker or any arm64/x86_64 device), allow installs from this source.

**Judge quick test (60 seconds)**, no crypto chats, account or funds needed:

1. Install the APK below and open Sniff.
2. Go through onboarding (four steps, no wallet) and tap **Show me a live check** on the last one.
3. Within seconds a heads-up **Danger · $SYM** alert pops up for a real risky new Solana token (Caution when it finds less; verdicts follow the market), with **Full report** and **Vote**.
4. Tap **See why**: the verdict sheet shows the top red flags, each with its value and why it matters, and a link to the rest in the full report; on Danger the actions are **Vote scam**, **Warn your chat** and **Buy anyway**.
5. Type `bonk` in the home field: the real Bonk comes first; copies that reuse its ticker or name are labelled **Look-alike of $Bonk**, or **Not the real $Bonk** when their own quick check found no red flags (both in the warning colour).
6. Optional: tap **Vote scam** (or **Vote** on the alert), connect a wallet (Seeker wallet, Phantom or Solflare; on an emulator, Solana Mobile's mock wallet) and sign. A vote is a signed message: no transaction, no SOL needed.

**Links:** [README](https://github.com/Magurin/sniff#readme) · demo video: <video link>

**What's new in 0.5.1**
- Search puts the real token first: the CoinGecko-listed exact match ranks above copies that claim huge reserves, and fakes go last.
- Copies that borrow a famous name are labelled even with a different ticker; a copy with no red flags of its own reads **Not the real $Bonk**, in the same warning colour.
- Tiles show the verdict's price, 24h change and pool, so a dead copy no longer shows a big gain next to "price down 100%".
- Holder signals tell one story, and a nearly empty pool leads with "Almost no liquidity: $X left to sell into".
- The sheet's link names what it hides ("+2 more red flags"), and "No major red flags" verdicts say what the minor flag or note is.
- The live demo leads with a risky token that is still trading, not one that is already dead.

<!-- owner: check the lines below against the build you attach before running gh release edit -->
Backend 0.5.1. Backtest re-graded on the same recorded answers: 104/110, no level changed.

APK signed with the release key (certificate SHA-256 `7ebe603076aa20e54c631d5825075b4066cc22e78f2fd80daeb90a6d633b24ec`); installs over 0.4.x and 0.5.0.
File SHA-256: `74519ba7b3f7f54d67e1473f49ded53dc7ff718699c3e54b47e45c91c0f27cb6`

Data provided by CoinGecko.
