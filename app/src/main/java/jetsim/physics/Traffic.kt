package jetsim.physics

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Where the user wants other aircraft. The names are saved in settings: never rename one. */
enum class TrafficMode(val label: String) {
    OFF("off"),
    AIRPORT("near the home field"),
    AROUND("around you"),
}

/**
 * Other aircraft to share the sky with. Near the airport, five fly circuits west and east of the
 * runway, never over it, so none is ever in the way of a take-off or a landing. Around you, four
 * wander within a few kilometres of wherever you are, at about your height and speed; one left
 * behind comes back ahead of you, too far off to be seen arriving.
 */
class Traffic(val mode: TrafficMode, seed: Int = 7) {
    private class Member(val flyer: Flyer, val circuit: Circuit?, var leg: Int = 0) {
        /** Where it is making for, from where you are. */
        var goal = Vec3.ZERO
        var goalTime = -1.0
    }

    /** A loop of points ([Vec3], metres), flown at [speed]; the wheels are down on it if [gear]. */
    class Circuit(val speed: Double, val gear: Boolean, vararg val points: Vec3)

    companion object {
        /** Beside the runway at 130 m with the wheels down, then round to the west at 450 m. */
        val LOW = Circuit(105.0, true,
            Vec3(-4600.0, -280.0, -240.0), Vec3(-200.0, -280.0, -130.0), Vec3(3000.0, -280.0, -130.0), Vec3(5200.0, -600.0, -260.0),
            Vec3(6600.0, -2600.0, -420.0), Vec3(4500.0, -4600.0, -450.0), Vec3(-2500.0, -4600.0, -450.0), Vec3(-7000.0, -4000.0, -420.0), Vec3(-7800.0, -2000.0, -380.0),
        )
        /** A faster, higher one to the east. */
        val HIGH = Circuit(175.0, false,
            Vec3(-4000.0, 1100.0, -700.0), Vec3(5500.0, 1100.0, -700.0), Vec3(8500.0, 4000.0, -900.0),
            Vec3(5500.0, 6900.0, -1000.0), Vec3(-4000.0, 6900.0, -1000.0), Vec3(-7000.0, 4000.0, -800.0),
        )
        /** Round the whole field, well above the other two. */
        val OVERHEAD = Circuit(190.0, false, *Array(8) { val a = it * PI / 4; Vec3(1500.0 + 7000.0 * cos(a), 7000.0 * sin(a), -2300.0) })

        /** This far short of a corner, the next leg begins (metres). */
        private const val TURN_IN_M = 900.0
        /** Where a wingman flies: behind and to the right of its leader, a little low. */
        private val WINGMAN = Vec3(-21.0, 19.0, 2.5)
        private const val HARDEST_G = 2.4
        /** Further off than this over the ground, one of those around you is put back ahead. */
        const val LEFT_BEHIND_M = 13000.0
        /** The kinds of aircraft it uses, and whether with the wheels down, for making their shapes ahead of time. */
        fun kinds(mode: TrafficMode): List<Pair<String, Boolean>> = when (mode) {
            TrafficMode.OFF -> emptyList()
            TrafficMode.AIRPORT -> listOf("hb" to true, "swb" to true, "asf" to false, "fwb" to false)
            TrafficMode.AROUND -> listOf("asf" to false, "hb" to false, "swb" to false, "fwb" to false)
        }
    }

    private val random = Random(seed)
    private val members = ArrayList<Member>()
    private var time = 0.0

    init {
        if (mode == TrafficMode.AIRPORT) {
            fun join(id: String, c: Circuit, leg: Int) {
                val from = c.points[leg]
                val to = c.points[(leg + 1) % c.points.size]
                members += Member(Flyer(Aircraft.byId(id), from, to - from, c.speed), c, (leg + 1) % c.points.size)
            }
            join("asf", HIGH, 0)
            join("hb", LOW, 0)
            join("swb", LOW, 4)
            join("fwb", OVERHEAD, 2)
        }
    }

    /** Moves everyone on by [dt], for an aircraft at [you] going at [velocity]. */
    fun step(dt: Double, you: Vec3, velocity: Vec3) {
        time += dt
        if (mode == TrafficMode.AROUND && members.isEmpty()) {
            for ((i, id) in listOf("asf", "hb", "swb", "fwb").withIndex()) {
                val m = Member(Flyer(Aircraft.byId(id), Vec3.ZERO, Vec3.X, 200.0), null)
                members += arrive(m, you, velocity, 1300.0 + 700.0 * i)
            }
        }
        for (i in members.indices) {
            val m = members[i]
            if (m.circuit != null) circuit(dt, m, m.circuit) else members[i] = wander(dt, m, you, velocity)
        }
    }

    private fun circuit(dt: Double, m: Member, c: Circuit) {
        val f = m.flyer
        if ((c.points[m.leg] - f.position).let { it.x * it.x + it.y * it.y } < TURN_IN_M * TURN_IN_M) m.leg = (m.leg + 1) % c.points.size
        // Join the line between the points, not only the next one, so that a straight leg is straight.
        val to = c.points[m.leg]
        val from = c.points[(m.leg + c.points.size - 1) % c.points.size]
        val along = (to - from).normalized()
        val done = (f.position - from) dot along
        val target = from + along * min(done + 900.0, (to - from).length())
        turn(dt, f, (target - f.position).normalized(), 90.0, c.speed)
    }

    /** [m] again, somewhere ahead of you, [far] metres off, going more or less your way or across it. */
    private fun arrive(m: Member, you: Vec3, velocity: Vec3, far: Double): Member {
        val heading = if (velocity.length() > 30) atan2(velocity.y, velocity.x) else random.nextDouble(-PI, PI)
        val bearing = heading + random.nextDouble(-0.8, 0.8)
        val spec = m.flyer.spec
        val at = height(Vec3(you.x + far * cos(bearing), you.y + far * sin(bearing), you.z + random.nextDouble(-500.0, 300.0)), spec)
        val going = heading + random.nextDouble(-1.6, 1.6)
        return Member(Flyer(spec, at, Vec3(cos(going), sin(going), 0.0), speedFor(spec, at, velocity)), null)
    }

    private fun wander(dt: Double, was: Member, you: Vec3, velocity: Vec3): Member {
        val m = if (hypot(was.flyer.position.x - you.x, was.flyer.position.y - you.y) > LEFT_BEHIND_M) arrive(was, you, velocity, random.nextDouble(9000.0, 11000.0)) else was
        val f = m.flyer
        val moving = velocity.length() > 30
        if (time > m.goalTime || (you + m.goal - f.position).length() < 600.0) {
            // All round you when you are standing still; mostly ahead when you aren't, where you can see them.
            val a = if (moving) atan2(velocity.y, velocity.x) + random.nextDouble(-0.75, 0.75) else random.nextDouble(-PI, PI)
            val r = random.nextDouble(700.0, 2600.0)
            m.goal = Vec3(r * cos(a), r * sin(a), random.nextDouble(-350.0, 300.0))
            m.goalTime = time + random.nextDouble(12.0, 24.0)
        }
        // It moves along with you, so aim ahead of it.
        var aim = (height(you + m.goal + velocity * 6.0, f.spec) - f.position).normalized()
        // Keep out of your way, and each other's.
        aim = (aim + f.keepAway(you, velocity, 450.0, 8.0)).normalized()
        for (o in members) if (o !== was && o !== m) aim = (aim + f.keepAway(o.flyer.position, o.flyer.velocity, 350.0, 8.0)).normalized()
        aim = Vec3(aim.x, aim.y, aim.z.coerceIn(-0.2, 0.2)).normalized()
        // Faster when it is behind you, slower when ahead: they keep up with you, not with where you were.
        val ahead = if (moving) (f.position - you - m.goal) dot velocity.normalized() else 0.0
        turn(dt, f, aim, 250.0, speedFor(f.spec, f.position, velocity * (1 - 0.25 * (ahead / 1500.0).coerceIn(-1.0, 1.0))))
        return m
    }

    /** [p] at a height [spec] can fly at, clear of the ground. */
    private fun height(p: Vec3, spec: AircraftSpec): Vec3 {
        val ground = Terrain.height(p.y, p.x)
        return Vec3(p.x, p.y, -(-p.z).coerceIn(ground + 400.0, max(spec.cruiseAltM, ground + 500.0)))
    }

    /** Flies [f] towards [aim] the way an aircraft with nobody to fight does, pulling harder only to clear a mountain. */
    private fun turn(dt: Double, f: Flyer, aim: Vec3, clearance: Double, speed: Double) {
        val nimble = f.spec.maxLoadFactor > 5
        val path = f.clearOfGround(aim, clearance, HARDEST_G)
        f.steer(dt, path, speed, if (f.mustClimb) HARDEST_G else if (nimble) 2.0 else 1.35, if (nimble) 1.4 else 0.45)
    }

    /** About your speed, within what [spec] can do. */
    private fun speedFor(spec: AircraftSpec, at: Vec3, velocity: Vec3): Double {
        val most = min(spec.cruiseMach, 1.5) * Atmosphere.at(max(-at.z, 0.0)).speedOfSound
        return velocity.length().coerceIn(min(1.7 * spec.approachSpeedMs, most), most)
    }

    fun snapshot(): List<OtherAircraft> = buildList {
        for (m in members) {
            val s = m.flyer.snapshot(gearDown = m.circuit?.gear == true)
            add(s)
            // Fighters go about in pairs.
            if (m.flyer.spec.id == "asf") add(OtherAircraft(s.spec, s.position + s.attitude.rotate(WINGMAN), s.attitude, s.velocity, s.load))
        }
    }
}
