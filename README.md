# My Slots

A five-reel slot machine for Android, written in Kotlin and Jetpack Compose. Press SPIN or let
auto spin press for you, watch the reels tease and land, and feel every reel lock into place.
Every spin is kept on your phone forever, and you can tap any winner to see exactly how rare it
was. It's just for fun: no money, no prizes, no ads, no tracking, and nothing goes online unless you
choose to share your spins.

- Application ID: `com.github.kusl.myslots`
- Android 8.0 (API 26) and newer; targets Android 17 (API 37)
- Works entirely offline; nothing leaves the phone unless you export it or turn on
  [sharing with everyone](#sharing-with-everyone)
- Signed APKs on GitHub Releases, for [Obtainium](https://github.com/ImranR98/Obtainium)

## How to play

Press **SPIN**. Five reels spin and stop left to right. Nobody can press again until the last reel
has stopped: a press while the reels move gets a "not now" buzz and a short message, so you always
know whether your press counted.

Press **AUTO** and the machine presses for you each time the reels stop, pausing a little longer
to celebrate a win and longer still for a jackpot. The button turns green and counts the spins;
press it again to stop. Auto spin carries on when you leave the app (see
[Auto spin in the background](#auto-spin-in-the-background)).

The speaker button next to SPIN turns sound on and off. Everything else is in Settings.

## The rules

Each reel shows one of 36 symbols: `A` to `Z`, then `0` to `9`. Five reels make
36⁵ = **60,466,176** possible results, all equally likely.

Letters and digits are two separate ladders. `A`, `B`, `C`… climb within the letters and `0`, `1`,
`2`… within the digits, but a letter is never next to a digit, so `XYZ01` is not a run.

| Outcome | Example | Results | Odds | |
|---|---|---:|---:|---|
| Five of a kind | `QQQQQ` | 36 | 1 in 1,679,616 | **Jackpot** |
| Straight: five in an unbroken run, up or down | `ABCDE`, `43210` | 56 | 1 in 1,079,753 | **Jackpot** |
| Four of a kind | `QQQQ7` | 6,300 | 1 in 9,598 | **Jackpot** |
| Full house: three of one symbol and two of another | `KKJJK` | 12,600 | 1 in 4,799 | Win |
| Three of a kind | `K1KJK` | 428,400 | 1 in 141 | Win |
| Climbing five: each symbol later than the last, with a gap | `ACEGZ`, `02468` | 66,004 | 1 in 916 | Win |
| Falling five: each symbol earlier than the last, with a gap | `ZYXWA`, `97531` | 66,004 | 1 in 916 | Win |
| No win | `ABCED` | 59,886,776 | 99.0% | |

About **1 spin in 104** wins something, and about **1 in 9,460** is a jackpot. The unit tests
check every number in this table by going through all 60,466,176 results one by one.

Tap any spin, in History or on the machine, to see how rare it was, the counting behind the
number, where it sits among all the outcomes, and the proof described next.

### Every result can be checked

Each spin gets a [UUID version 7](https://www.rfc-editor.org/rfc/rfc9562#name-uuid-version-7) the
moment the button is pressed. Its first 48 bits are the time; its last 62 bits are random, from
Android's secure random number generator. Those 62 bits *are* the result:

1. Take the last 62 bits of the ID (`rand_b`) as a number.
2. Divide by 60,466,176 and keep the remainder.
3. Write the remainder as five base-36 digits; reel 1 is the first digit.
4. Digits 0–25 are `A`–`Z`, 26–35 are `0`–`9`.

The spin's detail screen walks through these steps with its own numbers. The result is fixed before
the reels move. Speeds, teases and celebrations change only the show.

## Sights, sounds and feel

- **Reels** curve like real drums, blur when they spin fast, slow down with a gentle glide and
  land with a small bounce. A red payline with gold pointers marks the result.
- **Teases.** When the first three or four reels could still become a jackpot (three of a kind, or
  the start of a run that still has room to finish), the rest glow magenta and crawl in slowly
  while a rising tone plays. The result was already decided; this is pure suspense.
- **Marquee lights** chase around the cabinet, race while the reels spin, flash green for a win and
  cycle through the rainbow for a jackpot.
- **Celebrations.** A win rains confetti and doesn't block the button. A jackpot flashes, spins gold
  rays, bursts confetti and pours spinning coins; tap to close it.
- **Sounds** tick as symbols pass, slow down with the reels, thud as each reel locks, rise during a
  tease, chime for a win and play a fanfare and coin shower for a jackpot. Android has no slot
  machine sounds of its own, so the app synthesizes all of them when it first starts: no audio
  files, nothing to license. The volume keys set the game's volume.
- **Haptics** click on the press, tick as a reel brakes, thud as it lands, and play patterns for wins
  and jackpots. Phones with modern vibration motors (Android 12+) get richer composed effects.

Sound and haptics are on by default. Settings has switches for both, a volume slider, and **Reduce
motion**, which shortens celebrations, removes flashes and keeps the marquee lights steady.

## History and Stats

**History** lists every spin, newest first, with **All**, **Winners** and **Jackpots** filters.
The Jackpots filter is the list of every jackpot you've ever hit. It stays fast with millions of
spins: it loads 100 at a time as you scroll.

**Stats** shows totals (by you and by auto spin), wins and jackpots against the number the odds
predict, spins since the last win and jackpot, the rarest result so far, and a bar for every
outcome comparing how often it came up with the long-run average. Switch it from **You** to
**Everyone** to see the same for all the spins people have shared, with the latest jackpots and wins.

## Auto spin in the background

With **Auto spin in the background** on (the default), leaving the app doesn't stop auto spin. A
notification shows the count and the last result and has a **Stop** button. A jackpot while the
app is hidden gets its own notification. The first time you start auto spin on Android 13 or newer,
the app asks to show notifications; if you say no, auto spin still runs, you just don't see the
notification. Turn the setting off and auto spin pauses whenever the app is out of sight and picks
up when you come back.

Other auto spin settings: **Stop auto spin on a jackpot**, and **Keep the screen on** while auto
spin runs with the app open.

## Your spins: export and import

Every spin is stored in a private database on the phone and kept forever. Under Settings →
**Your spins**:

| Button | What it does |
|---|---|
| Copy | Puts the whole export on the clipboard, if it fits (up to about 17,000 spins). |
| Share | Opens Android's share sheet. Small exports go as text, bigger ones as a `.txt` file. |
| Save to file | Saves the export wherever you choose, with Android's file picker. |
| Paste to import | Imports an export from the clipboard. |
| Open file | Imports an export from a file. |

You can also share an export *to* My Slots from another app. An import first shows what's in
it: how many spins, the dates, winners and jackpots. Then it **adds** every spin you don't have
yet. Spins are matched by ID, so importing the same export twice changes nothing, and an import
never removes anything.

An export is one line of text that starts with `myslots:v1:`. The `v1` is the format version: a
future format will be `v2`, and newer versions of the app will keep reading `v1`. It holds every
spin's ID (which carries its time and result) and whether auto spin pressed the button, packed and
compressed to about **14 characters per spin**: 10,000 spins come to about 140 KB. The random
part of each ID can't be compressed, so that is close to the smallest possible size.

Android's clipboard passes through a buffer of about 1 MB, two bytes per character, so the app
copies at most 250,000 characters (about 17,000 spins). For bigger exports, Copy says so and points
you to Share or Save, which have no limit.

The format is documented in [docs/export-format.md](docs/export-format.md), with a short Python
script that reads an export into CSV.

## Sharing with everyone

Turn on **Share my spins with everyone** in Settings, or tap **Share my spins** under Stats →
Everyone. It is off until you accept a notice that says what it means:

- **What is sent:** every spin on the phone, imported ones included, and every new one while sharing
  is on. A spin is its ID (which carries the exact time and the result) and whether auto spin pressed
  the button. No name, account, phone ID or location.
- **Who can read it:** anyone on the internet. The times show when you play, and spins sent together
  can be seen to come from one player. The server and GitHub see your internet address, like any
  website.
- **It can't be taken back.** Turning sharing off stops sending; what was sent stays out there.

In return, Stats → **Everyone** shows how all the shared spins turned out. They are kept apart from
your own: your History, counters and exports never include anyone else's spins.

**The game never waits for it.** When the server or the network is away, Settings says so in one
quiet line and the app tries again later: after 1 minute, 5 minutes, 30 minutes, then every 2 hours,
or sooner when you tap *Sync now* or the network comes back. Nothing is lost in the meantime.

**When it syncs.** When the app opens, when the network returns, every 5 minutes while the app is on
screen and every 15 minutes while auto spin runs in the background. Spins still unsent when you leave
are handed to Android, which sends them once there is a network.

**The server** is the generic, open source bridge of
[my blazor playground](https://github.com/kusl/myblazorplayground). It stores bytes and knows nothing
about slot machines. Its address changes, so the app reads the current one from the website field of
that GitHub repository: at most once a day, once more when the known address stops answering, and when
you tap *Find the server again*. It needs no GitHub account or token. *Choose a server* takes any other
`https://` address that runs the same bridge; GitHub is then never asked.

**Don't take the results as proof.** Every result is worked out again from its ID on your phone, so
nobody can claim symbols that don't match the ID. But anyone can make up an ID and send it, and
nothing can tell a drawn ID from an invented one.

What it costs: about 11 to 15 bytes per spin plus a small request per sync. A phone downloads
everything on the server once when sharing starts and again once a month. The details, and how to open
a channel on your own server, are in [docs/sharing.md](docs/sharing.md).

## Privacy and logging

My Slots has no telemetry, no analytics and no ads. It uses the internet for one thing, sharing with
everyone, and makes no connection at all while that is off. It logs what it does (start-up, spins,
wins, imports, every sharing request and its answer, errors) with levels from debug to error: to
logcat, and to the last 2,000 lines in memory. Settings → **Recent log** shows those lines and copies
them, for a bug report. Release builds log from "info" up; debug builds include "debug" too.

| Permission | Why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Sharing with everyone, only while it is on |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS` | Auto spin in the background |
| `VIBRATE` | Haptics |

Android may back up the app's data (your spins and settings) with its normal device backup, like
any other app.

## Download

Releases are published on every push to `main`: <https://github.com/kusl/myslots/releases>

Each release has one APK, `myslots-<version>.apk`, that runs on every device, and `SHA256SUMS.txt`.

### Obtainium

1. Add an app with the source URL `https://github.com/kusl/myslots`.
2. Optionally pin the signing certificate. Every release's notes show its SHA-256 fingerprint;
   compare it with the value Obtainium or Android shows before the first install. Every later
   release must have the same fingerprint.

Signing certificate SHA-256: see the notes of the first release, then record it here.

## Build

You need JDK 21 or newer (CI uses Temurin 25) and the Android SDK with platform 37.1. Gradle and
AGP download everything else.

```bash
./gradlew testDebugUnitTest   # rules, odds, engine, export, sharing, sounds, database and screen tests
./gradlew assembleDebug       # debug APK in app/build/outputs/apk/debug/
./gradlew assembleRelease     # release APK, signed with the debug key unless KEYSTORE_FILE is set
```

Debug builds install as `com.github.kusl.myslots.debug` ("My Slots Debug") next to the release
build, with their own spins.

### Release signing

`.github/workflows/release.yml` signs releases with these repository secrets:

| Secret | Purpose |
|---|---|
| `KEYSTORE_BASE64` | The keystore, base64-encoded (`base64 -w 0 release.jks`) |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Alias of the key inside the keystore |
| `KEY_PASSWORD` | Password of that key |

The workflow checks the password and alias with `keytool` before building, so a wrong secret fails
early with a clear message. To sign locally, set `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`
and `KEY_PASSWORD` in the environment before `./gradlew assembleRelease`.

### Versions

The version code is the number of whole minutes since the Unix epoch at build time; the version
name is the UTC build time, for example `2026.12.08.1430`. Local builds are version 1, "dev".

## CI

- `release.yml`: on every push to `main`, runs the unit tests, builds the signed release APK and
  publishes a full GitHub release with the APK and `SHA256SUMS.txt`.
- `pr-check.yml`: on pull requests to `main`, runs the tests and a release build without publishing.
- Dependabot proposes Gradle and GitHub Actions updates every week.

See [docs/architecture.md](docs/architecture.md) for how the code is organized and
[docs/sharing.md](docs/sharing.md) for what goes over the internet.

## Credits

Icons are [Material Symbols](https://fonts.google.com/icons) (Apache License 2.0). The sounds are
synthesized by the app's own code.

## License

My Slots is free software under the [GNU Affero General Public License v3.0](LICENSE).
You may use, study, change and share it; if you distribute it, or run a changed
version for others over a network, you must offer them the full source under the same license.
