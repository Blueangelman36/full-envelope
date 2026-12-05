# Notes for coding agents

Read the owner's rules first: `Blueangelman36/ai-skills` → `AGENTS.md`, then the
`android-apps`, `project-kickoff` and `test-and-ship` skills.

## What this is

An original Android flight simulator for high-performance jets (see README). It is
inspired by 2009-era mobile flight simulators, but it is not a copy of any of them: keep
every name, model, texture and UI original. Aircraft are described by class ("stealth
fighter"), with public, approximate figures.

## Build and test

There is no Android SDK on the owner's PC; CI is where things build. Locally, if you have
JDK 21, the SDK and Gradle 9.7.1:

```bash
gradle testDebugUnitTest assembleDebug
```

The flight-model tests print what they measured. Read those numbers in the CI log, not
only pass/fail.

## Things that look odd and must stay

- **The release build has no debug-key fallback.** A debug key differs per machine and per
  CI run, and Android refuses an update signed with a different key ("App not installed").
- **`applicationId` (in `release-kit.properties`) is not the app's name** and must never
  change once a signed build is installed. Rename the app with `appName` only.
- **`versionCode` comes from `GITHUB_RUN_NUMBER`.** Never hard-code it.
- **Physics stays free of Android imports**, so it runs in JVM unit tests.
- **The simulation steps at a fixed 240 Hz** (`FlightSim.STEP`). The gear springs are
  stiff; a larger step makes them unstable.
- **Positions are doubles and rendering is camera-relative.** Converting world positions
  to float before subtracting the camera makes everything jitter far from the origin.
- **The ground pattern offset wraps at 48 km**, so every pattern size in the ground
  shader must divide 48,000 m (fields 400, rows 5, roads 2400, woods 1500, light 6000 and
  960, grain 25). A size that doesn't makes the whole ground jump when the camera crosses
  a wrap boundary.
- **Shaders live in `render/Shaders.kt` as `const val NAME_VS` / `NAME_FS`** so
  `tools/check_shaders.py` can compile them in CI. Keep that naming, and no `$` inside.
- **The lit shader's fourth colour channel is gloss** (0 matt to 1 glass); below zero
  marks a light (drawn unlit at full brightness). For the flame (`uUnlit`) it is opacity.
- **HUD labels scale from `baseText`, never from the paint's current size.** label() sets
  the paint's size, so scaling from it shrank the text to nothing within a second (0.1.6).
- **Tilt is measured against the calibration taken at each flight start**, not against
  absolute upright, because people hold phones tilted back.
- **The fly-by-wire integrator starts from the current elevator at lift-off**
  ("bumpless transfer"); without it the nose jumps as the wheels leave the ground.

## Coordinates

- World: NED, x north, y east, z down, metres. Runway from (0,0) to (3000,0), heading north.
- Body: x forward, y right wing, z down. Positive elevator = trailing edge down (nose down);
  positive aileron = roll right; positive rudder = yaw right.
- GL: x = east, y = up, z = south.
