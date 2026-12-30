<p align="center">
  <img src="docs/hero.png" alt="NexAssist: fix their phone from yours. A tap on your phone moves the same slider on theirs." width="100%">
</p>

<p align="center">
  <a href="https://github.com/cybermusa/NexAssist/raw/downloads/NexAssist.apk"><img src="https://img.shields.io/badge/Get_help-NexAssist-C6FF00?style=for-the-badge&logo=android&logoColor=black" alt="Download NexAssist, the app for getting help"></a>
  &nbsp;
  <a href="https://github.com/cybermusa/NexAssist/raw/downloads/NexAssist-Admin.apk"><img src="https://img.shields.io/badge/Give_help-NexAssist_Admin-1B1B1B?style=for-the-badge&logo=android&logoColor=white" alt="Download NexAssist Admin, the app for giving help"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/dynamic/json?url=https%3A%2F%2Fraw.githubusercontent.com%2Fcybermusa%2FNexAssist%2Fdownloads%2Fupdate.json&query=%24.versionName&label=Version&color=9FD400&style=flat-square" alt="Latest version">
  &nbsp;
  <img src="https://img.shields.io/badge/Android-8.0%2B-3A3A32?style=flat-square" alt="Android 8.0 or later">
</p>

<p align="center">
  <b>NexAssist</b> lets you see and control another Android phone over the internet.<br>
  They read you a six-digit code and tap <b>Allow</b>. You fix the problem from your own phone, and talk while you do.
</p>

---

## Why NexAssist

Explaining a phone over a call is hard: *"Tap the three dots. No, the other three dots."* With NexAssist you don't explain. You open their screen on yours, tap what needs tapping, and hand the phone back.

## A look inside

<p align="center">
  <img src="docs/screens.png" alt="Four steps: they get a code, you enter it, they tap Allow, you fix it" width="100%">
</p>

<p align="center">
  <img src="docs/more.png" alt="Talk while you help, send files both ways, and pinch to zoom in" width="100%">
</p>

## Two apps

|  | **NexAssist** | **NexAssist Admin** |
|---|---|---|
| **For** | The person who needs help | The helper |
| **Does** | Shows a code, asks for permission, stops the session | Enters the code, sees the screen and controls the phone |
| **Needs** | Remote control turned on once in Accessibility settings | The operator key of your server |
| **Download** | [NexAssist.apk](https://github.com/cybermusa/NexAssist/raw/downloads/NexAssist.apk) | [NexAssist-Admin.apk](https://github.com/cybermusa/NexAssist/raw/downloads/NexAssist-Admin.apk) |

## Highlights

|  |  |
|---|---|
| **Works from anywhere** | The phones can be in different cities, on Wi-Fi or mobile data. |
| **Live touch** | Tap, swipe and scroll on your phone, and theirs follows your finger. |
| **Talk while you help** | Start a call inside the session, on the loudspeaker or a headset. Both sides can mute. |
| **Send files** | Photos, videos, documents or any other file, in both directions. They are saved in Downloads. |
| **Zoom in** | Pinch with two fingers to read small text. One finger keeps controlling their phone. |
| **Type for them** | Write on your own keyboard and send the text to their phone. |
| **Sharp picture** | Up to full HD and 60 frames a second. A slow connection lowers the frame rate, not the size. |
| **Easy on the phone** | Video is compressed by the phone's own video chip, and the app slows down if the phone gets warm. |
| **Reconnects by itself** | A short network gap or a switch between Wi-Fi and mobile data doesn't end the session. |
| **Updates inside the app** | New versions download and install from the app's first screen. |

## Get started

**If you need help**

1. Install **[NexAssist](https://github.com/cybermusa/NexAssist/raw/downloads/NexAssist.apk)**. Allow installing from your browser if Android asks.
2. Tap **Turn on remote control** and follow the steps. You do this once.
3. Tap **Get my code** and read the six digits to your helper.
4. Tap **Allow**, then share your entire screen.

**If you give help**

1. Install **[NexAssist Admin](https://github.com/cybermusa/NexAssist/raw/downloads/NexAssist-Admin.apk)**.
2. Enter your name and the operator key. You do this once.
3. Type the code and tap **Connect**.

## Safety

- Nothing is shared until the phone's owner taps Allow **and** confirms Android's own screen sharing prompt, every time.
- The owner can stop at any time from the notification or in NexAssist. If notifications are turned off, a Stop button stays on top of the screen during the session.
- The owner's microphone opens only when they start or answer a call, and closes when the call or the session ends. Android shows its own sign while it is on.
- The owner accepts every file they get and chooses every file they send. Touches from the helper can't answer a call, or accept or send a file.
- Codes work once and expire after 30 minutes.
- Only someone with the operator key can ask to connect.
- Video, voice, files and touches travel over an encrypted connection, directly between the phones when the network allows it.

> Only share a code with someone you contacted yourself. Never share it with a stranger who calls or messages you.

## For developers

| Part | What it does |
|---|---|
| `app/` | Both Android apps. `src/client` is NexAssist, `src/admin` is NexAssist Admin, `src/main` is what they share. |
| `server/` | Cloudflare Worker that introduces the two phones and hands out relay access. The screen never passes through it. |
| `config.json` | Server address. The apps read it on every connection, so changing it needs no app update. |
| `downloads` branch | The newest signed apps. Each app finds its own updates here, and 64-bit phones get a smaller file. |

<details>
<summary><b>Set up your own server</b></summary>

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
</details>

<details>
<summary><b>Build and test</b></summary>

```sh
cd server && npm install && npm test        # server tests
cd server && npm run dev                    # local server on port 8787
./gradlew testClientDebugUnitTest testAdminDebugUnitTest  # app tests, screenshots in app/build/screens
./gradlew assembleDebug -PserverOverride=http://10.0.2.2:8787
```
</details>

<details>
<summary><b>Publish an update</b></summary>

Raise `versionCode` and `versionName` in `app/build.gradle.kts` and push to `main`. When the tests on the Actions tab are green, open **Actions → App → Run workflow**, write what changed and start it. It publishes both apps with the same version.

The first time, add two secrets under Settings → Secrets and variables → Actions: `KEYSTORE_BASE64` (the signing key file in base64) and `KEYSTORE_PROPERTIES` (the text of `keystore.properties`). On your own computer, `scripts/release.sh "What changed"` does the same. The key is never committed. **Every release must be signed with the same key**, or phones will refuse the update.
</details>
