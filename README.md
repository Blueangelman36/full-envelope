# Full Envelope

*A working name. It may change; the app's identity on the phone won't.*

A flight simulator for Android phones, about flying high-performance jets through their
whole flight envelope: from a standstill on the runway to beyond Mach 2, and from the
ground to the edge of space. You fly by tilting the phone. Built in the spirit of the
2009-era mobile flight simulators: real physics on a phone, not an arcade game. All art,
code and aircraft models here are original.

**Status: Phase 0** (2026-12-06). One aircraft (a stealth fighter in the F-22 class) with
moving control surfaces, gear, flaps and speed brake; an airfield in farmland, with hills,
lakes and a mountain range; tilt or touch controls, a HUD, five camera views you can move.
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
  Tap **GEAR** once you're climbing (it takes about 4 seconds to come up), and **FLAPS**
  to bring the flaps up. Flaps blow back on their own above about 250 knots.
- **Land**: **MENU → Final approach** practises just the landing. Gear down, flaps down
  (**FLAPS DN**), about 150 knots,
  aim for the near end of the runway, ease the nose up just before touchdown, throttle to
  idle, **BRAKE**.
- The fly-by-wire system holds the attitude when the phone is centred, and limits you to 9 g.
- **VIEW** cycles the cameras: chase (follows smoothly), locked (bolted to the jet), cockpit,
  fly-by (watches you pass) and tower.
- **Move the camera**: drag anywhere that isn't a control to swing the camera round the jet
  (in the cockpit: to look round); pinch to zoom; double-tap to put it back. It stays where
  you leave it, for each view, even after you close the app.
- **SPD BRK** raises the speed brake on the jet's back. **R** under the altitude is your
  height above the ground below (radar altimeter), shown under 5,000 ft.
- **Back** opens the menu; back again quits.
- Prefer thumbs? **MENU → Controls** switches to a touch stick: drag anywhere on the right
  half of the screen. (The camera then moves from the left half.)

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
- **World** (`physics/Terrain.kt`): one height function for the whole world: flat around
  the airfield, rolling hills, lakes, and mountains up to about 3,300 m from 30 km out
  (always a range to the north-east). The flight model lands and crashes on it; the
  renderer draws the very same function on the GPU.
- **Graphics** (`jetsim/render`): OpenGL ES 3. Everything is drawn relative to the camera
  in double precision, so nothing jitters far from the runway.
  - Terrain: 12 nested grids around the camera, each twice as coarse as the last, out to
    500 km, with the Earth's curvature. Fields, crop rows, hedges, woods, roads, lakes that
    reflect the sky, rock on steep slopes, snow on the peaks.
  - Sky and haze: haze thins with height, and the ground fades into exactly the sky's
    colour at the horizon. From high up the horizon drops and the sky darkens.
  - The jet: smooth skin with sharp chines, panel lines and two-tone grey; reflections of
    the sky; a see-through gold canopy with a pilot inside; flaperons, ailerons,
    leading-edge flaps, rudders and tailplanes that move with the controls; a speed brake;
    gear that swings down out of bays with doors, struts that compress; navigation lights
    and strobes; a shadow on the ground in its own shape.
  - Lit, ragged cumulus; contrails above about 25,000 ft; wingtip vapour in hard pulls; an
    afterburner plume with shock diamonds and glowing nozzles.
  - CI compiles every shader before building, since a shader error would only show on the
    phone.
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
| 4 | More airports, time of day, wind, turbulence, weather, failures (terrain and clouds came early) | |

## What the tests check

`gradle testDebugUnitTest` (CI runs it on every push) flies the simulator with scripted
inputs and checks: the atmosphere against the 1976 standard tables at 0, 10, 20 and
30 km; sitting still on the runway; taking off with afterburner within the runway length;
hands-off flight staying level; full right stick rolling right; pulling up within the 9 g
limit; reaching at least Mach 1.7 (but less than 2.6) at 45,000 ft with afterburner;
supercruise above Mach 1.3 without it; crashing when flown into the ground; a tail slide
staying numerically sound; landing from the approach with flaps; the gear taking seconds
to travel; flaps blowing back at speed; flying into a hill crashing on the hill, not at
sea level; and the terrain itself: flat at the airfield, nothing high within 25 km,
mountains to the north-east, no cliffs, and the coarse version used for distant ground
keeping the same shape. Each test prints what it
measured into the CI log.

## What is not verified

- **Nothing has run on a phone yet.** Frame rate, tilt directions and how the controls
  feel are untested. If pitch feels backwards, **MENU → Pitch: inverted**.
- The aircraft's numbers are approximate public figures for its class plus textbook
  stability values, tuned until the tests pass. They are not manufacturer data.
- The second graphics pass (2026-12-06: terrain, new model with moving parts, camera
  controls) has been compiled and its shaders validated, but not yet seen on a phone.
  In particular: how fast the terrain draws on a mid-range phone; whether the phone's
  GPU computes the terrain exactly as the flight model does (it should: integer hashing
  on both sides, but only a phone can show it); and phones without a stencil buffer
  (terrain and shadow still draw, with small flaws).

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
