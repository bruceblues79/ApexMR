package com.apexmr.centripetal.practice

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwanBrakeReplayTest {
    @Test fun acceptedBenchInputsKeepTheirSwanPoseContactAndBrake() {
        for (recordingTime in listOf("1908", "1922", "1932")) {
            for (row in replay(recordingTime)) {
                val recorded = checkNotNull(row.recorded)
                val message = "$recordingTime @ ${row.time} ns"
                assertEquals(message, recorded.pose, row.solved.pose)
                assertEquals(message, recorded.left, row.solved.left)
                assertEquals(message, recorded.right, row.solved.right)
                assertEquals(message, recorded.brake, row.solved.brake, 0f)
            }
        }
    }

    @Test fun latestHeldBrakeDoesNotDropBeforeTheFingerRelaxes() {
        val rows = replay("1747")
        assertEquals(2399, rows.size)
        val cuts = listOf(
            20_769_262_596L to 20_740_000_000L..20_850_000_000L,
            26_693_139_677L to 26_665_000_000L..26_760_000_000L,
        )
        for ((cut, range) in cuts) {
            val window = rows.filter { it.time in range }
            assertTrue(window.size >= 2 && window.any { it.time == cut })
            println("Swan held cut " + window.first { it.time == cut }.solved.let {
                "$cut: brake=${it.brake} contact=${it.right.brakeContact} residual=${it.right.residual}"
            })
            assertTrue(window.joinToString { "${it.time}=${it.solved.right} / ${it.solved.brake}" },
                window.all { it.solved.right.state == HandState.LEVER && it.solved.brake >= .99f })
        }
        val release = rows.filter { it.time in 11_350_000_000L..11_390_000_000L }
        assertTrue(release.first().solved.brake > .10f)
        assertEquals(HandState.LEVER, release.last().solved.right.state)
        assertEquals(0f, release.last().solved.brake, 0f)
    }

    @Test fun confirmedHeldBrakeSurvivesTheNineSecondVideoIncident() {
        val window = replay("1706").filter { it.time in 7_310_000_000L..7_390_000_000L }
        assertTrue(window.size >= 4)
        println("Swan confirmed hold " + window.map { Triple(it.time, it.solved.brake, it.solved.right.brakeContact) })
        assertTrue(window.joinToString { "${it.time}=${it.solved.right} / ${it.solved.brake}" }, window.all {
            it.solved.right.state == HandState.LEVER && it.solved.brake in .83f.. .92f
        })
    }
    @Test fun closingIntoTheGraspDoesNotActivateTheBrake() {
        val replay = replay("1624")
        assertEquals(2213, replay.size)
        val grasp = replay.first { it.time >= 6_053_442_654L }
        assertEquals(HandState.GRIP, grasp.solved.right.state)
        assertEquals(0f, grasp.solved.brake, 0f)
    }

    @Test fun latchedBrakeRetainsThePreviouslyRecordedFullBrakeWindows() {
        for ((dock, drop) in listOf(
            6_053_442_654L to 7_984_430_413L,
            11_507_022_547L to 16_973_809_212L,
            18_218_000_000L to 28_540_286_708L,
        )) {
            val held = replay("1624", dock)
            assertEquals(HandState.LEVER, held.first().solved.right.state)
            val around = held.filter { it.time in drop - 50_000_000..drop + 200_000_000 }
            println("Swan previousCutNs=$drop frames=${around.size} minBrake=${around.minOf { it.solved.brake }}")
            assertTrue("Brake lost at " + drop / 1e9 + "s", around.isNotEmpty() && around.all {
                it.solved.right.state == HandState.LEVER && it.solved.brake >= .9f
            })
        }
    }

    @Test fun latestSwanReplaySeparatesTheFirstGraspAndSubsequentDeliberateDock() {
        val replay = replay("1649")
        assertEquals(2830, replay.size)
        val firstGrip = replay.first { it.solved.right.state == HandState.GRIP }
        val docks = replay.zipWithNext().mapNotNull { (a, b) ->
            b.takeIf { a.solved.right.state != HandState.LEVER && b.solved.right.state == HandState.LEVER }
        }
        println("Swan latest firstGrip=${firstGrip.time} docks=${docks.map { it.time }}")
        assertTrue(firstGrip.time in 800_000_000L..1_300_000_000L)
        assertTrue(docks.first().time in 3_750_000_000L..4_100_000_000L)
        val oldCut = replay.first { it.time >= 12_970_000_000L }
        assertEquals(HandState.LEVER, oldCut.solved.right.state)
        assertTrue(oldCut.solved.brake in .55f.. .70f)
        assertTrue(docks.any { it.time in 31_500_000_000L..31_750_000_000L && it.solved.brake == 0f })
        for (time in listOf(8_000_000_000L, 20_000_000_000L, 24_000_000_000L)) {
            val row = replay.first { it.time >= time }
            assertEquals(HandState.LEVER, row.solved.right.state)
            assertTrue("Brake at ${row.time}: ${row.solved.brake}", row.solved.brake > .1f)
        }
    }

    private fun replay(recordingTime: String, dockAt: Long? = null): List<Row> {
        val evidence = sequenceOf(File("."), File("..")).map {
            File(it, "documents/plan/phase-02c-evidence/swan-grip-20261214-$recordingTime.txt")
        }.first { it.isFile }
        val lines = evidence.readLines()
        val origin = number(lines.first(), "startNs").toLong()
        val frames = lines.filter { it.startsWith("frame ") }
        val start = dockAt?.let { marker -> frames.indexOfFirst { number(it, "t").toLong() >= origin + marker } } ?: 0
        val initial = if (start == 0) lines.first().substringAfter("initialPose=")
            else frames[start - 1].substringAfter(" target=")
        val control = GripControl(MotoGeometry(BASE_GRIP_WIDTH), pose(initial))
        return frames.drop(start).mapIndexed { index, line ->
            val now = number(line, "t").toLong()
            val input = HandFrame(number(line, "source").toLong(), number(line, "received").toLong(),
                hand(line.substringAfter(" inputL=").substringBefore(" inputR=")),
                hand(line.substringAfter(" inputR=").substringBefore(" throttle=")))
            val out = if (index == 0 && dockAt != null) {
                val deliberate = checkNotNull(input.right).copy(reachingLever = true)
                repeat(2) {
                    val time = now - (2 - it) * BenchTrace.periodNs
                    control.advance(HandFrame(time, time, null, deliberate), time)
                }
                control.advance(input.copy(right = deliberate), now)
            } else control.advance(input, now)
            val recorded = if (recordingTime in listOf("1908", "1922", "1932")) {
                Recorded(
                    pose(line.substringAfter(" target=")),
                    decision(line.substringAfter(" left=")),
                    decision(line.substringAfter(" right=")),
                    number(line, "brake").toFloat(),
                )
            } else null
            Row(now - origin, out, recorded)
        }
    }

    private fun pose(text: String): MotoPose {
        val values = text.substringAfter("MotoPose(").substringBefore(')')
            .split(", ").map { it.substringAfter('=').toFloat() }
        return MotoPose(values[0], values[1], values[2], values[3])
    }

    private data class Row(val time: Long, val solved: BenchOutput, val recorded: Recorded?)

    private data class Recorded(
        val pose: MotoPose, val left: HandDecision, val right: HandDecision,
        val brake: Float,
    )

    private fun decision(text: String): HandDecision {
        val (state, reason, residual, contact) = text.substringAfter("HandDecision(").substringBefore(')')
            .split(", ").map { it.substringAfter('=') }
        return HandDecision(HandState.valueOf(state), HandReason.valueOf(reason), residual.toFloatOrNull(),
            contact.takeUnless { it == "null" }?.let(BrakeContact::valueOf))
    }

    private fun number(text: String, field: String) =
        text.substringAfter("$field=").substringBefore(' ')

    private val handPattern = Regex(
        """HandInput\(palm=(.*), palmNormal=(.*), curl=([^,]+), indexCurl=([^,]+), finger=(.*), reachingLever=(true|false), indexDistal=(.*?)(?:, indexBends=.*)?\)"""
    )
    private val pointPattern = Regex("""Meters\(x=([^,]+), y=([^,]+), z=([^,]+)\)""")

    private fun hand(text: String): HandInput? {
        if (text == "null") return null
        val (palm, normal, curl, index, tip, reaching, distal) = handPattern.matchEntire(text)!!.destructured
        return HandInput(checkNotNull(point(palm)), checkNotNull(point(normal)), curl.toFloat(), index.toFloat(),
            point(tip), reaching.toBooleanStrict(), point(distal))
    }

    private fun point(text: String): Meters? {
        if (text == "null") return null
        val (x, y, z) = pointPattern.matchEntire(text)!!.destructured
        return Meters(x.toFloat(), y.toFloat(), z.toFloat())
    }
}
