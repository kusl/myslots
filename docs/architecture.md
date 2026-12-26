# Architecture

One Gradle module, `:app`, package `com.github.kusl.myslots`. The rules, odds, spin IDs, reel
choreography, machine engine, export format and logging are plain Kotlin with no Android types
(`core/`), and so is sharing (`share/`) except for one job service, so they run in fast JVM tests.
Android code wraps them.

## Layers

```
MainActivity ── AppRoot (tabs + spin detail) ── MachineRoute / HistoryRoute / StatsRoute / SettingsRoute / SpinDetailRoute
                     │                               │
                     │                        Feedback ── SoundEngine (Synth → SoundPool), Haptics (Vibrator)
                     │
AppContainer ── SlotMachine (core) ── SpinIdFactory (SecureRandom) ── SpinPlan / CueTracker
             ├── SpinStore (SQLite) ── stats, pages, import, export
             ├── ShareController ── ServerFinder ── ShareSync ── HttpsTransport
             │        └── ShareStore (same SQLite file) ── what is sent, everyone's totals and latest winners
             ├── SettingsRepository (DataStore JSON)
             ├── Backup (clipboard, share sheet, files, ImportState)
             └── AutoSpinService (foreground service while auto spin runs in the background)
```

| Package | Contents |
|---|---|
| `core` | `Reels`, `Symbols`, `Outcome` (rules and exact odds), `SpinId` (UUIDv7) and `SpinIdFactory`, `Spin`, `SpinStats`, `SpinPlan` and `CueTracker` (reel motion and sound timing), `SlotMachine`, `ExportCodec`, `Bridge` and `BridgeClient` (the server's protocol), `World` (everyone's spins), `Logger` |
| `data` | `SpinStore` (the spin database), `ShareStore` (its sharing tables), `Settings` and its repository, `Backup` |
| `share` | `ShareController` (when to sync), `ServerFinder` (where), `ShareSync` (what), `HttpsTransport`, `ShareLedger` (what must be remembered), `ShareJobService` |
| `feedback` | `Synth` (pure-Kotlin sound synthesis), `SoundEngine`, `Haptics`, `Feedback` |
| `service` | `AutoSpinService` |
| `ui` | Compose screens: `machine` (cabinet, reels, controls, celebrations), `history`, `detail`, `stats`, `settings`, plus `AppRoot`, `ImportDialog`, `theme`, `components` |

## A spin, start to finish

1. **Press.** `SlotMachine.press()` refuses if the reels are moving (the screen then buzzes "not
   now"). Otherwise it takes a new `SpinId` from `SpinIdFactory`, which reads 74 bits from
   `SecureRandom`. The last 62 decide the result (`Reels.fromRandom`). The machine builds a
   `SpinPlan` from the symbols showing now to the new ones and publishes a `SpinInProgress` with
   the press time on the monotonic clock (`SystemClock.elapsedRealtime`).
2. **Show.** `MachineRoute` runs a frame loop for that spin. Each frame it computes the elapsed
   time from the same clock, so the reels are always where the plan says, even after the screen
   was away. `ReelWindow` draws positions from `SpinPlan.position` in its draw phase only, so a
   spinning frame costs no recomposition. `CueTracker` turns the plan into ticks, reel stops, the
   tease and the final "done", and `Feedback` plays the sound and haptic for each.
3. **Finish.** When the plan's last bounce ends, the machine clears `spinning`, shows the new
   symbols and only then records the spin. History and the counters therefore never give a result
   away while the reels are still turning. On "done", a winning spin starts `Celebration`.
4. **Auto spin.** A coroutine in the application scope waits for the machine to be idle, waits a
   pause that depends on the last result (0.55 s, 2.2 s for a win, 6.5 s for a jackpot, scaled by
   speed), and presses. If background spinning is off it waits for the app to be visible again.

## Reel motion

`SpinPlan` places reel stops 1150 ms after the press and then every 330 ms (scaled by the speed
setting). Each strip accelerates linearly, cruises at about 35 symbols a second, then slows with
speed falling as (1 − w)², which glides it to a stop exactly on its symbol, and finishes with a
small damped bounce. The distance is a whole number of turns plus the offset to the target, chosen
so every reel runs at a similar top speed. Positions are pure functions of time, which makes them
testable: the tests check that every reel lands exactly on its symbol at every speed, never moves
more than a symbol and a half per frame, and that tease and cue timing are right.

**Tease.** If reels 1–3 are three of a kind or the start of an unbroken run with room to reach
five on its ladder, reels 4 and 5 spin 1.1 s longer each and crawl in over 1.5 s. If only reels
1–4 hold three of a kind or such a run, reel 5 does. A tease happens on about 1 spin in 230.

## Storage

**Spins** live in `spins.db`, opened with the platform `SQLiteOpenHelper` in write-ahead-log mode.
No Room, no annotation processing: nothing for AGP 10 to break.

```sql
CREATE TABLE spins (
  seq INTEGER PRIMARY KEY,        -- row number on this phone
  id_hi INTEGER NOT NULL, id_lo INTEGER NOT NULL,   -- the UUIDv7
  at INTEGER NOT NULL,            -- Unix ms, from the ID
  reels TEXT NOT NULL,            -- e.g. 'QX3Q9', for reading the file by hand
  outcome INTEGER NOT NULL,       -- Outcome.code
  tier INTEGER NOT NULL,          -- 0 nothing, 1 win, 2 jackpot
  auto INTEGER NOT NULL,
  shared INTEGER NOT NULL DEFAULT 0,                -- 1 once the sharing server has it
  UNIQUE (id_hi, id_lo));
CREATE INDEX spins_time ON spins (at, seq);
CREATE INDEX spins_tier ON spins (tier, at, seq);
CREATE INDEX spins_unshared ON spins (at, seq) WHERE shared = 0;

CREATE TABLE share_state (name TEXT PRIMARY KEY, value TEXT NOT NULL);   -- epoch, cursor, address, ETag, times
CREATE TABLE world_totals (outcome INTEGER, auto INTEGER, spins INTEGER, PRIMARY KEY (outcome, auto));
CREATE TABLE world_wins (id_hi INTEGER, id_lo INTEGER, at INTEGER, tier INTEGER, auto INTEGER, PRIMARY KEY (id_hi, id_lo));
CREATE INDEX world_wins_time ON world_wins (tier, at);
```

- Writes go through one thread, so the in-memory `SpinStats` stays exactly in step: it's loaded once
  with a `GROUP BY` at start-up and then updated per spin.
- History pages are keyset queries on `(at, seq)`, 100 rows at a time, so page 10,000 is as quick
  as page 1. Jackpot and winner lists use the `tier` index.
- Imports insert in batches of 5,000 per transaction with `INSERT OR IGNORE`, so a spin already
  present is skipped, then reload the totals.
- `outcome` codes are stored, so they must never change. New outcomes get new codes.
- Version 2 added sharing. `onUpgrade` adds the column and tables to a version 1 file; spins are never
  dropped.
- Other people's spins never enter `spins`. Of theirs, only counts per outcome and the newest 200 wins
  and 200 jackpots are kept, so the file doesn't grow with the server.

**Settings** are one JSON file written atomically by Jetpack DataStore
(`files/datastore/settings.json`). Reading is lenient: missing fields take their defaults, unknown
fields and enum values are ignored, and a damaged file is replaced with defaults.

## Export and import

See [export-format.md](export-format.md). `ExportCodec` encodes a `SpinTable` (parallel primitive
arrays, about 17 bytes a spin in memory) and decodes with plain-language errors. `Backup` decides
the route: clipboard up to 250,000 characters, share-sheet text up to 100,000, otherwise a file
through a `FileProvider` (`cache/exports/`), plus Storage Access Framework save and open. An
import goes through `ImportState` (reading, preview, importing, done or failed), shown by one
dialog in `AppRoot`, so a share from another app works from any screen.

## Sharing with everyone

[sharing.md](sharing.md) describes what goes over the wire. In the app:

- `ShareController` runs while `Settings.shareSpins` is on, which only the notice's button turns on. One
  coroutine syncs at a time: on opening, when the network returns, every 5 minutes on screen, every 15
  while auto spin runs hidden, and on request. Failures back off (1, 5, 30, 120 minutes, plus up to 20%)
  and `Retry-After` is honoured, even for a tap. It touches nothing the game uses except by reading spins.
- `ServerFinder` uses the address the player chose, or the last one that worked, or the `homepage` of
  the `kusl/myblazorplayground` repository from GitHub's public API. A new address counts only after it
  has answered as a bridge. Discovered addresses must be plain `https` and public: `PublicOnlySockets`
  checks the address actually connected to, so a name that points into a private network gets nothing.
- `ShareSync` pulls, then pushes, then pulls what it pushed. Everyone's totals are therefore always
  exactly what the channel held. A page's counts, winners, `shared` marks and cursor are saved in one
  transaction, so being killed at any point loses and doubles nothing.
- `ShareJobService` sends what is left after the app is closed, once there is a network.
- Requests and answers, retries, address changes and skipped records are logged under `Share`,
  `ShareSync`, `ServerFinder`, `BridgeClient`, `ShareStore` and `ShareJob`.

## Sound and haptics

`Synth` renders nine effects (tick, slow tick, reel stop, tease, win, jackpot, coin, press, deny)
as 16-bit mono PCM at 22,050 Hz using additive synthesis: sines with exponential envelopes,
bell-like partials and a little seeded noise. `SoundEngine` writes them once to the cache as WAV
(file names carry a version, so a changed sound regenerates) and plays them with `SoundPool` using
game audio attributes; `MainActivity` routes the volume keys to the media stream. Ticks change
pitch per reel and stops rise slightly from reel to reel.

`Haptics` uses `VibratorManager` on Android 12+, composed primitives (`LOW_TICK`, `THUD`, `CLICK`,
`QUICK_RISE`, `SLOW_RISE`) when the motor supports them, predefined effects on Android 10+, and
timed waveforms before that.

Both play only from the machine screen, so nothing sounds or buzzes while the app is in the
background.

## Auto spin in the background

`AppContainer` starts `AutoSpinService` when auto spin turns on (which only happens from the
visible app, so Android 12's background-start limits never apply) and the background setting is
on, and stops it when either turns off. The service is a `specialUse` foreground service: it does
no work, it only keeps the process alive, shows the count, and offers Stop. It also posts a
notification for a jackpot that lands while the app is hidden.

## Logging

`core/Logging.kt` is a small facade: `Logger(tag)` with `v`, `d`, `i`, `w`, `e`, taking the message
as a lambda so nothing is built below the threshold. Sinks are logcat (`MySlots.<tag>`) and
`RecentLogs`, a 2,000-line ring buffer shown in Settings. Release builds log from INFO, debug builds
from DEBUG. Uncaught exceptions are logged before the default handler runs. Debug builds also
enable `StrictMode` thread checks.

## Navigation and layout

`AppRoot` holds two saveable values: the tab and the open spin's ID. Phones get a bottom
`NavigationBar`; windows 600 dp and wider get a `NavigationRail`. The machine screen switches to a
side-by-side layout when the window is wide and landscape. Nothing locks the orientation. The app is
edge to edge, uses predictive back (`enableOnBackInvokedCallback`), and gives the reels, buttons,
counters and result live-region descriptions for TalkBack.

## Build and AGP 10 readiness

- Gradle 9.9.4 wrapper, AGP 9.5.3 with built-in Kotlin, Kotlin 2.5.0, configuration cache and build
  cache on: the same setup that builds kusl/matchthreekotlin on GitHub Actions.
- No `org.jetbrains.kotlin.android`, no kapt or KSP, no legacy variant API, and none of the AGP 9
  opt-out flags that AGP 10 removes.
- `compileSdk` uses the new DSL with the 37.1 minor level (Compose 1.13 requires it); `targetSdk`
  is 37 and `minSdk` 26.
- Version code and name are set through `androidComponents.onVariants`.
- R8 with resource shrinking; obfuscation off so stack traces stay readable.
- Icons are vector drawables from Material Symbols, not the discontinued `material-icons-extended`
  library. Sounds are synthesized, so the APK has no audio assets.

## Tests

| Test | Covers |
|---|---|
| `OutcomeTest` | All 60,466,176 results counted against the odds table; examples of every outcome; separate letter and digit ladders; winning reels; formatting |
| `SpinIdTest` | UUIDv7 layout, parsing, ordering, monotonic factory, symbols from `rand_b`, uniform symbols per reel |
| `SpinPlanTest` | Distance curve, exact landing at every speed, smooth motion, tease rules, cue order and spacing, joining mid-spin |
| `ExportCodecTest` | Round trip, size per spin, empty and single exports, sorting and de-duplication, whitespace and alphabet tolerance, damage and version messages, import summary, the documented payload and its record ID, hostile payloads |
| `SlotMachineTest` | Locked button while spinning, auto spin, stop on jackpot, pause while hidden, restore, a failing store |
| `LoggingTest` | Lazy messages, levels, ring buffer, broken sinks |
| `SynthTest` | Every sound audible, unclipped, click-free and deterministic; WAV header |
| `BridgeProtocolTest`, `BridgeClientTest` | The server's test vectors, newer servers, addresses, backoff, what every kind of failure means |
| `WorldTallyTest` | Counting shared spins, spins dated in the future, keeping only the newest winners |
| `ShareSyncTest` | Two phones against a fake server: several pages, small limits, garbage, lost answers, being killed, a server that starts over, the monthly re-read |
| `ServerFinderTest`, `HttpsTransportTest` | Discovery, moved and stale addresses, GitHub refusing; real sockets, chunked answers, limits, timeouts, private addresses |
| `ShareControllerTest` | Nothing before opting in, timing, backoff, pauses, offline, turning off, handing over to the system |
| `ShareStoreTest` (Robolectric) | Upgrade from version 1, unsent spins, pages, starting over, pruning, a whole sync through the database |
| `SettingsTest` | Defaults (sound and haptics on, sharing off), lenient JSON |
| `SpinStoreTest` (Robolectric) | Order, filters, keyset pages, newer spins, find, totals, imports that skip duplicates, restart |
| `ScreensTest` (Robolectric) | Machine counters and button, refused press message, auto count, History rows and filters, empty jackpot list, spin detail odds, Stats, Settings |
| `ShareScreensTest` (Robolectric) | The notice comes first, status lines, choosing a server, everyone's page, someone else's spin |

Run them with `./gradlew testDebugUnitTest`. Both workflows run them before building.
