# Full Envelope

*A working name. It may change; the app's identity on the phone won't.*

A flight simulator for Android phones, about flying high-performance jets through their
whole flight envelope: from a standstill on the runway to beyond Mach 2, and from the
ground to the edge of space. You fly by tilting the phone. Built in the spirit of the
2009-era mobile flight simulators: real physics on a phone, not an arcade game. All art,
code and aircraft models here are original.

**Status: Phase 0** (2026-12-05). One aircraft (a stealth fighter in the F-22 class), a
runway and surrounding countryside, tilt or touch controls, a HUD, three camera views.
This phase exists to answer one question: can a phone fly a physically modelled jet
smoothly from a standstill to Mach 2 at 45,000 ft? See [the plan](#plan).

## Install it (easiest way)

You need: this repository's signing key set up once (step 1), then just your phone.

### 1. Make the signing key (once, ever; about 2 minutes, on your PC)

Android only installs an update if it is signed with the same key as the copy already on
the phone. This makes that key and hands it to GitHub, so every build is signed the same.

1. Open **PowerShell** (Start, type `PowerShell`, Enter).
2. Run these two lines:

   ```powershell
   cd C:\Projects\x-plane
   powershell -ExecutionPolicy Bypass -File tools\make-signing-key.ps1
   ```

3. Choose a password when asked (typed twice; it isn't shown).
4. **Back up** `Documents\jetsim-release.p12` and its password somewhere safe outside the
   project folder, such as a password manager. Lose them and future versions can't install
   over the app; you'd have to uninstall it first.

### 2. Build it

On GitHub: **Actions → Build APK → Run workflow → Run workflow**. It takes about 5 minutes.
(Every push to `main` also does this.)

### 3. Install it on your phone

1. On the phone, open the repository's **Releases** page and tap the newest `.apk`.
2. Android warns that your browser isn't allowed to install apps. Tap **Settings**, turn on
   **Allow from this source**, go back, tap **Install**.
3. Open **Full Envelope**. It starts on the runway with the brakes on.

To update later: install the newer `.apk` the same way. Settings are kept.

## How to fly

- **Hold the phone in landscape like a steering wheel.** Turn it to roll. Tip the top edge
  away from you to lower the nose; tip it towards you to raise it. Wherever you hold the
  phone when a flight starts counts as "centre"; **MENU → Centre the tilt here** resets it.
- **Throttle**: the slider on the left. The orange top part is afterburner.
- **Take off**: tap **BRAKE** to release the brakes, slide the throttle to the top, keep the
  phone level. At about 155 knots, tilt it towards you gently to raise the nose about 10°.
  Tap **GEAR** once you're climbing.
- **Land**: **MENU → Final approach** practises just the landing. Gear down, about 150 knots,
  aim for the near end of the runway, ease the nose up just before touchdown, throttle to
  idle, **BRAKE**.
- The fly-by-wire system holds the attitude when the phone is centred, and limits you to 9 g.
- **VIEW** cycles chase, cockpit and tower cameras. **Back** opens the menu; back again quits.
- Prefer thumbs? **MENU → Controls** switches to a touch stick: drag anywhere on the right
  half of the screen.

## How it works (simple breakdown)

- **Physics** (`app/src/main/java/jetsim/physics`): plain Kotlin, no Android code, so it is
  tested on a PC. A six-degrees-of-freedom rigid body stepped 240 times a second.
  - Air: the 1976 U.S. Standard Atmosphere, sea level to 84 km.
  - Lift and drag: coefficients corrected for Mach number (lift slope falls supersonic;
    wave drag rises from Mach 0.85, peaks just past Mach 1), with stall and post-stall.
  - Engines: thrust falls with air density, rises then falls with intake ram effect,
    afterburner, spool-up time, fuel burn.
  - Landing gear: three sprung, damped struts with tyre friction, brakes and nose-wheel
    steering. Fuselage, tail and wingtips can scrape or crash.
  - Fly-by-wire: the stick commands pitch and roll rates, limited to 9 g.
- **Graphics** (`jetsim/render`): OpenGL ES 3. Everything is drawn relative to the camera
  in double precision, so nothing jitters far from the runway. A faceted stealth-fighter
  model with glossy canopy and moving tailplanes; farmland with crop rows, hedges, woods
  and roads; an airfield with taxiways, runway and approach lights; scattered cumulus;
  contrails above about 25,000 ft and wingtip vapour in hard pulls; an afterburner plume
  with shock diamonds. CI compiles every shader before building, since a shader error
  would only show on the phone.
- **Phone** (`jetsim/app`): the gravity sensor for tilt, a HUD and controls drawn on top.
- **Delivery**: GitHub Actions runs the tests, builds a signed APK and publishes it to
  Releases. No Play Store, no accounts beyond GitHub, $0.

## Plan

| Phase | What | Status |
|---|---|---|
| 0 | Atmosphere, flight model, one jet, flat world, tilt control, HUD | **built, not yet flown on a phone** |
| 1 | In-app update check, settings, README polish | next |
| 2 | Six aircraft: stealth fighter, swing-wing bomber, flying-wing bomber, Mach-3 reconnaissance jet, heavy bomber, air-launched rocket plane | |
| 3 | Cockpit instruments, more camera views | |
| 4 | Terrain and airports, time of day, wind, turbulence, clouds, failures | |

## What the tests check

`gradle testDebugUnitTest` (CI runs it on every push) flies the simulator with scripted
inputs and checks: the atmosphere against the 1976 standard tables at 0, 10, 20 and
30 km; sitting still on the runway; taking off with afterburner within the runway length;
hands-off flight staying level; full right stick rolling right; pulling up within the 9 g
limit; reaching at least Mach 1.7 (but less than 2.6) at 45,000 ft with afterburner;
supercruise above Mach 1.3 without it; crashing when flown into the ground; a tail slide
staying numerically sound; and landing from the approach. Each test prints what it
measured into the CI log.

## What is not verified

- **Nothing has run on a phone yet.** Frame rate, tilt directions and how the controls
  feel are untested. If pitch feels backwards, **MENU → Pitch: inverted**.
- The aircraft's numbers are approximate public figures for its class plus textbook
  stability values, tuned until the tests pass. They are not manufacturer data.
- The graphics pass of 2026-12-05 (clouds, trails, new model, airfield) has been
  compiled and its shaders validated, but not yet seen on a phone.

## Troubleshooting

**"App not installed" when updating.** The installed copy was signed with a different key
(for example a debug build from a run's artifacts). Uninstall it, then install the release.
Every release is signed by the key whose certificate SHA-256 is
`53c2f520985cd2ab6fc57a3a3317507254a75cc9aaa6a38bf8fbaea1d7071e43` (first release, build-6,
2026-12-05); the build log's "Show which key signed the APK" step prints it for each build.

**The build fails at "Check the release key is set up".** Step 1 hasn't been done, or a
secret is misnamed. The run still has a debug APK under **Artifacts**, which installs but
won't update cleanly later.

**The aircraft drifts or turns with the phone held still.** Centre the tilt: **MENU →
Centre the tilt here**, holding the phone how you want "level" to feel.

## Building it yourself (optional)

Needs JDK 21, the Android SDK (platform 37.2) and Gradle 9.7.1. CI is the reference:
[.github/workflows/build.yml](.github/workflows/build.yml).

```powershell
cd C:\Projects\x-plane
gradle testDebugUnitTest assembleDebug
```

## Project layout

```
app/src/main/java/jetsim/physics   flight model (pure Kotlin, unit-tested)
app/src/main/java/jetsim/render    OpenGL ES renderer, meshes, shaders
app/src/main/java/jetsim/app       activity, HUD and controls, tilt input
app/src/test/java/jetsim/physics   atmosphere, aerodynamics and handling tests
release-kit.properties             app name and permanent application id
tools/make-signing-key.ps1         one-time signing key setup
.github/workflows/build.yml        test, build, sign, publish
```

## License

MIT
