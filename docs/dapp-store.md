# Publishing Sniff on the Solana dApp Store

How to put Sniff (`app.sniff`) on the Solana dApp Store. The listing assets and texts are in
[`publishing/`](../publishing/). The steps that need a wallet, identity verification or SOL are
left to the owner.

Checked against the Solana Mobile docs on 10 Dec 2026:
[Submit a New App](https://docs.solanamobile.com/dapp-store/submit-new-app),
[Listing Page Guidelines](https://docs.solanamobile.com/dapp-store/listing-page-guidelines),
[Build and Sign an APK](https://docs.solanamobile.com/dapp-store/build-and-sign-an-apk),
[dApp Publishing CLI](https://docs.solanamobile.com/dapp-store/publishing-cli),
[Submit an Update](https://docs.solanamobile.com/dapp-store/submit-an-update),
[Publisher Policy](https://legal.solanamobile.com/publisher-policy-web).

## How publishing works now

Publishing moved to the **Publisher Portal** (https://publish.solanamobile.com):

- You create the publisher profile, pass KYC (individual) or KYB (company), and connect a
  **publisher wallet** in the portal. There is no separate Publisher NFT any more (the CLI dropped
  it in 0.12.0).
- You enter the app details in the portal. Saving them mints the **App NFT** (one wallet
  transaction).
- Each version is a **release** published on-chain from the portal ("Releases → New Version"), or
  from the CLI.
- The CLI `@solana-mobile/dapp-store-cli` is now only a release uploader:
  `dapp-store --apk-file <apk> --keypair <keypair.json> --whats-new "<text>"`. It needs a portal
  API key and an app that already exists in the portal. The old `init` / `create publisher|app|release`
  / `publish submit` commands and the `config.yaml` they read are no longer part of the CLI.

[`publishing/config.yaml`](../publishing/config.yaml) keeps the old `config.yaml` layout because it
puts every listing field in one place: name, descriptions, "What's new", URLs, media paths, locales
and reviewer testing instructions. Copy from it into the portal.

## What is ready

| Item | Where | Status |
|---|---|---|
| App name, short and long description, What's new, Seeker features | `publishing/config.yaml` → `release.catalog.en-US` | ready (short description is 29 characters; the limit is 30 in the old CLI and 50 in the portal) |
| Package name | `app.sniff` | matches `applicationId`. It **cannot be changed** after the App NFT is minted |
| Website | https://magurin.github.io/sniff/ | public, HTTPS |
| Privacy policy | https://magurin.github.io/sniff/privacy.html | public, HTTPS |
| Terms of use | https://magurin.github.io/sniff/terms.html | public, HTTPS |
| Public support channel | https://github.com/Magurin/sniff/issues | linked from the website footer and in the reviewer notes |
| App icon | `docs/brand/icon-512.png` | 512×512, opaque (no alpha channel), as required |
| Banner | `docs/brand/banner-1200x600.png` | 1200×600, as required |
| Screenshots | `publishing/media/screenshot-1…6-*.png` | 6 images (4–8 required), all 1080×1920 (9:16), 100–470 KB each (limit 3 MB). Rebuild with `publishing/make-media.ps1` |
| Feature graphic | not made | optional (1200×1200), only for Editor's Choice |
| Preview video | not made | optional (`.mp4`, ≤ 30 MB, 1080p recommended) |
| Reviewer testing instructions | `config.yaml` → `testing_instructions` | ready: onboarding → live demo, other capture paths, why Notification access is needed |
| Locales | `config.yaml` → `android_details.locales: [en-US]` | the UI is English only (see "Locales" below) |
| Release APK | `android/app/build/outputs/apk/release/app-release.apk` | built by the owner, signed with the release key (below) |

## Owner steps

### 0. What it costs

- **No store fee and no revenue share.** Solana Mobile takes no cut of purchases or subscriptions.
- **SOL for wallet transactions only.** Minting the App NFT and publishing each release costs
  network fees plus rent for the new on-chain accounts. The docs give no exact figure; community
  guides say about **0.2 SOL** for a first submission. Put **0.2–0.3 SOL** in the publisher wallet.
  Each later release costs a small part of that.
- **Asset storage.** Uploads go to Cloudflare R2 by default (no SOL). If you switch storage to
  ArDrive in Settings → Preferences, the upload is paid separately.
- **Identity verification (KYC/KYB)** is part of the portal flow. The docs do not mention a fee.

### 1. Build and sign the release APK

The store accepts only a **signed release APK**: no debug builds, no AAB, `arm64-v8a` required
(Sniff ships `arm64-v8a` + `x86_64`), at most 2 GB.

```bash
cd android
# android/keystore.properties (git-ignored) must point to the release keystore:
#   storeFile=sniff-release.jks
#   storePassword=...
#   keyAlias=...
#   keyPassword=...
./gradlew :app:assembleRelease
"$ANDROID_HOME/build-tools/37.0.0/apksigner" verify --print-certs app/build/outputs/apk/release/app-release.apk
"$ANDROID_HOME/build-tools/37.0.0/aapt2" dump badging app/build/outputs/apk/release/app-release.apk | head -5
```

`apksigner` must print your release certificate, not "Android Debug". `aapt2` must show
`package: name='app.sniff' versionCode='3' versionName='0.3.0'` (or later).

**Signing key, read this before you submit:**

- `android/sniff-release.jks` and its passwords are the app's identity on the dApp Store. **Every
  update must be signed with the same key.** If you lose the keystore or its passwords, you can
  never update the listing. You would have to publish a new app under a new package name.
- Keep at least two offline backups, for example an encrypted USB stick and a password manager
  attachment, and keep the passwords apart from the file. Never commit it: `*.jks`, `*.keystore`
  and `keystore.properties` are already git-ignored.
- If Sniff ever goes to Google Play, the dApp Store requires a **different** key there. One key
  cannot be used for both stores.
- Raise `versionCode` (and `versionName`) in `android/app/build.gradle.kts` for every release.

### 2. Publisher account (once)

1. Use a desktop browser with a Solana extension wallet (Phantom, Solflare). Create a **new wallet
   used only for publishing**, fund it with 0.2–0.3 SOL, and back up its seed phrase. Every future
   release of Sniff must be approved by this wallet. If you lose it, you lose the listing.
2. Sign up at https://publish.solanamobile.com (email, name, password, email code).
3. Create the publisher profile: individual or organization, name, website
   `https://magurin.github.io/sniff/`.
4. Complete KYC/KYB. You cannot add a dApp until it is approved. If it gets stuck, take the
   Developer role in the Solana Mobile Discord `#developer` channel and open a "KYC/KYB
   Verification Issue" ticket in `#dev-answers`.
5. Click **Connect Wallet** and connect the publishing wallet.

### 3. Add the dApp (mints the App NFT)

Fill in from `publishing/config.yaml`:

| Portal field | Value |
|---|---|
| Package name | `app.sniff` (exact, case-sensitive, permanent) |
| App name | `Sniff` |
| App website | `https://magurin.github.io/sniff/` |
| Support email / contact email | a project mailbox you create for this. Do not use a personal address; the public support link stays GitHub issues |
| Terms of use | `https://magurin.github.io/sniff/terms.html` |
| Privacy policy | `https://magurin.github.io/sniff/privacy.html` |
| Short / long description | `release.catalog.en-US.short_description` / `long_description` |
| Icon | `docs/brand/icon-512.png` |
| Banner | `docs/brand/banner-1200x600.png` |
| Screenshots, in this order | `publishing/media/screenshot-1-notification-heads-up.png` … `screenshot-6-watchlist.png` |
| Testing instructions (if asked) | `solana_mobile_dapp_publisher_portal.testing_instructions` |

Click **Save** and approve the wallet transaction. That mints the App NFT. "Save and continue
later" keeps a draft without minting.

### 4. Submit the first release

**Portal:** Releases → **New Version** → upload `app-release.apk` (or give its URL, for example the
GitHub Release asset) → paste `new_in_version` into **What's New** → **Submit** → approve **every**
wallet prompt. If you skip one, the submission does not complete.

**CLI (alternative, also for later updates):**

```bash
npm install -g @solana-mobile/dapp-store-cli
# API key: https://publish.solanamobile.com/dashboard/settings/api-keys
export DAPP_STORE_API_KEY=<your portal API key>
dapp-store \
  --apk-file ../android/app/build/outputs/apk/release/app-release.apk \
  --keypair <your publisher keypair path> \
  --whats-new "First dApp Store release (0.3.0)."
```

`--keypair` is a Solana CLI keypair file (JSON) for the **publisher wallet**. Generate or export it
yourself, keep it outside the repository, and never commit it. The CLI finds the app by the APK's
package name.

### 5. Review

- The release shows "In Review". The result is emailed from
  `publishersupport@dappstore.solanamobile.com`: usually 3–4 business days for a new app and 1–2
  for an update.
- No answer after 5 business days: post an "App Review Inquiry" in Discord `#dev-answers`.
- Common rejection reasons are an unreachable or off-topic website and broken or non-public
  privacy and terms links. Open all three URLs in a private window just before you submit.

### 6. Updates

Raise `versionCode` and `versionName`, build and sign with **the same key**, then submit a new
version (portal or CLI) with a What's New text. To change only the listing (texts, screenshots),
use Store Listing → publish. That creates a release with the same APK and goes through review too.

## Store policy checklist

| Topic | Sniff | Status |
|---|---|---|
| Publisher website, privacy, terms on public HTTPS pages | GitHub Pages site with all three | ✅ |
| Privacy policy describes collection, use, sharing | `privacy.html`: what leaves the phone (token address, install id, vote signatures, swap transactions), Cloudflare logs, Jupiter, Solana RPC | ✅ (see the ML Kit note under risks) |
| Data minimization for sensitive data | notification text is scanned on the device and dropped; only the extracted address is sent | ✅ |
| Consent, and respecting a refusal | notification access, notifications and camera are optional; the app works without them; Skip in onboarding | ✅ |
| Users can delete their data | local data: Settings → Clear history, or uninstall. Server-side votes: no in-app deletion | ⚠️ see risks |
| No deceptive claims | verdicts never say "safe"; "No red flags is not a guarantee"; "not financial advice" in onboarding, Settings, the listing and the terms | ✅ |
| Crypto trading | swaps go through Jupiter, signed in the user's own wallet; Sniff never holds funds or keys; pre-sign checks and simulation; no leverage, no custody, no fees taken by Sniff | ✅. Keep the "not financial advice" wording in the listing |
| Third-party brand use | "Data provided by CoinGecko" with a link; "not affiliated with CoinGecko, Solana Mobile or Jupiter" in the README, listing and site | ✅ |
| Seed vault / privileged permissions | none requested | ✅ |
| Ads / disruptive notifications | no ads. Alerts only for checked tokens from allow-listed apps; "Alert only on Danger and Caution" in Settings; Mute per app | ✅ |
| Release build | signed release APK, minified, `debuggable` off, cleartext traffic off in release | ✅ (owner builds it) |

### Permission justifications (for reviewers)

| Permission / component | Why | Runtime prompt |
|---|---|---|
| Notification access (`NotificationListenerService` `.capture.SniffNotificationListener`, bound with `BIND_NOTIFICATION_LISTENER_SERVICE`) | Catch token addresses in chat notifications as they arrive. Reads only apps on a user-editable allow-list (Telegram, X, Discord, WhatsApp, Signal, common browsers). The text is scanned on the device and discarded, never uploaded, stored or logged; only the extracted address goes to the backend. Optional. | the user enables it in Android Settings, from onboarding or Settings ("Open settings") |
| `POST_NOTIFICATIONS` | verdict alerts (heads-up for Danger and Caution) and the live demo | Android 13+ dialog |
| `CAMERA` | QR scanner only, on-device ML Kit barcode scanning. `uses-feature camera required=false` | runtime dialog when the scanner opens |
| `INTERNET`, `ACCESS_NETWORK_STATE` | backend calls; offline banner | none |
| `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE` | added by WorkManager for the hourly watchlist re-check | none |
| `app.sniff.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | signature-level permission AndroidX adds for receivers registered at runtime | none |
| Quick Settings tile (`BIND_QUICK_SETTINGS_TILE`) | "Sniff clipboard" tile: check the copied address | none |
| Share target, `PROCESS_TEXT` | "Sniff it" in the share sheet and in the text-selection menu | none |

## Manifest and Android policy review

Checked against the merged release manifest (`processReleaseMainManifest`, v0.3.0):

- **SDK levels:** `minSdk 26`, `targetSdk 37`, `compileSdk 37`. That is the newest platform, so no
  target-SDK requirement applies.
- **Permissions:** the ones listed above. No `QUERY_ALL_PACKAGES`, no SMS, call log, location,
  storage or accessibility service. Package visibility is limited to the `solana-wallet:` scheme
  (`<queries>`), which the Mobile Wallet Adapter needs.
- **Exported components** (all intentional):
  - `MainActivity` (launcher).
  - `capture.ShareReceiverActivity` (`SEND` text/image, `PROCESS_TEXT`). It treats incoming data as
    untrusted text. Internal actions only work through the non-exported alias
    `capture.InternalCaptureActivity`.
  - `capture.SniffNotificationListener`, protected by `BIND_NOTIFICATION_LISTENER_SERVICE`.
  - `capture.ClipboardTileService`, protected by `BIND_QUICK_SETTINGS_TILE`.
  - From libraries: WorkManager `SystemJobService` (`BIND_JOB_SERVICE`), and WorkManager
    `DiagnosticsReceiver` and `ProfileInstallReceiver`, both protected by `DUMP`, a system-only
    permission.
  - Everything else is `exported="false"`. That includes `notify.AlertActionReceiver` and the
    `FileProvider` (`grantUriPermissions` only for rendered share cards under `cache/share/`).
- **Foreground services:** Sniff starts none. WorkManager declares `SystemForegroundService`
  without a `foregroundServiceType` and adds the `FOREGROUND_SERVICE` permission. That is only a
  problem if a worker calls `setForeground`, and none does: the watchlist worker is a normal
  periodic job. No change needed. If a worker ever needs a foreground service, it must declare a
  type (`dataSync`) and the matching `FOREGROUND_SERVICE_DATA_SYNC` permission.
- **Backups:** `allowBackup=false`, with data-extraction rules that exclude everything.
- **Network:** release config blocks cleartext. Only the debug variant allows `127.0.0.1`.
- **Labels:** the notification listener shows as "Sniff token alerts" and the tile as "Sniff
  clipboard". The share target and the text-selection entry show as "Sniff it". No component
  needs an `android:description`: Android's notification-access screen shows only the label and
  its own warning text.

### Risks found (not fixed in code)

1. **ML Kit telemetry vs. "no analytics trackers".** The bundled ML Kit libraries (text
   recognition, barcode scanning) bring Google's `datatransport` components. ML Kit can send
   anonymous usage and performance metrics (API name, latency, model info; no images or
   recognized text) to Google. The privacy policy says "no analytics trackers" and does not
   name Google/ML Kit. Suggested addition to `privacy.html` under on-device processing:
   *"Text recognition and QR scanning use Google ML Kit on the device. Images and recognized
   text never leave the phone; ML Kit may send Google anonymous diagnostics about the feature's
   performance."*
2. **Deleting server-side data.** The Publisher Policy asks that users can delete their data.
   Sniff has no accounts. Votes are stored per wallet (wallet address, signature, token) and have
   no deletion path. Suggested fix: add a line to `privacy.html` such as "To delete your votes,
   open an issue or contact … with the wallet address; we delete them within 30 days". Or add a
   signed "delete my votes" endpoint later.
3. **Notification access is a sensitive permission.** Reviewers may ask about it. The answer is
   in `testing_instructions`, onboarding ("Android shows a strong warning here: Sniff only looks
   for addresses, and the message text stays on your phone") and the privacy policy. Do not
   widen the default allow-list beyond chat apps and browsers.
4. **Named tokens in screenshots.** The store screenshots show a real token ("Tiger Kumar") rated
   Danger. That is the app's normal output and is labelled as data, but if a reviewer objects,
   regenerate the screenshots on a fixture or a clearly dead token.
5. **Trading.** Buying and selling through Jupiter is non-custodial and signed in the user's
   wallet, so no financial-services licence documentation should apply. Keep the "not financial
   advice" wording and never market the verdict as a "safe to buy" signal.
6. **Locales.** The UI is English only, but AndroidX, ML Kit and other libraries ship translated
   resources, so the v0.3.0 APK claims 86 locales (`aapt2 dump badging`). The old CLI warned that such a release "may be
   rejected" and took a `locales` override, which `config.yaml` sets to `en-US`. With the portal,
   if the listing shows many languages, add
   `androidResources { localeFilters += listOf("en") }` to `android/app/build.gradle.kts`. That
   also shrinks the APK.
7. **The publisher wallet and the signing key are single points of failure.** Back both up before
   the first submission (see above).

## Re-generating the screenshots

`docs/screenshots/` holds the 1080×2400 captures that the README uses. The store needs every
preview in one 9:16 or 16:9 size, so `publishing/make-media.ps1` scales each chosen capture to
1920 px high and centres it on a 1080×1920 canvas filled with the app background (no cropping):

```powershell
powershell -ExecutionPolicy Bypass -File publishing/make-media.ps1
```

It needs only Windows' built-in System.Drawing. To change the selection or order, edit `$shots`
in the script and the `release.media` list in `config.yaml`.
