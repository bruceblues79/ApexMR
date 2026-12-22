package com.apexmr.centripetal.practice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BenchDisplayTest {
    @Test fun reclaimingTheRigRestoresPoseAndMaterialsEvenWhenTheyMatchTheBenchCache() {
        val bench = BenchSession()
        var pose = MotoPose()
        var left = false
        var right = HandState.FREE
        fun render() = bench.display.apply(MotoPose(), false, HandState.FREE,
            { pose = it }, { left = it }, { right = it })

        render()
        pose = MotoPose(steer = .1f, rightLever = .25f)
        left = true
        right = HandState.LEVER
        render()
        assertEquals(.25f, pose.rightLever, 0f)
        assertEquals(HandState.LEVER, right)

        bench.reclaimDisplay()
        render()
        assertEquals(MotoPose(), pose)
        assertFalse(left)
        assertEquals(HandState.FREE, right)
        assertFalse(bench.display.restorePending)
    }
}
