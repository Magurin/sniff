# Sniff — план end-to-end разработки для агентов

Рабочее название продукта — **Sniff** («Shazam» в названии и в текстах приложения использовать нельзя: чужая марка). Название и `applicationId` можно сменить одной заменой до первого релиза, после публикации в dApp Store — уже нельзя.

Хакатон: Long Tail, трек «Seeker Mobile Apps with Coingecko Data».
**Дедлайн сабмита: 15 декабря 2026, 23:59 UTC. Внутренний дедлайн: 15 декабря, 18:00 UTC.**

---

## 0. Как пользоваться этим файлом

- **Ведущий агент** (основная сессия) владеет этим планом, контрактами и общими файлами, запускает потоки, принимает их работу на «воротах» и один работает с эмулятором.
- **Исполнитель потока** читает разделы 1–6 и 12 целиком, затем свой бриф в разделе 7. Всё, чего нет в его брифе, — не его задача.
- Пометка **[проверить]** означает: факт не подтверждён документацией, его нужно проверить руками, прежде чем на него опираться.
- Пометка **[человек]** означает: действие может выполнить только пользователь (аккаунты, ключи, формы, подтверждение установок).

---

## 1. Что строим

Нативное Android-приложение для Seeker. Адрес токена, попавший на телефон из любого источника, за 1–2 секунды превращается в объяснимый вердикт на данных CoinGecko, а из вердикта можно купить токен или проголосовать за него подписью кошелька.

**Пользователь:** трейдер мемкоинов, получающий адреса токенов в Telegram, X и Discord. Сейчас он вручную копирует адрес в бота или на сайт проверки.

**Пути захвата адреса:**

| Приоритет | Путь | Механизм Android |
|---|---|---|
| P0 | Входящее уведомление из мессенджера | `NotificationListenerService` |
| P0 | Меню «Поделиться» (текст, ссылка) | `ACTION_SEND` `text/plain` |
| P0 | Вставка адреса в приложении | буфер обмена, поле ввода |
| P1 | Скриншот через «Поделиться» | `ACTION_SEND` `image/*` + ML Kit OCR на устройстве |
| P2 | Выделение текста в любом приложении | `ACTION_PROCESS_TEXT` |
| P2 | QR-код | CameraX + ML Kit Barcode |
| P2 | Плитка быстрых настроек «Проверить буфер» | `TileService` + прозрачная Activity |

**Поверхности вердикта:** всплывающее уведомление → нижний лист поверх текущего приложения → полный экран токена → лента истории.

**Действия с кошельком:**
- Подключение через Seeker Connect или Mobile Wallet Adapter.
- Голос «scam / legit» — подпись сообщения, бесплатно, работает с пустым кошельком.
- Покупка токена за SOL через Jupiter — подпись транзакции.
- Голоса владельцев Seeker Genesis Token считаются отдельно: один токен устройства — один голос.

---

## 2. Жёсткие условия хакатона

Нарушение любого пункта снимает заявку с рассмотрения.

1. Нативный Android на базе официального шаблона (`npx solana-mobile@latest create`). Обёртки над вебом и PWA не принимаются.
2. Рабочий connect + sign через Mobile Wallet Adapter или Seeker Connect. Судьи ставят APK и проверяют сами.
3. Данные CoinGecko — ядро продукта. Атрибуция на каждом экране и в каждом уведомлении, где показаны данные (guide: brand.coingecko.com/resources/attribution-guide).
4. Ключ CoinGecko только в секретах бэкенда. Ни в APK, ни в репозитории, ни в истории git.
5. Шаблон с новым скином не считается.
6. Заявленные в README интеграции должны быть в коде. Никаких выдуманных результатов.
7. Работает на devnet или mainnet. **Мы на mainnet**: данные CoinGecko и Jupiter существуют только там.

**Состав сабмита:** публичный GitHub-репозиторий; APK по ссылке из README (GitHub Release); видео до 3 минут с wallet-флоу; README с установкой, `.env.example`, разделами «How Coingecko API is used» и «How Solana Mobile is used», 2–4 скриншотами.

**Критерии судей:** полезность для конкретного пользователя; глубина данных CoinGecko; исполнение; интеграция Solana; дизайн и демо; «имеет смысл только на телефоне». Бонус: SKR, Seeker Genesis Token, готовность к dApp Store.

---

## 3. Факты, проверенные на 9 декабря 2026

### 3.1. Машина разработки (Windows 11)

- Есть: Node 26.14, npm 11, pnpm 12, git 2.56, `gh` 2.106.
- Java установлена старая (не понимает `--version`) — нужен JDK 21.
- **Нет:** Android SDK, `adb`, эмулятора, Android Studio, `wrangler`.
- Диск `C:` заполнен на 94% (33 ГБ свободно), на `S:` свободно 529 ГБ. **SDK, образы эмулятора, AVD и кэш Gradle ставим на `S:`.**
- Папка `S:\seeker_hack` пуста и не является git-репозиторием.

### 3.2. Шаблон `kotlin-compose-minimal`

- Лежит в `solana-mobile/templates`, путь `mobile/kotlin-compose-minimal`. README у шаблона нет.
- `namespace` и `applicationId` = `com.kotlin_compose_minimal`; `minSdk 26`, `targetSdk 37`, `compileSdk 37`; Java 17.
- AGP 9.3.2, Kotlin 2.4.10, Gradle 9.7.1, Compose BOM 2026.08.00.
- Solana-зависимости: `com.solanamobile:seeker-connect:0.2.0`, `seeker-connect-compose:0.2.0`, `io.github.funkatronics:multimult:0.2.6`. Классического `mobile-wallet-adapter-clientlib-ktx` в шаблоне нет.
- HTTP-клиента и сериализации в шаблоне нет.
- Шаблон умеет: connect, `signMessages`, disconnect, восстановление сессии. Подписи транзакций и sign-in в нём нет.
- В конфиге `chain = "solana:devnet"` — меняем на `"solana:mainnet"` (проверено: это `DEFAULT_SEEKER_CHAIN` в seeker-connect 0.2.0).
- CLI без вопросов: `npx solana-mobile@latest create <name> --template kotlin-compose-minimal`. Флаги `--skip-git`, `--skip-install`.

### 3.3. Seeker Connect и MWA в Kotlin

- Seeker Connect: `SeekerConnect(SeekerConnectConfig(identity, chain), MwaSeekerLink(app), SharedPreferencesAuthorizationCache(app), dialogs)`; методы `restore`, `connect(host)`, `signIn`, `signMessages`, `signTransactions`, `signAndSendTransactions`, `transact`, `disconnect`. Ошибки — `SeekerConnectException` с `code` (`NO_WALLET_FOUND`, `ASSOCIATION_FAILED`, `AUTHORIZATION_DECLINED`, `REQUEST_DECLINED`, `SESSION_CLOSED`, `CANCELLED`, `WALLET_ERROR`).
- Сигнатуры (проверено по исходникам тега `v0.2.0` репозитория `solana-mobile/seeker-connect`, `android/seeker-connect-core/.../SeekerConnect.kt`; на эмуляторе вызваны `connect`, `signMessages`, `signTransactions`, `signAndSendTransactions`, `restore`; `signIn` не запускался):
  - `suspend fun signIn(host: H, payload: SeekerSignInPayload = SeekerSignInPayload()): SeekerSignInResult` — `SeekerSignInResult(address, publicKey, signedMessage, signature)`;
  - `suspend fun signMessages(host: H, addresses: List<String>, payloads: List<ByteArray>): List<ByteArray>` — возвращает **подписанный payload: сообщение + 64 байта подписи в конце**, а не голую подпись (проверено на эмуляторе, подпись сверена ed25519);
  - `suspend fun signTransactions(host: H, payloads: List<ByteArray>): List<ByteArray>` — подписанные байты транзакций;
  - `suspend fun signAndSendTransactions(host: H, payloads: List<ByteArray>, options: SeekerSignAndSendOptions? = null): List<ByteArray>` — сырые подписи;
  - `suspend fun <T> transact(host: H, block: suspend SeekerWallet.(StoredAuthorization) -> T): T` — несколько запросов за один запуск кошелька;
  - `H` на Android — `ComponentActivity`. `authorization: StateFlow<StoredAuthorization?>` пуст до вызова `restore()`. `StoredAuthorization.capabilities.features` содержит `"solana:signTransactions"`, если кошелёк его поддерживает.
- `chain` для mainnet — ровно `"solana:mainnet"` (константа `DEFAULT_SEEKER_CHAIN`).
- **Seeker Connect работает с mock-mwa-wallet на эмуляторе** (API 37, x86_64): connect, подпись сообщения, подпись транзакции, sign-and-send, восстановление сессии после перезапуска. Кошелёк не «сертифицированный», поэтому `walletAvailability()` = `OTHER`; при одном установленном кошельке он открывается без выбора. Второй путь через классический MWA **не нужен**; `mobile-wallet-adapter-clientlib-ktx` в проект не добавлен (Seeker Connect сам тянет `mobile-wallet-adapter-clientlib:2.1.1`). Диалог Seeker Connect пишет «Continue in your Seeker Wallet» и для не-Seeker кошельков.
- **Путь покупки:** `/order` + `signTransactions` через Seeker Connect + `/execute`. mock-кошелёк объявляет `solana:signTransactions` и подписывает транзакцию, не меняя сообщение (подпись сверена ed25519).
- Классический MWA: `com.solanamobile:mobile-wallet-adapter-clientlib-ktx` (последняя 2.2.1); `MobileWalletAdapter(ConnectionIdentity(...))`, `transact(sender) { ... }`, `signMessagesDetached`, `signAndSendTransactions`, `signIn(sender, SignInWithSolana.Payload(...))`. Запасной вариант, не используется.
- После `SESSION_CLOSED` на sign-and-send не повторять автоматически: транзакция могла уйти.
- Тестовый кошелёк: `github.com/solana-mobile/mock-mwa-wallet`, собирается из исходников (Gradle 8.13, compileSdk 36). Перед сборкой нужен `local.properties` (без него сборка падает). Ключ сбрасывается при выходе, если не задан `privateKey` в `local.properties`. Кнопка «Authenticate» требует блокировку экрана: на эмуляторе `adb shell locksettings set-pin 1111`. **sign-and-send отправляет транзакцию в настоящую сеть**: для `solana:mainnet` — `https://api.mainnet-beta.solana.com` (проверено: запрос ушёл, RPC вернул -32002 на тестовой транзакции; приложение получило `WALLET_ERROR`).

### 3.4. Seeker-специфика

- Seeker Genesis Token: проверка владения пакетом `@solana-mobile/skr-genesis-token` + `@solana/kit` (`getSeekerGenesisTokens(rpc, address)`), работает с любым mainnet RPC. Kotlin-API нет — проверяем на бэкенде. Учитывать адрес минта токена, а не булево значение.
- Имена `.skr`: пакет `@solana-mobile/skr-domain` (`getPrimarySkrDomain`). Тоже только JS.
- SKR: минт `SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3`.
- dApp Store: release-APK с собственной подписью, `arm64-v8a`, иконка 512×512, баннер 1200×600, 4–8 скриншотов, публичные страницы ToS и Privacy Policy, KYC издателя.

### 3.5. CoinGecko API

- База `https://pro-api.coingecko.com/api/v3`, заголовок `x-cg-pro-api-key`. Сеть — `solana`.
- Analyst: 500 вызовов в минуту, 500 000 кредитов в месяц, 1 вызов = 1 кредит, ошибки тоже считаются.
- Бесплатный Analyst-ключ для участников действует до 31 декабря. Вебхуки в него не входят.

| Эндпоинт (после `/onchain/networks/solana`) | План | Что берём |
|---|---|---|
| `/tokens/{mint}?include=top_pools&include_composition=true` | любой | цена, FDV, суммарная ликвидность, топ-пулы с балансами и сделками по окнам |
| `/tokens/{mint}/info` | любой | `gt_score`, `gt_verified`, `holders.count`, `holders.distribution_percentage` (`top_10`, `11_20`, `21_40`, `rest`), `mint_authority`, `freeze_authority`, `is_honeypot`, `developer_holding_percentage`, `launchpad_details` |
| `/pools/{pool}?include_volume_breakdown=true` | любой | `reserve_in_usd`, `pool_created_at`, `transactions`, `buy_volume_usd`/`sell_volume_usd`, `locked_liquidity_percentage` |
| `/pools/{pool}/ohlcv/{timeframe}` | любой | график |
| `/tokens/{mint}/top_holders?holders=40` | Analyst | доли, метки, PnL холдеров |
| `/tokens/{mint}/holders_chart?days=7` | Analyst | тренд числа холдеров |
| `/tokens/{mint}/top_traders` | Analyst | вышли ли ранние трейдеры |
| `/tokens/{mint}/trades` | Analyst | крупные продажи за сутки |
| `/pools/{pool}/liquidity_events` | Analyst | вывод ликвидности; **только PumpSwap и Meteora DAMM v2, иначе 400** |
| `/onchain/search/pools?query=&network=solana` | любой | адрес оказался пулом; поиск по тикеру |

- Эндпоинты без пометки Analyst доступны и на бесплатном Demo-ключе (другой хост: `api.coingecko.com`, параметр `x_cg_demo_api_key`). На них можно начать до прихода Analyst-ключа.
- Публичный `api.geckoterminal.com/api/v2` предположительно отдаёт те же формы ответов **[проверить]** — запасной вариант для записи фикстур.

### 3.6. Jupiter

- Актуальный API: `https://api.jup.ag/swap/v2`. Без ключа 0,5 запроса в секунду; с бесплатным ключом (`x-api-key`, портал developers.jup.ag) — 1 в секунду. `lite-api.jup.ag` выводится из эксплуатации — не использовать.
- **Основной путь:** `GET /order?inputMint&outputMint&amount&taker` → поле `transaction` (base64, не подписана) + `requestId` → кошелёк **подписывает, но не отправляет** → `POST /execute {signedTransaction, requestId}` → `status`, `signature`.
- Причина: часть маршрутов требует подписи маркет-мейкера, которую Jupiter добавляет на `/execute`. Значит, в кошельке нужен `signTransactions`, а не `signAndSendTransactions`.
- **Запасной путь:** `GET /build` отдаёт инструкции без готовой транзакции; бэкенд собирает v0-транзакцию сам, кошелёк делает `signAndSendTransactions`.
- Ошибки `/order`: пустая `transaction` + `errorCode` (1 — мало средств, 2 — мало SOL).
- Метаданные токена: `GET https://api.jup.ag/tokens/v2/search?query=<mint>`.

---

## 4. Архитектура и структура репозитория

**Принцип:** приложение тонкое, вся логика вердикта — на бэкенде. Один запрос с телефона, ключ спрятан, кэш экономит кредиты, пороги настраиваются без перевыпуска APK.

```
S:\seeker_hack
├─ PLAN.md
├─ README.md                      [S]  английский
├─ .env.example                   [S]
├─ .gitignore                     [ведущий]
├─ contracts/                     [ведущий]  заморожено после G0
│  ├─ api.md                      контракт app ↔ backend
│  └─ fixtures/verdict-*.json     эталонные ответы для UI и тестов
├─ android/                       Gradle-проект из шаблона
│  ├─ gradle/libs.versions.toml   [ведущий]
│  ├─ app/build.gradle.kts        [ведущий]
│  ├─ app/proguard-rules.pro      [ведущий]
│  └─ app/src/main/
│     ├─ AndroidManifest.xml      [ведущий]
│     └─ java/app/sniff/
│        ├─ SniffApp.kt, AppContainer.kt, MainActivity.kt   [ведущий]
│        ├─ core/model/           [ведущий]  DTO и интерфейсы, заморожено после G0
│        ├─ core/extract/         [C]  извлечение адресов, чистый Kotlin
│        ├─ capture/              [C]  уведомления, share, OCR, QR
│        ├─ notify/               [C]  каналы и построение уведомлений
│        ├─ data/                 [U]  HTTP-клиент, история, настройки
│        ├─ ui/                   [U]  тема, экраны, нижний лист
│        ├─ wallet/               [W]  Seeker Connect и MWA
│        └─ trade/                [W]  покупка и голосование
├─ worker/                        [B]  Cloudflare Worker, TypeScript
│  ├─ src/index.ts, routes/, coingecko/, verdict/, jupiter/, flags/, lib/
│  ├─ test/fixtures/cg/, test/*.test.ts
│  ├─ wrangler.jsonc, .dev.vars.example
└─ docs/                          [S]  privacy.html, terms.html, screenshots/, demo-script.md
```

**Стек Android:** Kotlin, Jetpack Compose, Material 3; OkHttp + kotlinx.serialization; DataStore (история и настройки, без Room — меньше риска с новым AGP); Coil; ML Kit Text Recognition и Barcode (bundled-модели); ручной DI через `AppContainer` (без Hilt). Один Gradle-модуль `app`.

**Стек бэкенда:** Cloudflare Workers, Hono, TypeScript, vitest. KV — кэш и одноразовые nonce. D1 — голоса. Секреты: `COINGECKO_API_KEY`, `JUPITER_API_KEY` (необязателен), `SOLANA_RPC_URL`.

**Сеть:** mainnet везде.

---

## 5. Контракт app ↔ backend

Полная версия живёт в `contracts/api.md`. Менять контракт после G0 может только ведущий.

| Метод | Путь | Назначение |
|---|---|---|
| GET | `/v1/health` | проверка живости |
| GET | `/v1/token/{address}/verdict?depth=fast\|full` | вердикт; `address` может быть минтом или пулом |
| GET | `/v1/token/{mint}/chart?tf=hour` | свечи для графика |
| GET | `/v1/token/{mint}/holders` | топ-холдеры для вкладки |
| GET | `/v1/token/{mint}/activity` | крупные сделки и события ликвидности |
| POST | `/v1/auth/nonce` | одноразовый nonce для подписи голоса |
| POST | `/v1/flags` | голос: `{mint, vote, wallet, message, signature}` |
| GET | `/v1/swap/order?mint&lamports&taker` | неподписанная транзакция покупки |
| POST | `/v1/swap/execute` | `{signedTransaction, requestId}` → подпись и статус |

**Глубина вердикта:** `fast` — 2 вызова CoinGecko, цель до 1,5 с, для уведомлений. `full` — все вызовы, для экрана токена.

**Форма ответа `/verdict`:**

```json
{
  "mint": "…",
  "resolvedFrom": "token",
  "token": { "name": "", "symbol": "", "decimals": 6, "imageUrl": "", "coingeckoCoinId": null, "gtVerified": false },
  "market": {
    "priceUsd": "0", "fdvUsd": "0", "liquidityUsd": "0", "volume24hUsd": "0",
    "priceChange": { "m5": "0", "h1": "0", "h24": "0" },
    "mainPool": { "address": "", "dex": "", "name": "", "createdAt": "2026-12-01T00:00:00Z" }
  },
  "verdict": { "level": "DANGER", "score": 18, "headline": "Top 10 wallets hold 82%", "depth": "full" },
  "signals": [
    { "id": "holder_concentration", "severity": "danger", "title": "", "detail": "", "value": "82%", "source": "tokens/{mint}/info" }
  ],
  "exit": { "impactPct100": "0.4", "impactPct1000": "3.9" },
  "community": { "scam": 0, "legit": 0, "verifiedScam": 0, "verifiedLegit": 0 },
  "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" },
  "asOf": "2026-12-09T12:00:00Z",
  "cacheTtlSec": 60
}
```

- `verdict.level`: `DANGER`, `CAUTION`, `NO_RED_FLAGS`, `UNKNOWN`. Слова «safe» в продукте нет.
- `severity`: `danger`, `warn`, `ok`, `info`.
- Ошибки: `{ "error": { "code": "NOT_FOUND|RATE_LIMITED|UPSTREAM|BAD_REQUEST", "message": "" } }`.

**Формат сообщения для голоса** (подписывается кошельком, проверяется ed25519 на бэкенде):

```
Sniff vote
mint: <mint>
vote: scam|legit
nonce: <nonce>
issued: <ISO-8601>
```

Nonce одноразовый, живёт 5 минут. Один голос на кошелёк и токен; при наличии Genesis Token голос привязывается к его минту и идёт в `verified*`.

---

## 6. Движок вердикта

Пороги стартовые; поток B калибрует их на фикстурах реальных токенов.

| Сигнал | Источник | `warn` | `danger` | Глубина |
|---|---|---|---|---|
| `mint_authority` активна | info | — | не null | fast |
| `freeze_authority` активна | info | не null | — | fast |
| `is_honeypot` | info | — | `yes` | fast |
| Ликвидность главного пула | token + top_pools | < $50k | < $10k | fast |
| Возраст пула | top_pools | < 24 ч | < 1 ч | fast |
| Доля топ-10 холдеров | info | > 30% | > 50% | fast |
| Доля разработчика | info | > 10% | > 20% | fast |
| Давление продаж за час | top_pools / pool | продажи > 2× покупок | > 4× и цена −30% | fast |
| FDV к ликвидности | token | > 100 | > 500 | fast |
| `gt_score` | info | < 40 | < 20 | fast |
| Не выпустился с launchpad | info | info-сигнал | — | fast |
| Цена выхода на $100 и $1000 | состав пула | > 5% на $1000 | > 20% на $1000 | fast |
| Тренд числа холдеров | holders_chart | падает за 24 ч | падает > 10% | full |
| Топ-холдеры без меток пула и бирж | top_holders | уточнение доли топ-10 | — | full |
| Ранние кошельки с огромным нереализованным PnL | top_holders | > 20× у топ-5 | — | full |
| Ранние трейдеры уже вышли | top_traders | info-сигнал | — | full |
| Крупные продажи за сутки | trades | > 5% ликвидности одной сделкой | — | full |
| Вывод ликвидности | liquidity_events | > 10% резерва за 24 ч | > 30% | full, если DEX поддержан |
| Мало уникальных покупателей на сделку | pool transactions | buyers/buys < 0,2 | — | fast |

**Правила сведения:**
- Любой `danger` → `DANGER`. Два и более `warn` → `CAUTION`. Иначе `NO_RED_FLAGS`. Нет пулов или токен не найден → `UNKNOWN`.
- Для токенов с `gt_verified` или `coingecko_coin_id` сигналы об authority понижаются до `info`: у USDC они активны легитимно.
- `headline` — самый тяжёлый сигнал одной фразой на английском.
- Аналитические эндпоинты включаются флагом окружения `CG_ANALYST=1`. Без него `full` работает на базовых сигналах и не падает.
- Если эндпоинт вернул ошибку, сигнал пропускается, а не роняет весь вердикт.

**Фикстуры для калибровки:** 2 голубые фишки (BONK, JUP), стейблкоин (USDC), свежий токен с pump.fun, токен с известным сливом, адрес пула вместо минта, несуществующий адрес.

---

## 7. Волны и потоки

| Волна | Даты (UTC) | Что | Кто | Ворота |
|---|---|---|---|---|
| 0. Фундамент | 9–10 дек | тулчейн, каркас, контракт, проверка кошелька | ведущий | G0 |
| 1. Параллельная сборка | 10–11 дек | вердикт, захват, интерфейс, кошелёк | B, C, U, W | G1 |
| 2. Интеграция и глубина | 12 дек | голоса, покупка, Analyst-сигналы, OCR | B, C, U, W, Q | G2 |
| 3. Закалка и релиз | 13 дек | release-APK, ревью, утечки, производительность | ведущий, Q | G3 |
| 4. Сабмит | 14 дек | README, скриншоты, сценарий видео, релиз | S, человек | G4 |
| Резерв | 15 дек | исправления, сабмит до 18:00 UTC | все | — |

**Как запускать потоки.** Каждый поток — отдельный агент в собственном git worktree на ветке `stream/<буква>`. Ведущий сливает ветки на воротах. Одновременно собирают Android не больше двух агентов: у Gradle-демона лимит 4 ГБ памяти на каждого. Эмулятор использует только ведущий и поток Q.

### Волна 0 — фундамент (ведущий, последовательно)

1. **Тулчейн на `S:`.** JDK 21; Android command-line tools; `platforms;android-37`, `build-tools`, `platform-tools`, `emulator`, образ `google_apis` x86_64; AVD. Переменные: `JAVA_HOME`, `ANDROID_HOME=S:\android\sdk`, `ANDROID_AVD_HOME=S:\android\avd`, `GRADLE_USER_HOME=S:\gradle`. Проверить аппаратное ускорение эмулятора. **[человек]** подтверждает загрузки и при необходимости включает Windows Hypervisor Platform.
2. **Репозиторий.** `git init`, `.gitignore` (включая `.dev.vars`, `*.keystore`, `local.properties`), скаффолд шаблона в `android/`, переименование в `app.sniff`, `chain` → mainnet, сборка debug-APK.
3. **Проверка кошелька.** Собрать и поставить mock-mwa-wallet. Выяснить: работает ли Seeker Connect с ним на эмуляторе; поддерживает ли он `signTransactions`; отправляет ли транзакции. Прочитать сигнатуры Seeker Connect по исходникам. Результат — решение, нужен ли второй путь через классический MWA.
4. **Каркас бэкенда.** Hono, `/v1/health`, `wrangler dev`, деплой на `workers.dev`. **[человек]** аккаунт Cloudflare и `wrangler login`.
5. **Фикстуры CoinGecko.** Записать сырые ответы всех эндпоинтов из 3.5 для токенов из раздела 6 в `worker/test/fixtures/cg/`. До прихода ключа — базовые эндпоинты на Demo-ключе.
6. **Заморозка контракта.** `contracts/api.md`, `contracts/fixtures/verdict-*.json`, DTO и интерфейсы в `core/model` (`WalletGateway`, `SniffApi`, `VerdictRepository`, `HistoryStore`, `SettingsStore`), все зависимости в `libs.versions.toml`, все компоненты в манифесте с пустыми классами-заглушками, `AppContainer`.

**Ворота G0:**
- debug-APK ставится на эмулятор, подключается к тестовому кошельку и подписывает сообщение;
- задеплоенный Worker отвечает на `/v1/health` и проксирует один запрос CoinGecko;
- контракт, фикстуры и заглушки закоммичены, проект собирается с полным набором зависимостей.

### Поток B — бэкенд (`worker/`)

**Цель:** надёжный прокси и движок вердикта, который отвечает быстро и не падает от частичных отказов CoinGecko.

Волна 1:
- Клиент CoinGecko: таймауты, один повтор на 5xx, типы ответов, выбор хоста Pro/Demo по окружению.
- `/verdict` с `depth=fast|full`: параллельные вызовы, сигналы из раздела 6, сведение, `headline`.
- Разрешение адреса: минт → иначе пул (`/pools/{address}` → базовый токен) → иначе `NOT_FOUND`.
- Расчёт цены выхода по составу пула.
- Кэш в KV: вердикт 60 с, график 5 минут, «не найдено» 30 с.
- `/chart`, `/holders`, `/activity`.
- Тесты vitest на фикстурах: каждый сигнал, каждое правило сведения, частичные отказы.

Волна 2:
- `/auth/nonce`, `/flags`: проверка ed25519, одноразовость nonce, D1, проверка Genesis Token через `@solana-mobile/skr-genesis-token`, агрегаты `community` в вердикте.
- `/swap/order`, `/swap/execute`: прокси Jupiter, нормализация ошибок (`errorCode` 1 и 2 → понятные коды).
- Ограничение частоты по IP; заголовки CORS не нужны (клиент нативный).
- Включить Analyst-сигналы, откалибровать пороги на живых токенах.

**Готово, когда:** `pnpm test` и `pnpm typecheck` зелёные; задеплоенный `/verdict` отдаёт корректный ответ на все токены из набора фикстур; `fast` укладывается в 1,5 с на прогретом кэше CoinGecko.

**Не трогать:** `android/`, `contracts/` (изменения — запросом ведущему).

### Поток C — захват (`core/extract`, `capture`, `notify`)

**Цель:** адрес токена из любого источника превращается в вызов вердикта без действий пользователя.

Волна 1:
- `TokenExtractor`, чистый Kotlin: base58-строки 32–44 символа с проверкой декодирования в 32 байта; ссылки pump.fun, dexscreener, birdeye, geckoterminal, solscan, jup.ag, gmgn, photon, raydium; дедупликация; чёрный список служебных адресов (SOL, USDC, USDT, системные программы) и собственного адреса кошелька.
- Юнит-тесты экстрактора: не меньше 40 кейсов, включая адреса в середине текста, несколько адресов, обрезанные адреса, хеши транзакций (88 символов — не токен).
- `SniffNotificationListener`: текст из `EXTRA_TITLE`, `EXTRA_TEXT`, `EXTRA_BIG_TEXT`, `EXTRA_TEXT_LINES`, `EXTRA_MESSAGES`; список разрешённых приложений из настроек; пауза 10 минут на повтор одного минта; игнор собственных уведомлений.
- Уведомление с вердиктом: каналы по тяжести, заголовок с уровнем и `headline`, строка «Data: CoinGecko», действие «Open».
- `ShareReceiverActivity` для `text/plain` → нижний лист.

Волна 2:
- Скриншоты: `image/*` → ML Kit OCR → экстрактор.
- `ACTION_PROCESS_TEXT`, сканер QR, плитка быстрых настроек — по линии отреза.
- Запись каждого захвата в историю через `HistoryStore`.

**Готово, когда:** юнит-тесты зелёные; на эмуляторе `adb shell cmd notification post` с адресом даёт уведомление с вердиктом; `am start -a android.intent.action.SEND` открывает лист.

**Не трогать:** `ui/`, `wallet/`, манифест и Gradle-файлы.

### Поток U — интерфейс и данные (`ui`, `data`)

**Цель:** вердикт читается за две секунды; приложение выглядит как продукт, а не как шаблон.

Волна 1:
- Тема: тёмная по умолчанию, цвета уровней вердикта, типографика.
- `SniffApi` на OkHttp + kotlinx.serialization, разбор ошибок контракта.
- Нижний лист вердикта: уровень, `headline`, три главных сигнала, цена, ликвидность, кнопки «Details», «Buy», «Flag».
- Экран токена: шапка, график из `/chart`, полный список сигналов с пояснениями, блок цены выхода, холдеры, активность.
- Компонент атрибуции CoinGecko на каждом экране с данными.
- Разработка на `contracts/fixtures`, до готовности бэкенда — через подставной `SniffApi`.

Волна 2:
- Главный экран: поле вставки, лента истории, состояние «пусто».
- Онбординг: подключение кошелька, доступ к уведомлениям (переход в системные настройки), разрешение `POST_NOTIFICATIONS`, объяснение приватности.
- Настройки: перехват вкл/выкл, список приложений, отключение кошелька.
- Блок голосов сообщества, значок владельца Genesis Token.
- Состояния загрузки, ошибок, офлайна, `UNKNOWN`.
- `HistoryStore`, `SettingsStore` на DataStore.

**Готово, когда:** все экраны отрисованы на фикстурах всех четырёх уровней вердикта; есть Compose-превью; строки интерфейса на английском; нет слова «safe».

**Не трогать:** `capture/`, `wallet/`, `trade/`, манифест и Gradle-файлы.

### Поток W — кошелёк и сделки (`wallet`, `trade`)

**Цель:** подключение и подпись работают и на Seeker, и на любом Android с MWA-кошельком.

Волна 1:
- `WalletGateway`: `session: StateFlow`, `restore`, `connect`, `signMessage`, `signTransaction`, `disconnect`.
- Реализация на Seeker Connect; при отрицательном результате проверки из волны 0 — вторая реализация на классическом MWA и выбор по устройству.
- Сохранение и восстановление сессии; понятные сообщения для «кошелёк не найден», «отклонено пользователем», `SESSION_CLOSED`.

Волна 2:
- Голос: nonce → сообщение по формату из раздела 5 → подпись → `/flags`.
- Покупка: выбор суммы (0,01 / 0,05 / 0,1 SOL и своя) → `/swap/order` → показ получаемого количества и влияния на цену → `signTransaction` → `/swap/execute` → экран результата со ссылкой на обозреватель.
- Проверка баланса SOL до запроса; для пустого кошелька — внятное сообщение вместо ошибки.
- Если тестовый кошелёк не умеет `signTransactions` — запасной путь через `/build` согласовать с ведущим.

**Готово, когда:** на эмуляторе проходят connect, восстановление после перезапуска, подпись голоса; покупка проходит на профинансированном кошельке или корректно отказывает на пустом.

**Не трогать:** `ui/` (экраны покупки и голоса рисует U по интерфейсу, который даёт W), манифест и Gradle-файлы.

### Поток Q — проверка (волны 2–3)

- Прогон приёмочного сценария из раздела 8 на чистом эмуляторе после каждого слияния.
- Матрица: Android 13 / 15 / 16; тёмная и светлая тема; пустой и профинансированный кошелёк; без сети; отозванный доступ к уведомлениям.
- Список дефектов ведущему с шагами воспроизведения; сам код не правит.
- В волне 3: release-APK с R8 (правила для kotlinx.serialization, ML Kit, MWA), проверка `arm64-v8a`, поиск секретов в репозитории и в распакованном APK.

### Поток S — сабмит (волна 4)

- `README.md` на английском: что это, для кого, установка APK, сборка, `.env.example`, «How Coingecko API is used» (таблица эндпоинт → сигнал → файл в коде), «How Solana Mobile is used» (Seeker Connect, MWA, Genesis Token, подпись голосов, покупка), 2–4 скриншота, ограничения.
- `docs/privacy.html`, `docs/terms.html` и включение GitHub Pages — для готовности к dApp Store.
- `docs/demo-script.md`: раскадровка видео на 3 минуты (раздел 8 — основа).
- Иконка 512×512, баннер 1200×600.
- GitHub Release с APK. **[человек]** подтверждает публикацию репозитория.

**Ворота G1:** юнит-тесты всех потоков зелёные; интеграционная ветка собирается; share текста с адресом показывает настоящий вердикт от задеплоенного Worker.
**Ворота G2:** полный сценарий на эмуляторе: уведомление → вердикт → экран токена → подписанный голос → покупка (или корректный отказ).
**Ворота G3:** release-APK из GitHub Release ставится на чистый эмулятор и проходит приёмочный сценарий; секретов в репозитории и APK нет.
**Ворота G4:** заявка отправлена до 15 декабря, 18:00 UTC.

---

## 8. Приёмочный сценарий (он же основа демо-видео)

1. Установить APK на чистое устройство с кошельком (Seed Vault на Seeker или тестовый кошелёк на эмуляторе).
2. Онбординг → «Connect» → кошелёк подтверждает → адрес показан.
3. Вставить минт известного токена → вердикт `NO_RED_FLAGS` быстрее 3 секунд, атрибуция CoinGecko на экране.
4. Нажать «Flag» → кошелёк подписывает сообщение → счётчик голосов изменился.
5. Из другого приложения поделиться текстом со ссылкой pump.fun → нижний лист с вердиктом поверх этого приложения.
6. Включить доступ к уведомлениям → пришло сообщение с адресом → всплыло уведомление `DANGER` с причиной.
7. «Buy 0.01 SOL» → кошелёк подписывает → сделка исполнена; на пустом кошельке — сообщение о нехватке SOL.
8. Перезапустить приложение → сессия кошелька восстановлена, история на месте.

Команды для шагов 5 и 6 на эмуляторе:

```
adb shell "am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'check https://pump.fun/coin/<mint>' -p app.sniff"
adb shell cmd notification post -S bigtext -t "Alpha Calls" sniff_test "ape now <mint>"
```

---

## 9. Что может сделать только человек

| Когда | Действие |
|---|---|
| Сегодня, крайний срок 12 дек 23:59 UTC | Заполнить форму на Analyst-ключ CoinGecko: tally.so/r/4arjxO |
| Волна 0 | Подтвердить установку JDK и Android SDK; при необходимости включить Windows Hypervisor Platform |
| Волна 0 | Аккаунт Cloudflare, `wrangler login` |
| Волна 0, по желанию | Demo-ключ CoinGecko, чтобы не ждать Analyst |
| Волна 2 | Ключ RPC (например, Helius) для проверки Genesis Token |
| Волна 2, по желанию | Бесплатный ключ Jupiter на developers.jup.ag |
| Волна 2 | Одноразовый mainnet-кошелёк с ~0,03 SOL для проверки покупки |
| Волна 3 | Пароль от release-keystore: хранить вне репозитория |
| Волна 4 | Подтвердить публикацию репозитория; записать и выложить видео; пост в X с тегами @solanamobile, @coingecko_api, @superteam; отправить форму на Superteam Earn |
| В любой момент | Сообщить, есть ли физический Android или Seeker: с ним проверка уведомлений из настоящего Telegram и покупки намного надёжнее |

Секреты передаются только через `wrangler secret put` и локальный `.dev.vars`. В чат и в файлы репозитория их не вставлять.

---

## 10. Линии отреза

Если отстаём от графика, режем снизу вверх.

- **P0 — без этого нет заявки:** захват из уведомлений, share и вставки; вердикт на базовых сигналах; экран токена; connect и подписанный голос; атрибуция; release-APK; README; видео.
- **P1 — делает заявку сильной:** покупка через Jupiter; Analyst-сигналы; OCR скриншотов; история; учёт Genesis Token в голосах.
- **P2 — если останется время:** выделение текста, QR, плитка быстрых настроек, имена `.skr`, поиск по тикеру, живая цена по WebSocket, виджет.

Решение об отрезе принимает ведущий на воротах G1 и G2.

---

## 11. Риски

| Риск | Что делаем |
|---|---|
| Seeker Connect не работает с тестовым кошельком на эмуляторе | Проверка в волне 0; второй путь через классический MWA за интерфейсом `WalletGateway` |
| Кошелёк не умеет `signTransactions` для пути `/order` + `/execute` | Запасной путь `/build` со сборкой транзакции на бэкенде и `signAndSendTransactions` |
| Analyst-ключ придёт поздно | Базовые сигналы на Demo-ключе; Analyst-сигналы за флагом `CG_ANALYST` |
| Свежий тулчейн (AGP 9.3, compileSdk 37) конфликтует с библиотеками | Ведущий фиксирует и проверяет сборкой все зависимости до старта параллельной работы |
| Диск `C:` почти полон | SDK, AVD и кэш Gradle на `S:` |
| Эмулятор без аппаратного ускорения или нет устройства | Проверка в первый час волны 0; запасной вариант — физическое устройство по USB |
| В уведомлении нет текста (заглушённый чат, скрытый предпросмотр) | Share и вставка как равноправные пути; честное объяснение в онбординге |
| Ложная тревога на голубых фишках | Фикстуры с BONK, JUP, USDC; понижение сигналов для проверенных токенов |
| Открытый прокси выжигает кредиты CoinGecko | Кэш и ограничение частоты по IP |
| Проверка покупки требует реальных средств | Одноразовый кошелёк с минимальной суммой; для пустого кошелька — отдельный корректный сценарий |
| `liquidity_events` доступен только для двух DEX | Сигнал необязательный, 400 не считается ошибкой |
| dApp Store может не пропустить доступ к уведомлениям | Перехват отключаем настройкой; приложение полноценно работает без него |

---

## 12. Правила для агентов

1. **Секреты.** Ни одного ключа в коде, тестах, фикстурах, логах и сообщениях коммитов. Перед каждым слиянием — поиск по `CG-`, `jup_`, `api_key`.
2. **Владение файлами.** Пишешь только в свои каталоги. Манифест, Gradle-файлы, `core/model` и `contracts/` меняет только ведущий; нужна правка — опиши её в отчёте.
3. **Проверяй, а не предполагай.** Всё с пометкой **[проверить]** проверяется запуском. В отчёте разделяй «проверено запуском» и «написано, но не запускалось».
4. **Зелёная сборка перед сдачей.** Android: `./gradlew :app:testDebugUnitTest :app:assembleDebug` из `android/`. Бэкенд: `pnpm test`, `pnpm typecheck` из `worker/`.
5. **Эмулятор** запускают только ведущий и поток Q.
6. **Язык.** Интерфейс, README и комментарии в коде — английский. Этот план и отчёты пользователю — русский.
7. **Формулировки.** Никаких «safe», «guaranteed», инвестиционных советов. Вердикт — это набор наблюдаемых фактов.
8. **Атрибуция CoinGecko** везде, где показаны их данные, включая уведомления.
9. **Приватность.** С устройства уходит только извлечённый адрес токена. Текст уведомлений и скриншоты не покидают телефон и не пишутся в лог.
10. **Честность README.** Упоминается только то, что есть в коде и работает.
11. **Коммиты** небольшие, по одной теме; ветка `stream/<буква>`; в основную ветку сливает только ведущий.
12. **Не расширяй объём.** Идея вне своего брифа — строка в отчёте, а не код.
