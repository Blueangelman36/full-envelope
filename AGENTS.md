# Notes for coding agents

Read the owner's rules first: `Blueangelman36/ai-skills` → `AGENTS.md`, then the
`android-apps`, `project-kickoff` and `test-and-ship` skills.

## What this is

An original Android flight simulator for high-performance jets (see README). It is
inspired by 2009-era mobile flight simulators, but it is not a copy of any of them: keep
the names, code, textures and UI original. Aircraft are described by class ("stealth
fighter"), with public, approximate figures. Since 2026-12-22 the owner wants each 3D model
as close as possible to the real aircraft of its class, so shapes and paint follow photos
and three-view drawings. Since 2026-12-23 the owner also wants the markings the real ones wear (USAF,
NASA, the star and bars, tail numbers), so those are on the aircraft. Names in the menus and
text stay by class, and the app itself must not look like a NASA or Air Force product: no
agency logos on its icon, menus or releases.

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
- **The terrain height function exists twice**: `physics/Terrain.kt` (flight model) and
  `TERRAIN_GLSL` in `render/Shaders.kt` (drawing). Change both together, number for
  number, or the jet lands on ground drawn somewhere else. The lattice hash is 32-bit
  integer arithmetic on purpose (GPU float hashes differ between phones), with +65536
  added so GLSL never converts a negative int to uint.
- **The ground pattern offset wraps at 48 km**, so every pattern size on `vWrap` in the
  terrain shader must divide 48,000 m (the list is in the comment above TERRAIN_FS). A
  size that doesn't makes the whole ground jump when the camera crosses a wrap boundary.
  Heights, lakes and mountains use the unwrapped `vWorld` instead.
  **The random numbers must repeat too**, not only the pattern: field numbers are taken mod
  120, and `tnoise(p / size)` reads a 240-patch table, so 240 x size must divide 48,000
  (`SceneryTest` checks it). Until 2026-12-22 they didn't, and every field changed colour at
  a wrap boundary. Noise in patches over 25 m uses `land` (unwrapped).
- **Airports** (since 2026-12-24): `Airport` has the places, `Field` what stands at each, all in the airport's own frame (x
  along the runway from its start, y right, z down from its surface); `Airport.place` turns it into the world. The home
  field's own frame is the world's. Never write a runway's position as numbers: ask `Airport` or `Field`.
- **The ground is levelled round each airport in both height functions**, with the airports' numbers
  written out again in TERRAIN_GLSL (`AirportGroundTest` compares them). `Terrain.distanceToRunway` is the home field's alone, because the
  hills, lakes and mountains are laid out round it: using the nearest runway there would move them. For
  keeping clear of a runway use `clearing`, in both copies.
- **Coarse drawing grids level a wider patch** (1.5 x spacing), or their triangles cut through a runway in the mountains.
- **`Route.from` counts at a reset, `Route.to` at once.** Names saved on phones: `Airport` (`takeOffFrom`, `landAt`). Never rename one.
- **The strip must stay clear of the mountain run's rings** (10 km now), and is too short on purpose for
  all but the fighter: `Airport.isLongEnoughFor` is what the menu warns from, and the test measures it.
- **The villages exist twice**: painted by TERRAIN_FS and, within 7 km of the runway, as houses from
  `Villages.kt`, with the same hashes and sizes. Change both together (`SceneryTest` compares the numbers), and
  look at one from 300 m: a mismatch shows as houses beside their painted shadows.
- **Close rock is plain layered noise** (`onFace`). Lines drawn where noise crosses a level were tried and look like marble
  or map contours.
- **Ground noise is a texture** (`Meshes.noiseTable`, `uNoise`). Working it out in the shader
  instead cost 4 to 6 ms a frame on a laptop's graphics chip.
- **Treetops are a texture too** (`Meshes.treetops`, `uTrees`, 240 m square, on `vWrap`): which
  way each crown leans, its height, its tone. The height must average 0.5, or woods change
  brightness where the crowns get too small to see. `treeK` in TERRAIN_FS is how much of the
  pixel is trees: anything painted over the ground afterwards must lower it, or it gets bumps.
- **Texture units**: 0 cloud shadows, 1 ground noise, 2 the aircraft's shadow map, 3 treetops.
- **The aircraft's shadows on itself** come from `SceneRenderer.drawShadowMap`, a 1024-square
  depth picture from the sun, drawn before the main picture; `uShadowTexel` 0 turns them off
  (Graphics Low, or a phone that can't make the map). Only the pilot's aircraft and one joined to
  it are in it. The shadows on the ground are still flattened copies of the mesh.
- **The sky is drawn after everything solid**, at depth 1, so covered sky costs nothing. Clouds
  and flames come after it.
- **Clouds**: puffs of one tile (`Meshes.cloudTile`), with an index order for each of 16
  directions of view (`cloudOrders`) so that near puffs cover far ones. Light and rim glow follow
  the whole cloud (`vLump`), not each puff, or clouds look like froth.
- **`dither()`** in sky, haze and clouds hides colour bands. It looks pointless; leave it.
- **The aprons** (`Meshes.buildings`, `Field.parked`) are on level ground, which their
  shadows assume. Parked aircraft stand by `AircraftModels.stance` (legs at full length), not by
  the flight model's resting height, which would sink their wheels.
- **Terrain grids are snapped to twice their own spacing** and drawn finest first. The
  stencil's low 7 bits hold 127 - level, so a coarser grid only draws where no finer one
  did; bit 0x80 stops the shadow darkening a pixel twice. Unsnapped grids make hills swim.
- **Shaders live in `render/Shaders.kt` as `const val NAME_VS` / `NAME_FS`**, built with
  `+` from raw strings and shared snippets (`NOISE_GLSL`, `TERRAIN_GLSL`, `ATMOS_GLSL`).
  `tools/check_shaders.py` assembles them the same way and compiles them in CI. Keep that
  naming and form, and no `$` inside.
- **The lit shader's fourth colour channel is gloss** (0 matt to 1 glass); below zero
  marks a light (drawn unlit at full brightness). For the flame (`uUnlit`) it is opacity.
  Gloss 0.25-0.35 means aircraft skin (0.27 body, 0.32 wing): with `uDetail` on, it gets
  panel lines and wear, set per aircraft by `SkinStyle` (`uSkin`, `uTwoGreys`). Gloss above 0.95 is glass (see-through face-on).
- **Aircraft parts turn about hinges** (`Part.pivot`, `Part.axis`): a positive angle about
  a +y hinge moves a trailing edge down; hinge axes are turned to point right (+y), or up
  for the fins, so one angle moves both sides alike. `SceneRenderer.partAngle` has the
  signs for each part.
- **Triangles are wound to agree with their normals.** The lit shader flips the normal on a
  back face, so a mirrored panel wound the other way is lit from the wrong side: the right
  half of every aircraft was dark until 2026-12-22. `quadN` swaps the winding itself; a mesh
  built vertex by vertex must get it right (`AircraftModelsTest` checks the aircraft).
- **The flame's soft edge is measured round its own axis** (`uUnlit` in the lit shader). A
  plain face-on fade makes the plume vanish from straight behind, where the chase camera is.
- **Uniform locations are cached** (`SceneRenderer.loc`) and the cache is cleared in
  `onSurfaceCreated`: a new GL context has new programs, and Android may reuse their numbers.
- **Since 2026-12-23 the owner wants it to look like a simulator, not a game**: figures belong on
  instruments or in the one strip, colours stay muted, and green is for the head-up display only.
- **HUD space is planned**: figures go in the strip along the top (`HudView.drawStrip`), warnings in
  the one row under it, and nothing crosses the aircraft unless **Flight symbols outside** is on.
  The strip is left out only while the head-up display can be read (`GlassSight.readable`). Buttons are drawn smaller than they respond (the insets in `HudView.down`); keep both when
  moving them. A control an aircraft lacks isn't drawn, and touches there move the camera.
- **The flight symbols come from the camera that drew the frame** (`GlassSight`, made in
  `SceneRenderer.draw`): they are directions in the world, not offsets on the screen, so the horizon
  line lies on the horizon at any zoom. In the cockpit they are cut off at the glass, whose
  corners are `Cockpits.GLASS_*`: the frame in the 3D model uses the same numbers.
- **Cockpits** (`Cockpit.kt`): `build` is the still part, `live` everything that moves, drawn
  afresh 30 times a second with a `Pen` into one array of `LIVE_FLOATS`. `CockpitTest` prints what
  each aircraft needs. `Pen` leaves a letter it has no shape for
  blank, so format figures with `figures()`, never `format()`: many phones write 0,69. Layers on a panel are
  millimetres apart (`lift`): two at the same lift flicker.
- **Cockpit layouts** (`Cockpits.of`) follow photos of the real panels, looked at on 2026-12-23. `Dial` is in
  order: round ones, then square ones from `GEAR`, then screens from `FLIGHT_SCREEN`; `square`
  and `isScreen` depend on it. `topEdge` is the panel's upper edge (the rocket plane's is an arch);
  `CockpitTest` keeps every instrument below it. The first `LIT` captions light up, so new ones that work go
  before the rest. The throttles and yokes are low on purpose: 4 cm higher they hide the middle panel.
- **Windows and the nose outside** (`CockpitWindows.kt`, since 2026-12-24): `of` has one `WindowPlan` for each
  aircraft, after photos. The single-seaters must stay different from each other: they shared one frame before,
  and the owner said they felt like the same aircraft. Bend frames with `tube` and `sheet`; separate cylinders
  left steps and open ends in mid-air, which the owner saw on the phone.
- **`PartKind.PROW` is a copy of `NOSE`**, cut along the windscreen's foot, drawn in the cockpit view only. `NOSE`
  is what is seen from outside. Paint on the nose keeps 1 to 8 mm above the skin in `heldDown`: at the
  same height the two flicker. An aircraft whose nose can't be seen has no `PROW`.
- **`WindowPlan.meets`** lowers the pilot's copy of the nose to a straight line (swb, m3r, m3b), because the 3D
  models have no step at the windscreen. `foot` must lie on the skin, or on that line, to 3 cm.
  Moving `cockpit` in `AircraftSpec` moves all of it, since places are measured from the eye.
- **`CockpitPlan.low`** sets a panel lower (the fighter's and the rocket plane's) so the nose shows over it.
- **The cockpit's depth is drawn before the ground**, with no colour, pushed back by a polygon
  offset. It looks redundant; without it a cockpit frame takes 6 to 10 ms longer on a laptop.
- **`film()` is the last step of every shader that draws the world**, before `dither()`. A new
  shader without it will look too bright and too colourful beside the rest.
- **HUD labels scale from `baseText`, never from the paint's current size.** label() sets
  the paint's size, so scaling from it shrank the text to nothing within a second (0.1.6).
- **Tilt is measured against the calibration taken at each flight start**, not against
  absolute upright, because people hold phones tilted back.
- **The fly-by-wire integrator starts from the current elevator at lift-off**
  ("bumpless transfer"); without it the nose jumps as the wheels leave the ground.

- **The update check depends on three things staying as they are**: the repository is
  public (GitHub's releases API is read without a token; never put one in the APK), release
  tags are `build-<versionCode>`, and the APK is named after the repository
  (`BuildConfig.APK_NAME`, from `GITHUB_REPOSITORY`, matching `dist/<name>.apk` in
  build.yml). Change one and phones stop being offered updates, silently.
- **`MiniJson` instead of a JSON library or `org.json`**: the app has no dependencies on
  purpose, and `org.json` is a stub that throws in the PC unit tests.
- **Settings keys `touchStick` and `invertPitch` predate `Settings`** and keep their names
  so existing phones keep their choices. A saved enum name that no longer exists falls back
  to the default; renaming an enum constant resets that setting.
- **The Graphics setting shrinks the GL surface** (`holder.setFixedSize`); the HUD is a
  separate view at full resolution. Anything that maps HUD pixels to 3D angles must use the
  HUD's own size, never the GL surface's.

- **Seven aircraft share one flight model** (`Aircraft.all` in `physics/AircraftSpec.kt`).
  Fly-by-wire gains are scaled by each aircraft's inertia over its control power, relative
  to the fighter (`FlightSim.pitchNorm` etc.), so a bomber and the rocket plane respond
  alike. The fly-by-wire feeds forward 80% of the elevator that trims the current angle of
  attack (`trimElevator`); without it the integrator winds up too slowly at high dynamic
  pressure and the rocket plane couldn't pull 2 g at Mach 2. It also stops pulling at 85% of
  the stall angle. `AircraftTest` flies every aircraft through the same checks: change one
  aircraft's numbers and run the whole set.
- **Aircraft positions are written in the drawing's coordinates and end with
  `.balancedAt(cg)`**, which shifts them so that everything outside `AircraftSpec` is measured
  from the centre of gravity. The model builders get `spec.onDrawing()` and work in drawing
  coordinates; `AircraftModels.build` shifts the finished parts. To move the balance point,
  change `cg` only. Until 2026-12-22 the drawing's origin was used as the centre of gravity,
  up to 4.7 m from where it belonged, and the wheels had been placed to suit it.
- **Gear springs are stiff enough for the weight on that leg**: compression at rest is 0.12 to
  0.26 m (load / spring rate), damping half of critical. `AircraftTest` checks each aircraft's
  weight share on the front wheels. `braked` is off for nose wheels. Bays and doors are placed
  from `leg.position`, so they follow the wheels.
- **`structurePoints` are read off the 3D model**: `AircraftModelsTest` fails if a part sticks
  out more than 0.45 m beyond them, so update them with the shape.
- **`hotLoss`** (`FlightSim.hotFactor`) cuts thrust when the air reaching the engine is hotter than 1.07 x
  288 K. It is what stops the fighter at Mach 1.2 low down; its `ramCurve` has the loss at height
  taken back out, so change them together. Anything that works out thrust must multiply by both, as
  `thrust`, `trimThrottle` and `engine` do.
- **Gravity comes from `Atmosphere.gravity`** (height and speed), not `G0`, wherever it moves an aircraft.
- **`tsfcWet` is for the whole thrust at full afterburner**, not for the part it adds.
- **Each 3D model must match its flight model**: wheels exactly at `spec.gear` contact
  points, eye at `spec.cockpit`, flames at `spec.nozzles`. `AircraftModelsTest` checks the
  wheels. The fuselage around the cockpit is a separate `NOSE` part, hidden in the cockpit
  view, because the camera is inside it. Look at the **model-previews** artifact of a CI run
  after changing a model (`gh run download <id> -n model-previews`).
- **Moving `cockpit`, `nozzles` or `wingtip` in `AircraftSpec` moves the eye, the flames and
  the trails**, so change them with the model. Gear contact points also change how it lands.
- **Models are built from `ModelKit`** (hull sections, wings, intakes, gear):
  `ModelFighter`, `ModelBombers`, `ModelHighSpeed`, `ModelMach3Bomber`. Gear bays are painted by `gearBay`, a gear
  part, so they only show with the gear down; doors sit 5 cm inside the skin when shut, or
  slivers show outside the hull.
- **Markings are triangles, not a picture** (`Markings.kt`): letters and stars cut along the
  skin's own triangles, laid 1.8 cm off it (2.8 cm for letters on a band) and added to the part
  they fall on, so they turn with it. Each builder calls `Markings.paint` just before
  `ModelKit.shaded`. Only kinds in `Markings.PAINTED` take paint: a panel lying over a marked
  part must be in it, or it hides the mark. Shapes in one mark must meet, not overlap, unless
  they are the same colour. `MarkingsTest` fails if any piece misses the skin or is covered, so
  run it after moving a wing, a fin or a mark.
- **`SceneRenderer.nearFor`** moves the near limit of the fly-by and tower cameras out with
  distance. At a fixed 1 m, depth is too coarse for paint 2 cm off the skin 1 km away.
- **With nothing broken the flight model must come out exactly as before there were failures**: `enginesRunning`
  returns 1 and the yaw is skipped (`enginesWell`). Compare the performance figures the tests print after a change there.
- **Engines are counted from the left wing**, from 0 (`AircraftSpec.engineAt`); `nozzles` are in another order, and the heavy
  bomber has one for two engines. Ask `AircraftSpec.running` whether a nozzle's engine is alive.
- **Telemetry keeps the true speed and height when the readings are dead** (`failures.airData`): what shows them must ask,
  as `Cockpits.air` and `HudView.drawStrip` do. The cockpit's lettering has no J.
- **Lamps** (`NightLights.kt`, since 2026-12-24) are points drawn with LAMP_VS, added to the picture. `Daylight.lamps` is how
  much they show and `Daylight.bright` how bright a white thing in full light is: by day 0 and 1 exactly, so that day
  pictures stay as they were. Anything drawn in a fixed colour that doesn't glow must be multiplied by `bright`.
- **Street lamps exist twice**: `Towns` hangs them, TERRAIN_FS (`street`) paints the light under them, on the same 96 m
  lanes and 48 m steps (`NightTest`). The apron's floodlights too: `Field.masts`, given to LAMPS_GLSL as `uMasts`.
- **An aircraft's lights are found in its mesh** (`NightLights.of`): corners with gloss -1 are a lamp. Gloss -2 is a window: glass
  by day, lit at night. Don't use -1 on an aircraft for anything that isn't a lamp.
- **The moon takes the sun's place** in `Daylight.sun`, and its height must stay above 0 at every hour: shadows and cloud light divide by it.
- **The cockpit is drawn by itself**, after the other parts, because it has its own light (`cabin`, `uCabin`); call `cabin(null)` after it.
- **The light comes from `Overhead`**, made every frame from `TimeOfDay.at(hour)` and the weather. Midday
  must light level ground at about 1 (`SceneryTest`), or every ground colour shifts. `TimeOfDay`'s
  constant names were saved by versions up to 0.1.44 (`timeOfDay`) and still set the first hour: never rename one.
- **Wind: the flight model has two velocities.** Lift, drag, Mach and the needles use the velocity through
  the air (`FlightSim.air`); wheels, ground speed and the flight-path circle use the one over the ground.
  With `Weather.STILL` everything must come out exactly as before there was wind.
- **`Air` belongs to a flight, but the clouds are everybody's**: when a new `FlightSim` takes over, call
  `air.follow(old)`, or the clouds jump and the rocket plane drops into other air than the bomber's.
- **`Storms.ALL` is where the air is rough and where `cloudTile` builds the towers.** Move them there only,
  clear of the runway and its approach (`WeatherTest`).
- **The closed layer's noise exists twice**: `DECK_FS` draws it, `Overcast` tells whether the
  camera is in it. Change both together (`OverheadTest`). Its patch sizes x 240 must divide `Overcast.PERIOD`.
- **`cloudTile(0.3)` is the sky of every version before the weather**, and of the challenges. More cover adds clouds to
  it from a second random series; drawing extra numbers from the first moves every cloud.
- **Storm towers are few, big puffs** because each lies over dozens of others. Marking their solid middles in the
  depth buffer first was tried: no faster, and it left faint outlines.
- **Challenges are flown in `Weather.STILL`**, or best times mean nothing.
- **Rudder help in wind** (`FlightSim`): from 10 m down to the ground it turns the nose along the track, and on the wheels it
  holds against the wind on the fin. Higher up it let the jet drift off the runway; without it
  the big jets weathercocked off it.
- **Weather is saved as figures, not as a preset's name** (`hour`, `weather.*` in `Settings`), so `WeatherKind`
  can be retuned. Never rename a key.
- **Menu bars** (`HudView.Slide`) set `FlightSession.settings` while dragged and save when the finger
  lifts. Their code must read `settings` afresh, not the copy the page was drawn with.
- **Swing-wing parts turn about `Part.swingPivot`** (about +z by side x sweep) before their
  own hinge; gear legs and doors turn by `Part.travel` when retracted. Folding wingtips use the
  same "sweep" numbers (`SweepSpec.foldingTips`), but are `WINGTIP` parts hinged about +x.
- **The wing drop is one simulated aircraft and one that isn't.** The pilot's aircraft is
  always `FlightSession.sim`; the other is `Telemetry.companion`. While they are joined it is
  placed at `AirLaunch.HANG`; after the drop the bomber is a `Carrier`, which follows a path.
  Dropping from the bomber's cockpit replaces `sim` with the rocket plane's
  (`FlightSim.dropRocket`). `AirLaunch.ON_BOMBER_DRAWING` leaves 0.17 m between the rocket
  plane's wingtips and the bomber on each side, so moving it, or reshaping the bomber's inner
  engines, runs them into each other (`AirLaunchTest`).
- **`FLAP_PLUG` is a piece of the heavy bomber's right inner flap**, left out while the rocket plane hangs there
  so its fin has a slot (`NOTCH_HALF` round `ON_BOMBER_DRAWING.y`). `AirLaunchTest.theFinClearsTheWing`
  checks every triangle, hanging and falling.
- **`SceneRenderer.drawParts` takes a `Craft`** (shape, snapshot, place), because two aircraft
  can be in the picture. Don't read `FlightSession.sim.spec` below it.
- **Other aircraft are `Flyer`s, not `FlightSim`s** (`physics/Flyer.kt`): points that roll and
  pull, for a few multiplications a step. `World` owns them and the challenge, belongs to the GL thread,
  and hands out immutable `OtherAircraft` and `ChallengeState`. HUD code reads
  `FlightSession.challenge` and `FlightSession.sky`, never `world`.
- **Traffic near the airport must never cross the runway or its approach** (`Traffic.LOW`,
  `HIGH`, `OVERHEAD`): the user is landing there. `TrafficTest` checks it, so rerun it after moving
  a point; aircraft overshoot corners by several hundred metres.
- **The mountain run's rings are placed by hand against `Terrain.height`** (`MountainRun.GATES`).
  Changing the terrain moves the hills into them; `ChallengeTest` checks each ring's lowest edge,
  the straight line between rings, and that the course can be flown. `Meshes.ring` takes its hole from `RADIUS_M`.
- **Names saved on phones:** `TrafficMode` (setting `traffic`) and `ChallengeKind` (best times,
  `best.<name>`). Never rename a constant. If a challenge gets easier or shorter, its old best
  times stop meaning anything: give it a new constant.
- **A challenge ends when the flight is replaced**: `Command.Reset` and `SelectAircraft` call
  `World.clear`. It flies the fighter without saving that as `Settings.aircraft`.
- **`HudView.asked`** holds back the old flight's crash or finish until the GL thread has begun the
  new one. Without it the menu opens again as soon as you tap **Start it again**.
- **Traffic is drawn from `AircraftModels.solid`**, one mesh for each kind with its wheels up or down;
  the dogfight opponent is a full `Craft`. `uColour` on the trail shader must be set before each
  draw (vapour, smoke, tracers).
- **The airport marker comes from the camera that drew the frame** (`AirportSight`, made in
  `SceneRenderer.draw`), in shares of the picture, so it fits every view and any Graphics
  setting. It lowers distant points by d^2 / 2R as `TERRAIN_VS` does: change both together.
- **The aircraft choice is saved as the spec id** (`Settings.aircraft`: asf, swb, fwb, m3r,
  m3b, hb, rp). Never change an id; an unknown one falls back to the fighter.
- **Only the GL thread replaces `FlightSession.sim`** (on `Command.SelectAircraft` and
  `Command.Drop`), except on a cold start before it runs.

- **When editing files with Python on Windows, pass `encoding="utf-8"`.** The default is
  cp1252, which once turned the HUD's `·` into invalid UTF-8.

## Coordinates

- World: NED, x north, y east, z down, metres. The home field's runway from (0,0) to (3000,0), heading north.
- Body: x forward, y right wing, z down. Positive elevator = trailing edge down (nose down);
  positive aileron = roll right; positive rudder = yaw right.
- GL: x = east, y = up, z = south.
