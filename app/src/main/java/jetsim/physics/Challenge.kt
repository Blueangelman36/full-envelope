package jetsim.physics

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The challenges in the menu. Both are flown in the fighter, the only aircraft here that can
 * pull hard enough for either. The names are the keys of the best times saved on the phone:
 * never rename one.
 */
enum class ChallengeKind(val label: String, val how: String) {
    MOUNTAIN_RUN("Mountain run", "Fly through the rings in order. The clock starts at the first; each one missed adds 10 seconds."),
    DOGFIGHT("Dogfight", "Put the cross on the small circle and hold FIRE. Three opponents, each better than the last."),
}

/** A ring to fly through: its middle, and the way through it (a unit vector). */
class Gate(val position: Vec3, val way: Vec3)

/** One round fired, for drawing: where it is and which way it is going. */
class Tracer(val position: Vec3, val velocity: Vec3, val yours: Boolean)

/** A challenge as it stands, for the HUD and the renderer. Immutable. */
class ChallengeState(
    val kind: ChallengeKind,
    /** The clock, seconds, with any penalties added. */
    val clockS: Double,
    /** Won or flown to the end. A crash, or being shot down, ends the flight instead. */
    val finished: Boolean,
    /** What just happened, and whether it was good; empty when nothing has for a moment. */
    val message: String,
    val good: Boolean,
    /** The rings still to come, nearest first, and which of them all is next (from 0). */
    val gates: List<Gate> = emptyList(),
    val next: Int = 0,
    val missed: Int = 0,
    /** The opponent, or null between one and the next. */
    val opponent: OtherAircraft? = null,
    /** Which opponent this is (from 0), and how much is left of each of you, 1 to 0. */
    val round: Int = 0,
    val theirs: Double = 1.0,
    val yours: Double = 1.0,
    val tracers: List<Tracer> = emptyList(),
    /** Where to point the nose to hit the opponent (a unit vector), or null when it is out of reach. */
    val lead: Vec3? = null,
    /** The nose is near enough to it, and the opponent near enough to you, for firing to hit. */
    val onTarget: Boolean = false,
    /** You were hit within the last second. */
    val underFire: Boolean = false,
    /** The opponent is behind you, pointing at you. */
    val onYourTail: Boolean = false,
)

/** A challenge being flown. Steps with the simulation, on the GL thread. */
abstract class Challenge(val kind: ChallengeKind) {
    protected var clock = 0.0
    var finished = false; protected set
    private var message = ""
    private var good = true
    private var messageLeft = 0.0

    /** Puts the aircraft where the challenge begins. */
    abstract fun place(sim: FlightSim)

    fun step(dt: Double, sim: FlightSim) {
        messageLeft -= dt
        if (!sim.crashed && !finished) run(dt, sim)
    }

    protected abstract fun run(dt: Double, sim: FlightSim)
    abstract fun state(): ChallengeState

    protected fun say(s: String, isGood: Boolean, seconds: Double = 2.0) {
        message = s; good = isGood; messageLeft = seconds
    }

    protected val saying get() = if (messageLeft > 0) message else ""
    protected val isGood get() = good

    companion object {
        /** The throttle both begin with: full, without afterburner. */
        const val START_THROTTLE = 0.84
        /** Part of the fuel, so the fighter is light enough to turn: 7 minutes of dry thrust and more. */
        const val FUEL_SHARE = 0.7

        fun of(kind: ChallengeKind): Challenge = when (kind) {
            ChallengeKind.MOUNTAIN_RUN -> MountainRun()
            ChallengeKind.DOGFIGHT -> Dogfight()
        }
    }
}

/**
 * Sixteen rings, 34 km of flying: up out of the farmland and over the first ridge, north along
 * the valley behind it, then east over two more. They swing from side to side of the low ground.
 */
class MountainRun : Challenge(ChallengeKind.MOUNTAIN_RUN) {
    companion object {
        /**
         * East, north and height above sea level, metres: placed by a search of the terrain for its
         * low ground (2026-12-23), then raised until each can be reached from the last in a straight
         * line, 60 m or more above everything between them.
         */
        private val COURSE = arrayOf(
            intArrayOf(23500, 40000, 1010), intArrayOf(22120, 41100, 1530), intArrayOf(20720, 43320, 1730), intArrayOf(19000, 44520, 1290),
            intArrayOf(19310, 45910, 1270), intArrayOf(18900, 48040, 1220), intArrayOf(19780, 50150, 960), intArrayOf(18890, 51990, 1200),
            intArrayOf(20070, 53690, 870), intArrayOf(20760, 55190, 810), intArrayOf(22860, 55280, 1160), intArrayOf(24640, 56110, 1480),
            intArrayOf(26420, 55930, 1340), intArrayOf(28540, 56820, 1510), intArrayOf(30900, 55810, 1460), intArrayOf(32820, 56050, 1340),
        ).map { (e, n, h) -> Vec3(n.toDouble(), e.toDouble(), -h.toDouble()) }

        /** Each ring faces halfway between the way in and the way out. */
        val GATES = COURSE.mapIndexed { i, p ->
            val before = if (i > 0) (p - COURSE[i - 1]).normalized() else Vec3.ZERO
            val after = if (i < COURSE.size - 1) (COURSE[i + 1] - p).normalized() else Vec3.ZERO
            Gate(p, (before + after).normalized())
        }

        /** Inside the ring, metres. */
        const val RADIUS_M = 120.0
        const val PENALTY_S = 10.0
        const val START_SPEED = 220.0
        /** Metres before the first ring that the flight starts: 14 seconds to find your bearings. */
        private const val RUN_IN_M = 3200.0
        /** Going past a ring further out than this doesn't count as missing it: you can still come back. */
        private const val MISS_M = 4000.0
    }

    private var next = 0
    private var missed = 0
    private var last: Vec3? = null

    override fun place(sim: FlightSim) {
        val g = GATES[0]
        val flat = Vec3(g.way.x, g.way.y, 0.0).normalized()
        val heading = kotlin.math.atan2(flat.y, flat.x)
        sim.place(g.position - flat * RUN_IN_M, flat * START_SPEED, Quat.fromEuler(0.0, 2.5.rad(), heading), START_THROTTLE, FUEL_SHARE)
        last = sim.position
        say(kind.how, true, 9.0)
    }

    override fun run(dt: Double, sim: FlightSim) {
        if (next > 0) clock += dt
        val from = last ?: sim.position
        val to = sim.position
        last = to
        val g = GATES[next]
        val before = (from - g.position) dot g.way
        val after = (to - g.position) dot g.way
        if (before >= 0 || after < 0) return
        // Where between the two it went through the ring's plane.
        val at = from + (to - from) * (before / (before - after))
        val out = (at - g.position).length()
        if (out > MISS_M) return
        val through = out <= RADIUS_M
        if (!through) { missed++; clock += PENALTY_S }
        next++
        finished = next == GATES.size
        when {
            !through -> say("MISSED RING $next · +${PENALTY_S.toInt()} s", false)
            finished -> say("FINISHED", true, 5.0)
            next == 1 -> say("GO", true)
            else -> say("RING $next of ${GATES.size}", true, 1.2)
        }
    }

    override fun state() = ChallengeState(kind, clock, finished, saying, isGood, GATES.drop(next), next, missed)
}

/**
 * Three opponents, one after another, in fighters like yours. Each turns to get behind you and
 * fires when it has you in its sights, and breaks away hard when you are behind it. None pulls
 * as hard as you can: a good turn always gains on them.
 */
class Dogfight(seed: Int = 11) : Challenge(ChallengeKind.DOGFIGHT) {
    /** How one opponent flies: the most it pulls (g), its speed (m/s), and how far its rounds stray (degrees). */
    class Skill(val load: Double, val speed: Double, val strayDeg: Double)

    companion object {
        val SKILLS = listOf(Skill(2.8, 180.0, 1.0), Skill(3.6, 195.0, 0.8), Skill(4.4, 210.0, 0.6))
        private const val MUZZLE_SPEED = 1000.0
        /** Seconds a round lasts, and rounds a second. */
        private const val ROUND_LIFE = 1.5
        private const val RATE = 16.0
        /** The gun is worth firing inside this range, metres; the circle to aim at shows from a little further. */
        const val REACH_M = 1300.0
        private const val AIM_FROM_M = 2000.0
        /** Your rounds go to the circle if the nose is within this of it: tilting a phone is not that exact. */
        private const val HELP_DEG = 1.6
        /** A round this close is a hit, metres. */
        private const val HIT_M = 8.0
        /** Hits to bring an opponent down, and to bring you down. */
        const val THEIR_HITS = 12
        const val YOUR_HITS = 30
        private const val LOWEST_M = 450.0
        /** Opponents come down from here, so the fight stays in air thick enough to turn in. */
        private const val HIGHEST_M = 5000.0
        /** Above the clouds, whose tops are at about 3,000 m: nobody should have to begin in one. */
        private const val START_HEIGHT = 3600.0
        private const val START_SPEED = 230.0
        /** Metres apart at the start of each round. */
        private const val APART_M = 4500.0
    }

    private class Round(var position: Vec3, val velocity: Vec3, val yours: Boolean, var age: Double = 0.0)

    private val random = Random(seed)
    private var number = 0
    private var foe: Flyer? = null
    private var theirHits = 0
    private var yourHits = 0
    private val rounds = ArrayList<Round>()
    private var yourGun = 0.0
    private var theirGun = 0.0
    private var burst = 0.0
    private var lead: Vec3? = null
    private var onTarget = false
    private var sinceHit = 99.0
    private var onTail = false
    private var gapLeft = 0.0
    private var fallen = 0.0
    /** Which way it breaks, and until when. */
    private var breakSide = 1.0
    private var breakUp = 0.0
    private var breakLeft = 0.0
    private var lastVelocity: Vec3? = null
    private var yourAcceleration = Vec3.ZERO

    override fun place(sim: FlightSim) {
        val heading = 0.0
        sim.place(Vec3(4000.0, -14000.0, -START_HEIGHT), Vec3(START_SPEED, 0.0, 0.0), Quat.fromEuler(0.0, 3.0.rad(), heading), START_THROTTLE, FUEL_SHARE)
        arrive(sim)
        say(kind.how, true, 9.0)
    }

    /** The next opponent: ahead of you, a little to one side, coming across. */
    private fun arrive(sim: FlightSim) {
        val v = Vec3(sim.velocity.x, sim.velocity.y, 0.0).let { if (it.length() > 1) it.normalized() else Vec3.X }
        val side = v cross Vec3.Z
        val s = if (random.nextBoolean()) 1.0 else -1.0
        val at = sim.position + v * APART_M + side * (900.0 * s)
        val ground = Terrain.height(at.y, at.x)
        val height = sim.altitudeM.coerceIn(max(ground + 800.0, 1500.0), HIGHEST_M)
        foe = Flyer(Aircraft.stealthFighter, Vec3(at.x, at.y, -height), v * -0.5 - side * s, SKILLS[number].speed)
        theirHits = 0
        fallen = 0.0
        breakLeft = 0.0
    }

    override fun run(dt: Double, sim: FlightSim) {
        clock += dt
        sinceHit += dt
        lastVelocity?.let { if (dt > 1e-6) yourAcceleration = yourAcceleration * 0.8 + (sim.velocity - it) / dt * 0.2 }
        lastVelocity = sim.velocity
        val nose = sim.attitude.rotate(Vec3.X)
        val f = foe
        lead = null
        onTarget = false
        onTail = false
        if (f == null) {
            gapLeft -= dt
            if (gapLeft <= 0) arrive(sim)
        } else if (f.falling) {
            f.fall(dt)
            fallen += dt
            if (fallen > 9.0 || f.altitude < Terrain.height(f.position.y, f.position.x)) next()
        } else {
            fly(dt, f, sim, nose)
            val range = (f.position - sim.position).length()
            if (range < AIM_FROM_M) lead = aim(sim.position, sim.velocity, f.position, f.velocity, f.acceleration)
            onTarget = range < REACH_M && lead?.let { (it dot nose) > cos(HELP_DEG.rad()) } == true
            shootBack(dt, f, sim)
        }
        yourFire(dt, sim, nose)
        flyRounds(dt, sim)
    }

    private fun next() {
        foe = null
        gapLeft = 1.0
        number++
        if (number == SKILLS.size) {
            finished = true
            number = SKILLS.size - 1
            say("ALL THREE DOWN", true, 5.0)
        } else say("OPPONENT ${number + 1} OF ${SKILLS.size}", true, 3.0)
    }

    private fun fly(dt: Double, f: Flyer, sim: FlightSim, nose: Vec3) {
        val skill = SKILLS[number]
        val toYou = sim.position - f.position
        val range = toYou.length()
        val way = toYou / max(range, 1.0)
        val behind = way dot f.way
        onTail = range < 2000 && behind > 0.9 && (nose dot way) > 0.3
        breakLeft -= dt
        val threatened = range < 2200 && behind < 0.1 && -(nose dot way) > 0.85
        var want = skill.speed
        val aim: Vec3
        if (threatened || breakLeft > 0) {
            // You are behind it and pointing at it: turn hard across your nose, and now and then the other way.
            val right = (Vec3.Z cross f.way).let { if (it.length() < 0.05) Vec3.Y else it.normalized() }
            if (breakLeft <= 0) {
                // Towards the side you are on, which makes the turn you must follow tightest; sometimes a bluff.
                breakSide = (if ((toYou dot right) > 0) 1.0 else -1.0) * (if (random.nextDouble() < 0.25) -1.0 else 1.0)
                breakUp = random.nextDouble(-0.25, 0.35)
                breakLeft = random.nextDouble(3.0, 6.0)
            }
            aim = (Vec3(f.way.x, f.way.y, 0.0) * 0.3 + right * breakSide + Vec3(0.0, 0.0, -breakUp)).normalized()
            want += 15.0
        } else {
            aim = aim(f.position, f.velocity, sim.position, sim.velocity, yourAcceleration)
            // Once it is pointing at you it can always catch you up: only turning shakes it off.
            if (range > 500 && behind > 0.85) want = (sim.velocity.length() + min(range / 1200, 1.0) * 80.0).coerceIn(want, 450.0)
            // Behind you and close: hold back, not run into you.
            if (range < 350 && behind > 0.7) want = minOf(want, sim.velocity.length() - 15.0)
        }
        val inHand = when {
            f.altitude > HIGHEST_M && aim.z < 0 -> Vec3(aim.x, aim.y, 0.3).normalized()
            else -> f.clearOfGround((aim + f.keepAway(sim.position, sim.velocity, 160.0, 5.0)).normalized(), LOWEST_M, skill.load)
        }
        f.steer(dt, inHand, want, skill.load, 2.4)
    }

    /** Which way to point from [from], going at [v], for a round to meet something at [at] going at [w] and turning with [a]. */
    private fun aim(from: Vec3, v: Vec3, at: Vec3, w: Vec3, a: Vec3): Vec3 {
        val r = at - from
        var t = r.length() / MUZZLE_SPEED
        var d = r
        repeat(3) {
            // The round falls as it goes, so aim that much above.
            d = r + (w - v) * t + (a - Vec3(0.0, 0.0, Atmosphere.G0)) * (0.5 * t * t)
            t = d.length() / MUZZLE_SPEED
        }
        return d.normalized()
    }

    private fun yourFire(dt: Double, sim: FlightSim, nose: Vec3) {
        yourGun = (yourGun - dt).coerceAtLeast(-dt)
        if (!sim.input.fire) return
        while (yourGun <= 0) {
            yourGun += 1 / RATE
            val to = lead?.takeIf { (it dot nose) > cos(HELP_DEG.rad()) } ?: nose
            fire(sim.position + sim.attitude.rotate(MUZZLE), sim.velocity, to, 0.12, true)
        }
    }

    private fun shootBack(dt: Double, f: Flyer, sim: FlightSim) {
        val r = sim.position - f.position
        burst -= dt
        theirGun = (theirGun - dt).coerceAtLeast(-dt)
        val to = aim(f.position, f.velocity, sim.position, sim.velocity, yourAcceleration)
        if (r.length() > REACH_M * 0.8 || (to dot f.way) < cos(4.0.rad())) return
        // Bursts of a second, a second and a half apart.
        if (burst < -1.0) burst = 1.5
        if (burst > 0) return
        while (theirGun <= 0) {
            theirGun += 1 / RATE
            fire(f.position + f.attitude().rotate(MUZZLE), f.velocity, to, SKILLS[number].strayDeg, false)
        }
    }

    private fun fire(from: Vec3, v: Vec3, to: Vec3, strayDeg: Double, yours: Boolean) {
        val side = Flyer.level(to)
        val other = to cross side
        val s = strayDeg.rad()
        val way = (to + side * (s * (random.nextDouble() + random.nextDouble() - 1)) + other * (s * (random.nextDouble() + random.nextDouble() - 1))).normalized()
        rounds += Round(from, v + way * MUZZLE_SPEED, yours)
    }

    private fun flyRounds(dt: Double, sim: FlightSim) {
        val f = foe
        val drop = Vec3(0.0, 0.0, 0.5 * Atmosphere.G0)
        val it = rounds.iterator()
        while (it.hasNext()) {
            val r = it.next()
            // Its fall is worked out from its age, so its velocity needn't change.
            val fall = drop * ((r.age + dt) * (r.age + dt) - r.age * r.age)
            val move = r.velocity * dt + fall
            val from = r.position
            r.position += move
            r.age += dt
            val target = if (r.yours) f?.position else sim.position
            val going = if (r.yours) f?.velocity else sim.velocity
            var hit = false
            if (target != null && going != null) {
                // The nearest it came to the target during this step; both have already moved.
                val rel0 = from - (target - going * dt)
                val rel = move - going * dt
                val k = (-(rel0 dot rel) / max(rel dot rel, 1e-9)).coerceIn(0.0, 1.0)
                hit = (rel0 + rel * k).length() < HIT_M
            }
            if (hit) {
                it.remove()
                if (r.yours) {
                    if (f != null && !f.falling && ++theirHits >= THEIR_HITS) {
                        f.fall(0.0)
                        say("OPPONENT ${number + 1} DOWN", true, 3.0)
                    }
                } else {
                    sinceHit = 0.0
                    if (++yourHits >= YOUR_HITS) sim.wreck("Shot down")
                }
            } else if (r.age > ROUND_LIFE) it.remove()
        }
    }

    override fun state() = ChallengeState(
        kind, clock, finished, saying, isGood,
        opponent = foe?.snapshot(afterburner = if (foe?.falling == true) 0.0 else 0.6, traffic = false),
        round = number,
        theirs = if (foe == null) 0.0 else 1.0 - theirHits.coerceAtMost(THEIR_HITS).toDouble() / THEIR_HITS,
        yours = 1.0 - yourHits.coerceAtMost(YOUR_HITS).toDouble() / YOUR_HITS,
        tracers = rounds.map { Tracer(it.position, it.velocity, it.yours) },
        lead = lead, onTarget = onTarget, underFire = sinceHit < 1.0, onYourTail = onTail,
    )
}

/** The gun's muzzle on the fighter: in the right wing root, as on the real one. */
private val MUZZLE = Vec3(3.0, 1.3, -0.6)

/**
 * Everyone but you: the traffic, or the challenge being flown (which has the sky to itself).
 * Kept by the session and stepped with the simulation.
 */
class World {
    /** Set by the GL thread; null when just flying. */
    var challenge: Challenge? = null; private set
    private var traffic: Traffic? = null
    private var clock = 0.0
    private val surprise = Surprise()

    fun start(kind: ChallengeKind, sim: FlightSim) {
        challenge = Challenge.of(kind).also { it.place(sim) }
        restarted(sim)
    }

    /** The flight began again somewhere else, without a challenge. */
    fun clear(sim: FlightSim) {
        challenge = null
        restarted(sim)
    }

    private fun restarted(sim: FlightSim) {
        traffic = null
        surprise.reset()
        clock = sim.time
    }

    /** Brings everyone up to [sim]'s time, with traffic as [mode] asks. [surprises]: something may go wrong ([Surprise]). */
    fun step(sim: FlightSim, mode: TrafficMode, surprises: Boolean = false) {
        val dt = (sim.time - clock).coerceIn(0.0, 0.2)
        clock = sim.time
        val wanted = if (challenge != null) TrafficMode.OFF else mode
        if (wanted != (traffic?.mode ?: TrafficMode.OFF)) traffic = if (wanted == TrafficMode.OFF) null else Traffic(wanted)
        if (dt <= 0) return
        challenge?.step(dt, sim)
        if (surprises && challenge == null) surprise.step(dt, sim)
        traffic?.step(dt, sim.position, sim.velocity)
        if (sim.crashed) return
        for (o in others()) {
            // Touching: nearer than a third of the two lengths together.
            if ((o.position - sim.position).length() < (o.spec.lengthM + sim.spec.lengthM) * 0.33) sim.wreck("Hit another aircraft")
        }
    }

    fun others(): List<OtherAircraft> = challenge?.state()?.opponent?.let { listOf(it) } ?: traffic?.snapshot() ?: emptyList()
}
