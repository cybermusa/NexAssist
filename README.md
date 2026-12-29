# NexAssist

Android 8.0 or later:

- **[NexAssist](https://github.com/cybermusa/NexAssist/raw/downloads/NexAssist.apk)** for the person who needs help
- **[NexAssist Admin](https://github.com/cybermusa/NexAssist/raw/downloads/NexAssist-Admin.apk)** for the helper

Remote support for Android phones. The person who needs help reads out a 6-digit code, taps **Allow**, and the helper can see and control their phone over the internet.

## How it works

| Part | What it does |
|---|---|
| `app/` | Both Android apps. `src/client` is NexAssist, `src/admin` is NexAssist Admin, `src/main` is what they share. |
| `server/` | Cloudflare Worker that introduces the two phones and hands out relay access. The screen never passes through it. |
| `config.json` | Server address. The app reads it on every connection, so changing it needs no app update. |
| `downloads` branch | The newest signed apps. Each app finds and installs its own updates from here, and 64-bit phones get a smaller file. |

Video and touches travel directly between the phones over encrypted WebRTC. When a network blocks that, they go through Cloudflare's TURN relay, still encrypted.

## Safety

- Nothing is shared until the phone's owner taps Allow **and** confirms Android's own screen sharing prompt, every time.
- The owner can stop at any time from the notification or in NexAssist. If notifications are turned off, a Stop button stays on top of the screen during the session.
- Codes work once and expire after 30 minutes.
- Only someone with the operator key can connect to other phones.

## Set up the server

1. **Server:** in the [Cloudflare dashboard](https://dash.cloudflare.com), open Workers & Pages, select Create application, then GitHub, and choose this repository. Use these settings, then select Save and Deploy:

   | Setting | Value |
   |---|---|
   | Project name | `nexassist-signal` |
   | Build command | leave empty |
   | Deploy command | `npx wrangler deploy` |
   | Path (under Advanced settings) | `/server` |

   Every push to `main` then updates the server by itself.
2. **Operator key:** in the new Worker, open Settings, then **Runtime** variables and secrets (not the build ones further down), and add a secret named `OPERATOR_KEY` with a password of at least 12 characters.
3. **Relay (optional, may need a payment card):** open Realtime, then TURN Server, and create a key. Add its values to the Worker as the secrets `TURN_KEY_ID` and `TURN_KEY_API_TOKEN`. Without a relay, some mobile networks can't connect.
4. **Check:** open `https://<your-worker>.workers.dev/health`. `operatorKey` should be `true`, and `relay` should be `true` if you added a TURN key.
5. **Connect the app:** put `https://<your-worker>.workers.dev` in `config.json` and commit.

The server stops handing out relay access after 900 GB in a month (`RELAY_CAP_GB` in `server/wrangler.jsonc`). The count comes from the phones, so treat it as a safety net and also set a billing notification in Cloudflare.

## Develop

```sh
cd server && npm install && npm test        # server tests
cd server && npm run dev                    # local server on port 8787
./gradlew testClientDebugUnitTest testAdminDebugUnitTest  # app tests, screenshots in app/build/screens
./gradlew assembleDebug -PserverOverride=http://10.0.2.2:8787
```

## Publish an update

Raise `versionCode` and `versionName` in `app/build.gradle.kts`, then run `scripts/release.sh "What changed"`. It publishes both apps with the same version. It needs `keystore.properties`, which is never committed. **Every release must be signed with the same key**, or phones will refuse the update.
