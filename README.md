# Full Envelope

*A working name. It may change; the app's identity on the phone won't.*

A flight simulator for Android phones, about flying high-performance jets through their
whole flight envelope: from a standstill on the runway to beyond Mach 2, and from the
ground to the edge of space. You fly by tilting the phone. Built in the spirit of the
2009-era mobile flight simulators: real physics on a phone, not an arcade game. All art and
code here are original; the aircraft are modelled from scratch after the real ones of their
class.

**Status: Phase 4** (2026-12-24). Seven aircraft, each with its own flight model and 3D
model with moving parts: a stealth fighter, a swing-wing bomber, a flying-wing bomber, a
Mach 3 reconnaissance jet, a Mach 3 bomber with folding wingtips, a heavy bomber and a rocket
plane that drops from under the heavy bomber's wing and reaches the edge of space. Three airports, in farmland, by a lake and in a mountain range; tilt or
touch controls, a cockpit with working instruments for each aircraft, five camera views you can move; two challenges (a mountain course
and a dogfight); other aircraft in the sky if you want them; wind, turbulence and weather you set yourself, at any hour of the day or night; a settings page; and the app tells
you when a new version is out. See [the plan](#plan).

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

To update later: when a new version is out, the app says so for a few seconds after it
starts, and **MENU** shows **Download Full Envelope 0.1.x**. Tap it, open the downloaded
file, tap **Update**. Settings and camera positions are kept. (Or install the newer `.apk`
from Releases the same way as the first time.)

Want updates without opening the app? [Obtainium](https://github.com/ImranR98/Obtainium)
can watch this repository's Releases page and install new versions for you.

## How to fly

- **Hold the phone in landscape like a steering wheel.** Turn it to roll. Tip the top edge
  away from you to lower the nose; tip it towards you to raise it. Wherever you hold the
  phone when a flight starts counts as "centre"; **MENU → Centre the tilt here** resets it.
- **Throttle**: the slider on the left. The orange top part is afterburner.
- **Take off**: tap **BRAKE** to release the brakes, slide the throttle to the top, keep the
  phone level. At about 155 knots (in the fighter), tilt it towards you gently to raise the nose about 10°.
  Tap **GEAR** once you're climbing (it takes about 4 seconds to come up), and **FLAPS**
  to bring the flaps up. Flaps blow back on their own above about 250 knots.
- **Land**: **MENU → Final approach** practises just the landing. Gear down, flaps down
  (**FLAPS DN**), about 150 knots,
  aim for the near end of the runway, ease the nose up just before touchdown, throttle to
  idle, **BRAKE**.
- **Finding the airport**: everything in light blue is the airport marker. At the top, the arrow
  is which way to turn (straight up is dead ahead) and the number is how far it is. Once it is in
  the picture an arrow marked **AIRPORT** points at it, with the runway outlined. The compasses
  and map screens in the cockpits point to it too. To land, get the runway
  dead ahead with **N** at the top (its near end is the south one), about 1,000 ft up for
  every 3 miles to go. Turn the marker off in **Settings**.
- The fly-by-wire system holds the attitude when the phone is centred, limits you to the
  aircraft's g limit (9 g in the fighter), and won't let you pull past the stall.
- The bottom button on the right, named after the current view, cycles the cameras: chase
  (follows smoothly), locked (bolted to the jet), cockpit, fly-by (watches you pass) and
  tower.
- **The figures**: outside, one strip along the top has them all, with your bank and pitch on the
  small dial in its middle. In the fighter's cockpit they are on the head-up display instead,
  in green: speed on the left, height on the right, the horizon and pitch lines lying on the real
  horizon, and a small circle with wings that shows where you are actually going. Put that circle
  on the near end of the runway to land there. Look away from the glass and the strip comes back.
  **Settings → Flight symbols outside** shows the same lines over the outside views.
- **The cockpits**: each is laid out after photos of the real one. Every needle, screen, tape, throttle
  and gear light works, and so do the first twelve warning lights (stall, over g, speed, fuel and so on); the
  switches and keys are for show. Drag to look round, pinch to
  read a gauge. Your head sinks in a hard pull and shakes near the stall.
  Each has its own windows too: the fighter's clear canopy with low sides, the reconnaissance jet's two
  triangular panes under a peaked frame, the rocket plane's metal lid with a slot each side. In the fighter, the
  reconnaissance jet, the swing-wing bomber and the Mach 3 bomber you see the nose ahead of you.
- **Move the camera**: drag anywhere that isn't a control to swing the camera round the jet
  (in the cockpit: to look round); pinch to zoom; double-tap to put it back. It stays where
  you leave it, for each view, even after you close the app.
- **SPD BRK** raises the speed brake on the jet's back. **RADAR** (**R** on
  the head-up display) is your height above the ground below, shown under 5,000 ft.
- **Back** opens the menu; back again quits.
- Prefer thumbs? **MENU → Settings → Controls** switches to a touch stick: drag anywhere on
  the right half of the screen. (The camera then moves from the left half.)

### Weather (MENU → Settings → Environment)

Tap **Weather** for a ready-made sky, or drag the bars to make your own. It changes at once, also in
the middle of a flight (the wind takes a few seconds), and is kept between launches.

| Setting | Range | What it does |
|---|---|---|
| Weather | clear, fair, cloudy, rain, thunderstorm | Sets everything below except the time. It reads **your own** once you change something. |
| Time of day | 0:00 to 23:30, by the half hour | Where the sun or the moon is, and the colour of the light. It stands still while you fly. See [Night](#night). |
| Cloud cover | 0 to 100% | Up to half, more and more separate clouds; past that, a layer closes over them. |
| Cloud height | 1,000 to 15,000 ft | The clouds' base above the runway. The mountains reach 10,800 ft, so low cloud hides them. |
| Rain | none to heavy | Cuts the view to about 5 km when heavy, and makes the brakes weaker. Rain and thunder bring cloud with them. |
| Thunderstorms | on, off | Towers to about 34,000 ft, with lightning. Inside one the air rises at over 3,000 ft a minute; in the rain below, it sinks. None starts near the runway, but the wind moves them. |
| Wind speed | 0 to 40 kt | At the runway; higher up it is stronger, about 1.4 times at 330 ft and 2.6 times at 30,000 ft. |
| Wind from | every 10° | The home field's runway points north (360°), the others 080° and 170°. The line under the bars says what that makes: headwind or tailwind, and crosswind. |
| Turbulence | none to severe | Bumps, sharper the faster you fly. |

A new installation starts with **fair**: a light 8-knot wind and slight bumps. **Clear** is nearly calm.
The challenges are always flown in still, fair weather, so that best times can be compared.

**Landing in a crosswind.** The wind is shown beside the airport marker, where from and how strong
(**WIND 330/8**), and the windsock stands by the start of the runway. Steer so that the small
circle, not the nose, is on the runway: the nose points a little into the wind. In the last 30 ft
the rudder straightens the nose by itself, and it holds the jet straight as it rolls.

### Airports (MENU → Airports)

| | Runway | Length | Height | Where |
|---|---|---|---|---|
| **Home field** | 18/36 | 9,800 ft (3,000 m) | sea level | farmland |
| **Lakeside** | 08/26 | 7,900 ft (2,400 m) | 100 ft | 14 miles south of the home field |
| **Mountain strip** | 17/35 | 4,900 ft (1,500 m) | 3,900 ft | in a valley 29 miles north |

- **Take off from** says where the runway start puts you, and where the starts in the air begin. It
  counts from your next flight: tap **Runway, ready for take-off** on the menu.
- **Land at** says which airport the light-blue marker, the compasses and the map screens lead to. It changes at
  once, also in flight. **Final approach** and the wing drop begin on the way in to it.
- Every aircraft that takes off by itself can use Lakeside. At the strip only the fighter can leave again with full
  tanks, and only the fighter and the flying wing stop on it at their landing weight; the others run 60 to 500 m past the end.
- Height above the sea is on the strip along the top; at the mountain strip it reads 3,900 ft on the ground.
- The numbers on a runway are its direction: land on 17 heading 170°, on 35 heading 350°.
- The challenges and **Other aircraft: near the home field** stay where they were.

### Night

From 21:30 to 4:45 there is a moon in the north-east, with stars. Lamps start to show at dusk.

- **The runway** has white lights along its edges, amber over the last 600 m, green where it starts and red where it ends.
  Taxiways are blue. A flash from the control tower every 2.5 seconds, white then green, shows where the airfield is from far off.
- **Four lights beside the runway tell you your height** (on your left as you land, from either
  end, by day too). Two white and two red: on the 3° glide slope. More white: too high. More red: too low.
- **Landing lights** come on with the wheels. The cockpit is lit red in the older aircraft and
  dim white in the ones with screens.

### Failures (MENU → Failures)

Nothing breaks unless you ask. Tap a line to break that thing now, tap again to mend it; a new flight starts with
everything working. **Surprise on each flight** picks one thing for you, within three minutes of take-off.

| What | What it does | What to do |
|---|---|---|
| Engines | Each tap stops one more, by chance. The nose swings towards the dead engine and it smokes for a while; then the rudder is held against it for you | Fly on. Slow and at full power the rudder may not be enough: ease the throttle back. The Mach 3 reconnaissance jet can't take off on one engine, so stop |
| Landing gear | Jams where it is | If it is up, land without it: flat, slow, and gently (under 500 ft/min) |
| Flaps | Jam where they are | Land faster |
| Speed and height readings | Speed, Mach, height and climb show dashes. Heading, G, the attitude ball, the radar height and the ground speed still work | Fly by throttle and nose, and by the radar height near the ground |

With no engine left you glide, and the rocket plane lets its fuel out so that it can land. The
challenges are always flown with everything working.

### The aircraft (MENU → Aircraft)

Each is described by its class, with approximate public figures; none is a copy of a real
aircraft. The app remembers the one you flew last. **MENU** lists each one's start points.

| Aircraft | What it is | How it flies |
|---|---|---|
| Stealth fighter | Twin-engine air-superiority fighter | Mach 2 with afterburner, supercruises at about Mach 1.7 without at 45,000 ft; about Mach 1.2 low down, where the engines run too hot for full power; 9 g. The afterburner burns four times the fuel: 8 t lasts 5 to 7 minutes low down. |
| Swing-wing bomber | Four-engine supersonic bomber whose wings swing from 15° to 67.5° | The wings move by themselves: forward with flaps or gear down, back between about Mach 0.55 and 0.9 (**WING** at the top left). Mach 1.2 at 30,000 ft. Long take-off run. |
| Flying-wing bomber | Tailless stealth bomber, four buried engines, no afterburner | No flaps. It yaws with split surfaces at the wingtips, which open together as its speed brake. Mach 0.9 at 40,000 ft. Slow to pitch. |
| Mach 3 reconnaissance jet | Twin-engine jet whose engines become ramjets at speed | Its engines give more and more thrust as it goes faster, up to Mach 3.2: keep the afterburner on and climb to 75,000 ft. No flaps, no speed brake; it lands fast (about 170 knots). Try **High and fast**. |
| Mach 3 bomber | Six-engine delta, 57.6 m long, with a small wing by the cockpit and wingtips that fold | The wingtips fold down by themselves, 25° near Mach 1 and 65° past Mach 1.5 (**WING** at the top left shows it), and come up for landing. Mach 3.1 at 73,000 ft with full afterburner. It weighs 242 t: raise the nose at about 195 knots, lift off at about 205, land at about 185, and start slowing early. No speed brake. |
| Heavy bomber | Eight-engine long-range subsonic bomber | Bicycle main gear and outrigger wheels under the wings: it takes off and lands nearly level (lift off by about 5°). Mach 0.85. Rolls slowly. It can also start at 45,000 ft with the rocket plane on its wing. |
| Rocket plane | Rocket research plane dropped from a bomber at 45,000 ft | About 85 seconds of rocket: the throttle's bottom 5% is off, above that it burns (**BURN** shows the seconds left). Climb at 10° for Mach 6, or pull up steeply for 340,000 ft. Above the air, small thrusters steer it (**RCS** shows). Then it glides back steeply and fast, and lands on skids. |

**The wing drop.** Two start points put the rocket plane under the heavy bomber's right wing at
45,000 ft and Mach 0.8, heading for the airport 17 miles away:

- Rocket plane, **MENU → Under the bomber's wing**: the bomber flies itself. Look round, then
  tap **DROP**.
- Heavy bomber, **MENU → Carrying the rocket plane**: you fly the bomber, wherever you like. Tap
  **DROP** and you go with the rocket plane, into its cockpit.

You fall away with the engine off. Open the throttle once you are clear; the rocket won't light
in the first second. The bomber flies straight on for five seconds, then turns left for home.
The older **Drop launch** start, with no bomber in sight, is still there.

### Challenges (MENU → Challenges)

Both are flown in the stealth fighter, whichever aircraft you had, and start in the air. The menu
keeps your best time for each on the phone. While one is running, **MENU** offers **Start it
again** and **Leave the challenge**, which puts you back in your own aircraft.

- **Mountain run**: 16 rings, each 240 m across, through the valleys to the north-east. Fly
  through them in order: the next is orange, the two after it are pale, and an arrow points to
  the next one when it is out of the picture. The clock starts at the first ring; each ring you
  miss adds 10 seconds.
- **Dogfight**: three opponents, one after another, each turning harder than the last. An orange
  square marks the opponent, or an arrow points to it. Closer than about 2 km a small circle shows where to
  aim: put the cross on it, and hold **FIRE** when it turns red. The bars at the top left are how much is left of each of
  you. **ON YOUR TAIL** means turn, now; **TAKING HITS** means you didn't. **FIRE** is at the
  bottom right, or beside the throttle with the touch stick.

### Other aircraft (MENU → Other aircraft)

Tap it to choose; it is kept between launches. Small pale arrows mark those within 5 miles.

- **near the home field**: five fly circuits either side of the runway and above it. The two lowest
  come past at 430 ft with their wheels down. None crosses the runway or the way in to it.
- **around you**: five go about near you, mostly ahead, at about your height and speed, wherever
  you are. None can keep up with the Mach 3 jets or the rocket plane.

They keep out of your way, but you can fly into one, and that is a crash. They are away during a challenge.

On a jet without afterburner the top of the throttle reads **MAX**. **OVERSPEED** flashes
past the aircraft's top Mach number, or past the airspeed its airframe is built for low down; buttons for things an aircraft doesn't have (flaps on the
flying wing, a speed brake on the Mach 3 jet) are not shown.

### Settings (MENU → Settings)

Tap a setting to change it; each is kept between launches.

| Setting | Choices | What it does |
|---|---|---|
| Environment | | The time of day and the weather, on a page of their own: see [Weather](#weather-menu--settings--environment). |
| Controls | tilt, touch stick | How you fly. |
| Pitch | normal, inverted | Swaps nose up and nose down. |
| Tilt sensitivity | low, normal, high | How far you tilt for full stick: 45°, 35° or 26° to roll, 32°, 25° or 19° to pitch. |
| Graphics | High, Medium, Low | Medium and Low draw the 3D picture at 80% and 60% resolution (Low also draws fewer distant clouds, and leaves out the shadows an aircraft casts on itself). The HUD stays sharp. Try them if the picture stutters. |
| Units | knots and feet, km/h and metres | Speeds and heights on the HUD. Fuel is always kg. |
| Airport marker | on, off | Shows where the airport is: its distance, which way to turn, and the runway outlined in the picture. Hidden during a challenge. |
| Flight symbols outside | off, on | Draws the horizon, pitch lines and flight path over the chase and locked views, as on the head-up display. |
| Frame rate | shown, hidden | Frames per second, top left. Useful when reporting how it runs. |
| Update check at start | on, off | Whether the app asks GitHub for a newer version when it opens. |
| Check for updates now | | Asks straight away. |
| Reset all camera views | | Puts every camera back where it started. |

## How it works (simple breakdown)

- **Physics** (`app/src/main/java/jetsim/physics`): plain Kotlin, no Android code, so it is
  tested on a PC. A six-degrees-of-freedom rigid body stepped 240 times a second.
  - Air: the 1976 U.S. Standard Atmosphere, sea level to 84 km.
  - Lift and drag: coefficients corrected for Mach number and the wing's shape (lift slope
    falls supersonic; wave drag rises from Mach 0.85, peaks just past Mach 1, then falls
    slowly), with stall and post-stall. Close to the ground induced drag drops, so aircraft
    float in the flare.
  - Engines: thrust falls with air density, rises then falls with intake ram effect,
    afterburner, spool-up time. The fighter's engines lose thrust once the air reaching them is
    too hot, which is what holds it to about Mach 1.2 near the ground. Fuel per newton rises with speed and falls in cold air.
  - Landing gear: sprung, damped struts where the real aircraft has them, with tyre
    friction, nose-wheel steering, and brakes on the main wheels. The aircraft balances on
    its centre of gravity, so a jet carries about a tenth of its weight on the nose wheel. Fuselage, tail and wingtips can scrape or crash.
  - Gravity weakens with height and with speed round the Earth: 2% less at Mach 3 and
    75,000 ft, 6% less at Mach 6.
  - Fly-by-wire: the stick commands pitch and roll rates, limited to 9 g.
  - Wind and turbulence (`Weather.kt`): the wind grows with height as in the US military's
    flying-qualities specification (MIL-F-8785C), and the gusts are that specification's Dryden
    model: random, but of the right strength and size for the height. Lift, drag and the airspeed needle
    follow the moving air, so an aircraft drifts, weathercocks and bumps by itself. Storms have
    a strong draught up inside them and a weaker one down in the rain below.
- **World** (`physics/Terrain.kt`): one height function for the whole world: flat around
  the airfield, rolling hills, lakes, and mountains up to about 3,300 m from 30 km out
  (always a range to the north-east). The flight model lands and crashes on it; the
  renderer draws the very same function on the GPU.
- **Other aircraft and challenges** (`physics/Flyer.kt`, `Traffic.kt`, `Challenge.kt`): the others
  are simpler than yours, points that bank and then pull within a g limit, lose speed in hard
  turns and look 26 seconds ahead for mountains. Yours is always the full flight model.
- **Graphics** (`jetsim/render`): OpenGL ES 3. Everything is drawn relative to the camera
  in double precision, so nothing jitters far from the runway.
  - Terrain: 12 nested grids around the camera, each twice as coarse as the last, out to
    500 km, with the Earth's curvature. Uneven fields, crop rows, hedges with trees, woods
    whose treetops catch the sun, roads, lakes with sandy shores that reflect the sky and are
    ruffled by the wind, villages where roads cross (`Villages.kt`; those within 7 km of the runway have
    houses that stand up, the rest are painted), gullies and broken rock on steep slopes, ragged snow on the peaks, the
    shadows of the clouds, and grass mown in strips round the runway.
  - The airports (`Airport.kt` has the places, `Field.kt` what stands there): a numbered runway, arched hangars, a
    tower, a terminal, trucks, a windsock, and three fighters and a Mach 3 jet parked on the
    apron, all with shadows. It is scenery: you can fly through it.
  - Sky and haze: haze thins with height, and the ground fades into exactly the sky's
    colour at the horizon. From high up the horizon drops and the sky darkens, to black
    with a thin blue band along the horizon at 70 km. Streaks of ice cloud at 9.5 km. A touch
    of noise, less than one step of colour, keeps the sky from showing bands.
  - Night (`NightLights.kt`): lamps are points that glow, drawn over the picture: the runway's, the
    street lamps of every village within 18 km, the aircraft's own. The ground shader paints
    the pools of light under them. Village windows and the terminal's are lit from inside.
  - Light (`Daylight.kt`): ten hours of the day and night, and everything between them. Distance turns hills
    blue before it turns them pale, and a last step gives every colour the range a camera has:
    less colour, a little more contrast, no hard edge at white.
  - Cockpits (`Cockpit.kt`): a layout and colours for each aircraft, after photos of the real panels: the rocket plane's white arch of
    dials, the heavy bomber's green screens and 32 engine dials, the Mach 3 bomber's tapes, the
    fighter's and flying wing's square screens. The instruments
    are drawn as shapes, 30 times a second. `CockpitWindows.kt` has each aircraft's window frames, and cuts the
    nose of the 3D model along the windscreen so the pilot sees it.
  - The aircraft: each shaped after photos and three-view drawings of the real one, 6,800
    to 19,500 triangles; intakes with depth, framed windows, uneven panel lines, streaks and
    soot; shaded by its own shape, worked out once when it loads; reflections of the sky.
    The fighter has a see-through gold canopy with a pilot inside. Flaperons, ailerons,
    leading-edge flaps, rudders and tailplanes that move with the controls; a speed brake;
    gear that swings down out of bays with doors, struts that compress; navigation lights
    and strobes; a shadow on the ground in its own shape, and shadows of its fins, wings and
    engines on itself.
  - Markings placed after photos (`Markings.kt`): U.S. AIR FORCE or USAF, the star and bars and a
    tail number on each, the yellow NASA band on the rocket plane and the Mach 3 bomber, and
    everything in one dark or pale grey on those that would rather not be seen. The flying wing
    has only its wing marks. They are drawn as shapes, so they stay sharp close up.
  - Weather (`Overhead.kt`): a layer of cloud you can fly up through, grey and dim below, white
    inside, sunlit above; storm towers with anvils, lightning, rain that streaks past at speed; the clouds and
    their shadows drift with the wind.
  - Cumulus with flat bases, small to towering, lit as whole clouds; contrails above about 25,000 ft; wingtip vapour in hard pulls; an
    afterburner plume with shock diamonds, soft edges and glowing nozzles.
  - Nothing is loaded from image files: every pattern is computed, so the whole app is
    under 0.3 MB. Cloud tiles and scenery outside the picture are skipped.
  - CI compiles every shader before building, since a shader error would only show on the
    phone.
- **Phone** (`jetsim/app`): the gravity sensor for tilt, a HUD and controls drawn on top,
  a settings page. It is laid out for a small screen: figures in one strip along the top,
  buttons at the sides, warnings in one row under the strip, and nothing across the aircraft
  unless you ask for it. Buttons answer to touches a little outside their outline.
- **Updates** (`jetsim/app/UpdateCheck.kt`): when the app opens it reads this repository's
  public Releases list from GitHub (no account or token involved), picks the highest
  `build-<number>` that has its APK attached, and offers it if that number is higher than
  the installed one. That is the only thing the app uses the internet for. It works while
  the repository is public; a private one makes the check say so instead.
- **Delivery**: GitHub Actions runs the tests, builds a signed APK and publishes it to
  Releases. No Play Store, no accounts beyond GitHub, $0.

## Plan

| Phase | What | Status |
|---|---|---|
| 0 | Atmosphere, flight model, one jet, flat world, tilt control, HUD | **done**: flown on the owner's phone, runway to Mach 1.5 at 44,000 ft |
| 1 | In-app update check, settings, README polish | **done**: seen on the owner's phone |
| 2 | Seven aircraft: stealth fighter, swing-wing bomber, flying-wing bomber, Mach 3 reconnaissance jet, Mach 3 bomber, heavy bomber, air-launched rocket plane | **built**: all pass the flight tests; flown on the owner's phone (0.1.32; the Mach 3 bomber and the wing drop in 0.1.34) |
| 3 | Cockpit instruments, more camera views | **done**: flown on the owner's phone (0.1.48) |
| 4 | More airports, night with lights, failures (terrain, clouds and time of day came early) | wind, turbulence and weather **done**: flown on the owner's phone (0.1.48). Night, failures and two more airports **built** (2026-12-24), not yet flown on a phone |

## What the tests check

`gradle testDebugUnitTest` (CI runs it on every push) flies the simulator with scripted
inputs and checks: the atmosphere against the 1976 standard tables at 0, 10, 20 and
30 km; sitting still on the runway; taking off with afterburner within the runway length;
hands-off flight staying level; full right stick rolling right; pulling up within the 9 g
limit; reaching at least Mach 1.7 (but less than 2.6) at 45,000 ft with afterburner;
supercruise above Mach 1.3 without it; crashing when flown into the ground; a tail slide
staying numerically sound; landing from the approach with flaps; the gear taking seconds
to travel; flaps blowing back at speed; flying into a hill crashing on the hill, not at
sea level; top speed at 1,500 ft for the fighter and the two subsonic bombers; gravity easing with
height and speed; and the terrain itself: flat at the airfield, nothing high within 25 km,
mountains to the north-east, no cliffs, and the coarse version used for distant ground
keeping the same shape. The update check is tested against GitHub's real answer format:
it offers the highest build number (compared as a number, so 10 beats 9), skips releases
still building (no APK yet), drafts, pre-releases and other tags, and never reports "up to
date" when it couldn't read the answer. Each test prints what it measured into the CI log.

Every aircraft is also flown through the same checks (`AircraftTest`): sitting still on its
brakes, taking off within the runway (the rocket plane is dropped instead), hands-off
flight, rolling the right way, pulling up to near (and not past) its own g limit, its top
speed at its own cruise height (fighter Mach 1.7–2.6; swing-wing 1.05–1.6; flying wing
0.84–1.0; Mach 3 jet 2.95–3.6 at 75,000 ft; Mach 3 bomber 2.85–3.3 at 73,000 ft; heavy bomber 0.80–0.96), and landing from the
approach and stopping on the runway. Then one each: the swing wings sweep back past
Mach 0.9 and come forward for landing; the folding wingtips stand at 25° near Mach 1.1, 65° at
Mach 3 and flat on the runway; the rocket plane burns for 60–100 s, passes Mach 4.5
(reaches about 5.8), climbs above 250,000 ft (about 342,000), turns in space on its
thrusters, and survives re-entry. Last CI run: all pass. `AirLaunchTest` covers the wing drop:
the rocket plane stays on the pylon whatever the pilot does, fits between the bomber's body and
its engines (0.17 m to spare each side), never touches the wing with its fin, hanging or falling,
falls at least 8 m clear in two seconds with the stick
held any way, lights only after the drop, and starts at the bomber's place and speed when
dropped from the bomber's cockpit; the bomber holds 45,000 ft with it and turns for home
without it. `AirportGroundTest` checks that the ground
is level under all three airports and clear on the way in, and that the shader has the same places;
`AirportFlightTest` takes off from the two new ones and lands on them in every aircraft that can. `AirportSightTest` checks that the airport marker sits on the runway in the
picture and gives the right bearing. `TrafficTest` watches the traffic for 15 minutes at the
airport (never nearer than 280 m to the runway's line, never under 130 m) and 8 minutes around
you in five kinds of flight. `ChallengeTest` flies both challenges in the real flight model with a
scripted pilot: the mountain run without missing a ring (160 s at 190 m/s, 141 s at 225 m/s), and
the dogfight to a win (about 5 minutes); flying straight on in the dogfight gets you shot down.
`SkySightTest` checks the marks on the HUD, the rings and the shots. `CockpitTest` checks that every
instrument is drawn whatever the flight (upside down, off the end of its scale), that none
overlaps another or leaves its panel, that no part of the hull comes into the cockpit, and that the
head-up display's horizon lies on the real one. It also checks that every aircraft has its own window frame, that the
windscreen stands on the nose to 3 cm, that no daylight shows under the windows, that the nose shows where it should without hiding the
runway, and that nothing but glass is in front of the pilot. The 3D models are checked too:
the wheels of every model reach exactly where its flight model puts them, and nothing else
hangs lower; the points that scrape or crash follow the model's outline to 0.45 m; the front
wheels carry the right share of the weight, and the tail clears the runway at the take-off
angle; and every triangle faces the way its normals point (until 2026-12-22 the right
half of every aircraft was lit from the wrong side). Contrails and wingtip vapour are
checked to stay joined to the aircraft and to fade in. `WeatherTest` checks the wind's growth
with height, the gusts' strength against the specification, and a flight through the middle of a
storm. Then every aircraft takes off, flies hands-off for 40 seconds and lands (the rocket plane only flies)
in fair, cloudy, rainy and stormy weather, in 20 knots straight across from either side, and in
severe turbulence. `OverheadTest` checks that more cover means more cloud, that storm towers stand
where the air is rough, that the light never jumps or gets too dark at any hour in any
weather, and that rain stays out of the cockpit. `FailureTest` breaks things on every aircraft. `NightTest` checks that the glide-slope
lights show two and two at 3°, that lamps stand where the runway, the street and the wingtip are, and that
none show by day. `SettingsTest` checks that the weather is remembered
and that settings from older versions still load. `SceneryTest` checks the light at
each time of day, that cloud shadows lie under their clouds, that clouds are drawn far to near
from every side, that ground patterns repeat with the 48 km wrap, that the houses that stand up are the ones painted, that woods are as bright from
afar as up close, that the parked aircraft stand on their wheels clear of everything on the
apron, and that flames start at the model's nozzles. `ModelPreviewTest` draws each model in software (no GPU) from four sides, with
everything moved, and from the cockpit; CI keeps the pictures with each run as
**model-previews**.

## What is not verified

- **The airports of 2026-12-24 have not been on a phone.** `AirportFlightTest` flies each aircraft off both new
  runways and lands all but the rocket plane on them; pictures show them by day and night, from the
  runway, the air, the cockpit and the tower. Coming in to the strip by tilt, between the mountains, is untried.
  - Measured: from Lakeside the Mach 3 bomber leaves the ground after 2,326 of the 2,400 m, the closest. At the strip the fighter
    takes 735 m to leave and stops 1,294 m along; the Mach 3 bomber stops 2,006 m along, 500 m past the end.
  - The rocket plane was never landed at the new ones by a test, only at the home field.
  - A frame at the home field takes as long as in 0.1.48 (19 to 24 ms on the laptop, timed in turn); at
    Lakeside 25 ms, at the strip 24 to 32. Building the two new airports adds about 0.03 s to the start there. Night, failures and
    airports together made the app 24 KB bigger (301 KB before signing).

- **The failures of 2026-12-24 have not been on a phone.** `FailureTest` flies every aircraft with an engine
  out in the cruise, at take-off and to a landing, and every jet to a landing with the wheels up; pictures
  show the cockpits. How it feels by tilt is untried. The strength of the airframe on the ground is a
  guess. Not modelled: the drag of a dead engine, a fire that spreads, one leg stuck by itself.

- **The night of 2026-12-24 has not been on a phone.** It was checked by the tests and in 30
  pictures of the game's own renderer on a PC. Whether it is too dark on a phone in a bright room, and
  how big the lamps look on its screen, are untried. Night frames took 27 to 34 ms on that laptop when
  day ones took 31; by day the new version and 0.1.48, timed in turn, are the same (20 to 29 ms).
  - The moon is brighter than a real one, on purpose, and always full. The stars are not the real constellations.
  - Lamps don't light the aircraft, and your landing lights don't show in cloud or rain.
- **0.1.48 on the owner's phone (2026-12-24): "everything has been working well".** That covers the
  cockpits, their windows, the weather, the challenges and the markings below as a whole. No one has gone
  through the points one by one, and the phone's frame rate hasn't been written down.

- **The views out of the cockpits of 2026-12-24.** They were checked by the tests and in
  pictures of the game's own renderer on a PC, on approach too. A cockpit frame there takes 18 to 20 ms,
  against 17 to 19 for the version before, measured one after the other.
  - The windows follow photos of the real cockpits. Their exact sizes, and how many degrees of nose
    show, are judged by eye: no measured figure was found, only an unconfirmed 15° of view over the fighter's nose.
  - The 3D models are smooth from nose to roof, where the real windscreens stand up. So in the swing-wing bomber,
    the reconnaissance jet and the Mach 3 bomber the pilot's view of the nose is lowered, by up to 28 cm.
    From outside nothing changed.
  - No nose shows in the flying wing or the heavy bomber, where it falls away below the panel's edge (the photos
    show none either), or in the rocket plane, where the beam between its two windows hides it.
- **The wind, turbulence and weather of 2026-12-23.** They were checked by the
  tests and in pictures of the game's own renderer and HUD on a PC. How the bumps feel by tilt, whether a crosswind
  landing is fair for a person, and whether the bars are easy to drag with a thumb are untried.
  - Scripted landings in 20 knots across the runway ended up to 15 m off the middle (the runway is 45 m wide). In
    severe turbulence, hands off, aircraft felt -0.1 to 2.8 g. Through the middle of a storm: -0.3 to
    2.7 g, and up to 7,600 ft/min.
  - The wind near the ground and the strength of the gusts follow the specification. How the wind grows above 1,000 ft,
    the storms' draughts, how far you see in rain and the weaker brakes are this simulator's own
    guesses. Rain doesn't make tyres skid, ice doesn't form, and lightning can't hit you.
  - The rudder straightening the nose before touchdown is a help, not how all these aircraft do it.
  - On that laptop a frame takes 22 to 29 ms in every weather but one: above a thunderstorm's cloud, among
    the towers, it is 39 to 45 ms. If that stutters on a phone, try **Graphics: Medium**.
  - Dragging **Cloud cover** makes the clouds again, 20 to 50 ms each time on the laptop, so the picture may catch
    while you drag.
  - Other traffic, contrails and the challenge opponents don't feel the wind.
- **The second set of cockpits, the villages, the rock and the flight-model corrections of 2026-12-23.** They were checked by the tests and in pictures of the game's own
  renderer on a PC. On that laptop the outside views take about 1 ms a frame longer (21 to 24 ms), the
  cockpits the same as before (16 to 18 ms). The cockpits follow photos of the real panels for
  colour, shape and the kind of instruments; what each dial reads, and the exact places, are this simulator's own.
  The turbine speed and temperature dials follow the throttle, since the flight model has neither.
- **What the flight model was compared with on 2026-12-23**: published fact sheets, and flight
  reports for the Mach 3 bomber and the rocket plane. Changed because of them: the fighter's top
  speed at 1,500 ft (Mach 1.47 to 1.22), the heavy bomber's at 35,000 ft (0.89 to 0.85), the Mach 3 bomber's
  fuel (100 to 127 t, so 242 t in all). About Mach 1.2 for the fighter low down is a figure often
  quoted, not one found in an official source. Still off: the Mach 3 bomber leaves the runway after 1,870 m at 204
  knots, where a flight report has about 2,250 m at 215; the swing-wing bomber reaches Mach 1.04
  at 40,000 ft with full fuel, where 1.25 is published for no stated weight. These figures are for still air.
- **The cockpits, the new flight display and the new colours of 2026-12-23.** They were checked by the tests and in pictures of the game's own renderer and HUD on a
  PC. On that laptop a cockpit frame takes 16 to 17 ms, against 19 to 22 before (the ground behind
  the cockpit is no longer worked out), and the outside views take 1 to 2 ms longer than before (about
  22 ms). The app grew by 20 KB. Not tried: whether the gauges are big enough to read on a phone
  without pinching, whether dusk is too dark, and whether the moving head is pleasant. The
  cockpits are laid out after the class, not copied from one aircraft's: which gauge sits where is
  a likely choice, the fuel and thrust gauges read in tenths of full, and the switches do nothing.
  Only the fighter has a head-up display here.
- **The challenges and other aircraft of 2026-12-23.** They were
  checked by the tests and in pictures of the game's own renderer and HUD on a PC. How hard they
  are for a person tilting a phone is a guess: the pilot that flew them is a script. Also not
  tried: whether **FIRE** is easy to reach in the hand. On that laptop, traffic around you takes 0.4 to 1 ms a
  frame, and at the airport no more than the runs vary by. Turning traffic on makes four more
  shapes, one a frame, so the picture may catch for a moment on a phone.
- **The markings of 2026-12-23.** They were checked by the tests and in
  pictures of all seven aircraft from both sides, above and below. Where each goes follows
  photos where one showed it; the rest (some sizes, the tail numbers and codes, the spy plane's
  body lettering) is a likely choice, not a copy of one airframe. Building an aircraft takes 10 to
  30 ms longer on a laptop; frame times there didn't change by more than they vary between runs.
- **The graphics changes of 2026-12-23** (shadows on the aircraft, new
  clouds and high cloud, treetops, mountains, lake shores, the airfield). They were checked by
  the tests and by drawing the game's own renderer on a PC: 67 scenes, with all seven aircraft,
  four times of day, the cockpits and the wing drop. On that laptop a frame takes 0.2 to 1 ms
  longer than before in most places, and 2 ms longer close to mountains or among clouds (18 to
  23 ms in all). Loading has about 0.3 s more to work out on that laptop, so more on a phone; how much
  isn't measured. If it stutters, try **Graphics: Medium**. From straight above, small clouds
  still look like separate round tufts.
- **The Mach 3 bomber, the airport marker and the wing drop** work on the owner's phone
  (0.1.34, 2026-12-23). The bomber's outline, laid over the drawing, agrees to about a line's width from the
  side, above and in front. Its span, lengths and wing sweep are printed on that drawing; its
  thrust and top speed are as remembered; its weight was looked up on 2026-12-23, and it carries 127 of
  about 136 tonnes of fuel. Handling is a guess tuned until
  the tests passed. Nothing in the game stops the rocket plane flying through the bomber: they
  don't collide. In flight, frame times on the PC are the same as before (18 to 20 ms).
- **Phone testing so far is one phone** (the owner's): tilt directions work, frame rate
  is fine, and graphics pass 2 looks right in flight. Other phones, especially slower
  ones, are untried. If pitch feels backwards: **MENU → Settings → Pitch**.
- The aircraft's numbers are approximate public figures for its class plus textbook
  stability values, tuned until the tests pass. They are not manufacturer data.
- Graphics pass 2 has been seen on one phone. Still unchecked: landing on a hillside
  (whether the phone's GPU computes the terrain exactly as the flight model does; it
  should, with integer hashing on both sides), and phones without a stencil buffer
  (terrain and shadow still draw, with small flaws).
- The owner has 0.1.32 on a phone and says it works well (2026-12-22). That release has the
  three sets of changes below, but no one has gone through these points one by one: each
  aircraft's feel by tilt, the rocket plane's flight to 325,000 ft, the frame rate in each
  scene, and whether bigger aircraft slow older phones.
- The second set of changes of 2026-12-22 (reshaped aircraft, cockpit displays, farmland,
  cloud shadows, time of day) was checked the same way as the
  first set, below: every scene drawn on a PC, and each model laid over a three-view drawing
  of the real aircraft, where outlines agree to about a line's width nearly everywhere. On that
  laptop a frame near the ground takes 15 to 22 ms, against 18 to 25 ms before (ground noise
  is now read from a texture). Not measured: a phone's frame rate and loading time, and whether
  dusk is too dark on a phone screen outdoors.
- The flight-model changes of 2026-12-22 (wheels and centre of gravity moved to match the
  drawings; engines, drag, fuel use and ground effect corrected) made every aircraft feel
  different: the fighter
  leaves the runway in about 390 m instead of 535 and climbs at 43,000 ft/min instead of
  31,000; the Mach 3 jet lifts off at 204 knots instead of 254; afterburners empty the tanks
  faster. The figures were compared with published ones as remembered, not looked up again.
  Still not like the real ones: the bombers carry part of their real fuel so that they can
  use a 3,000 m runway; the swing-wing bomber reaches Mach 1.29 at 30,000 ft but only 1.04 at
  40,000 ft with full fuel.
- The first graphics and HUD changes of 2026-12-22 (lighting, flames, trails, sky, ground patterns,
  HUD layout) were checked by running the game's own renderer
  and HUD on a PC and drawing the result in a browser (WebGL 2), 17 scenes at 2340×1080 and
  all six aircraft of the time at 16:9 and 4:3. On that laptop's graphics chip a frame takes as long as
  before (19 to 26 ms near the ground, old and new). Not measured: a phone's
  frame rate.
- Each aircraft's figures are its class's public numbers, approximately; handling (how fast
  it rolls, how it lands) was tuned until the tests passed and may need adjusting by feel.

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
app/src/test/java/jetsim/physics   atmosphere, aerodynamics and handling tests, every aircraft; wind and weather; the wing drop; traffic and challenges
app/src/test/java/jetsim/app       the update check; saved settings
app/src/test/java/jetsim/render    3D models against the flight models; light, ground and weather; trails; software-drawn previews; the HUD's marks
release-kit.properties             app name and permanent application id
tools/make-signing-key.ps1         one-time signing key setup
.github/workflows/build.yml        test, build, sign, publish
```

## License

MIT
