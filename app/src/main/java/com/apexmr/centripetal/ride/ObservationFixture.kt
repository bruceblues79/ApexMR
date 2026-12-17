package com.apexmr.centripetal.ride

import com.apexmr.centripetal.practice.BenchTrace
import com.apexmr.centripetal.practice.HandFrame
import com.apexmr.centripetal.practice.HandInput
import com.apexmr.centripetal.practice.IndexBends
import com.apexmr.centripetal.practice.Meters
import java.io.File

internal const val OBS_TICK_NS = 1_000_000_000L / RIDE_HZ
internal data class ObservationProbe(val label: String, val sample: ControlSample?)

internal interface ObservationFixture {
    fun sample(tick: Long, now: Long, window: ObservationWindow, control: ObservedGrip): ObservationProbe
}

internal class FaultFixture : ObservationFixture {
    private val segment = BenchTrace.steps.dropWhile { it.label != "brake_grab" }
        .takeWhile { !it.label.startsWith("left_dock") }
    private val neutral = segment.first().frame
    private val gas = segment.first { it.label == "brake_gas" }.frame
    private var lastFrame: HandFrame? = null
    private var latest: HandFrame? = null
    private var heldBrake: ControlSample? = null
    private var heldGas: ControlSample? = null

    override fun sample(tick: Long, now: Long, window: ObservationWindow, control: ObservedGrip): ObservationProbe {
        fun publish(label: String, frame: HandFrame?): ObservationProbe {
            latest = frame?.copy(sourceTime = now, receivedNs = now)
            return ObservationProbe(label, control.publish(latest, now, window))
        }
        val index = (tick - 4) / 2
        if (tick >= 4 && index < segment.size && tick % 2 == 0L) {
            val step = segment[index.toInt()]
            val raw = if (step.label == "brake_lost") checkNotNull(lastFrame).copy(right = null) else step.frame
            lastFrame = raw
            val probe = publish(if (step.label == "brake_lost") "INJECT_RIGHT_MISSING_BRAKING" else step.label, raw)
            if (step.label == "brake_only") heldBrake = probe.sample
            if (step.label == "right_gas_again") heldGas = probe.sample
            return probe
        }
        return when (tick) {
            70L -> ObservationProbe("INJECT_STALE_GAS", checkNotNull(heldGas))
            71L -> ObservationProbe("INJECT_STALE_BRAKE", checkNotNull(heldBrake))
            73L -> publish("ZERO_BEFORE_LOSS", neutral)
            74L -> publish("GAS_BEFORE_LOSS", gas)
            75L -> publish("INJECT_RIGHT_MISSING_THROTTLE", gas.copy(right = null))
            1651L -> ObservationProbe("INJECT_PRIOR_EPOCH_GAS", checkNotNull(heldGas))
            1652L -> ObservationProbe("INJECT_PRE_RESET_RETAGGED_BRAKE", checkNotNull(heldBrake).copy(epoch = window.epoch))
            1653L -> publish("HELD_THROUGH_RESET", gas)
            1654L -> publish("OPEN_AFTER_RESET", neutral.copy(
                left = neutral.left?.copy(curl = 0f), right = neutral.right?.copy(curl = 0f)))
            1655L -> publish("REGRIP_TWISTED_AFTER_RESET", gas)
            1657L -> publish("ZERO_AFTER_RESET", neutral)
            1659L -> publish("GAS_AFTER_RESET", gas)
            else -> ObservationProbe("NO_NEW_FRAME", control.publish(latest, now, window))
        }
    }
}

internal class CaptureFixture(file: File) : ObservationFixture {
    private val frames = readHandCapture(file)
    private var index = 0
    private var latest: HandFrame? = null

    override fun sample(tick: Long, now: Long, window: ObservationWindow, control: ObservedGrip): ObservationProbe {
        val offset = 2 * OBS_TICK_NS - frames.first().at
        while (index < frames.size && frames[index].at + offset <= now) {
            val row = frames[index++]
            latest = row.frame.copy(sourceTime = row.frame.sourceTime + offset,
                receivedNs = row.frame.receivedNs + offset)
            control.publish(latest, row.at + offset, window)
        }
        return ObservationProbe(if (index == frames.size) "CAPTURE_ENDED" else "CAPTURE_FRAME",
            control.publish(latest, now, window))
    }
}

internal data class RecordedHands(val at: Long, val frame: HandFrame)

internal fun readHandCapture(file: File): List<RecordedHands> = HandCapture.read(file)

private object HandCapture {
    fun read(file: File) = file.useLines { lines ->
        val rows = lines.iterator()
        val header = rows.next()
        require(header.startsWith("schema=3 ") && "widthM=0.64 " in header &&
            "initialPose=MotoPose(roll=0.0, steer=0.0, leftLever=0.0, rightLever=0.0)" in header) {
            "Expected a schema 3, neutral start, 64 cm capture"
        }
        val data = rows.asSequence().filter { it.startsWith("frame ") }.map { line ->
            val at = field(line, "t")
            val received = field(line, "received")
            RecordedHands(at, HandFrame(field(line, "source"), received,
                parseHand(line.substringAfter(" inputL=").substringBefore(" inputR=")),
                parseHand(line.substringAfter(" inputR=").substringBefore(" throttle="))))
        }.toList()
        require(data.isNotEmpty() && data.zipWithNext().all { (a, b) -> b.at > a.at }) { "Unordered capture" }
        data
    }

    private fun field(line: String, label: String) = line.substringAfter(" $label=").substringBefore(' ').toLong()

    private fun parseHand(text: String): HandInput? {
        if (text == "null") return null
        val values = checkNotNull(HAND.matchEntire(text)).groupValues
        return HandInput(checkNotNull(point(values[1])), checkNotNull(point(values[2])),
            values[3].toFloat(), values[4].toFloat(), point(values[5]), values[6].toBooleanStrict(),
            point(values[7]), BENDS.matchEntire(values[8])?.let {
                IndexBends(it.groupValues[1].toFloat(), it.groupValues[2].toFloat())
            }, leastFingerCurl = values[9].toFloatOrNull())
    }

    private fun point(text: String): Meters? {
        if (text == "null") return null
        val (x, y, z) = checkNotNull(POINT.matchEntire(text)).destructured
        return Meters(x.toFloat(), y.toFloat(), z.toFloat())
    }

    private val HAND = Regex("""HandInput\(palm=(.*), palmNormal=(.*), curl=([^,]+), indexCurl=([^,]+), finger=(.*), reachingLever=(true|false), indexDistal=(.*?), indexBends=(.*?)(?:, wrist=.*?, middleKnuckle=.*?)?(?:, leastFingerCurl=([^,]+))?\)""")
    private val POINT = Regex("""Meters\(x=([^,]+), y=([^,]+), z=([^,]+)\)""")
    private val BENDS = Regex("""IndexBends\(intermediateRad=([^,]+), distalRad=([^,]+)\)""")
}
