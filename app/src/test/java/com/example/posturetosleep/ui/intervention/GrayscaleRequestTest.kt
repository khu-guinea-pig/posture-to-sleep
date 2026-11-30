package com.example.posturetosleep.ui.intervention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GrayscaleRequestTest {
    private fun effect(on: Boolean, zone: PostureZone) = EffectState(effectsOn = on, zone = zone, angleDegrees = null)

    @Test fun outsideIsGrayscaleWithinIsColor() {
        assertEquals(0.0, GrayscaleRequest.from(effect(true, PostureZone.OUTSIDE)).targetSaturation(false), 0.0)
        assertEquals(1.0, GrayscaleRequest.from(effect(true, PostureZone.WITHIN)).targetSaturation(false), 0.0)
        assertEquals(0.0, GrayscaleRequest.from(effect(true, PostureZone.OUTSIDE)).targetSaturation(true), 0.0)
    }

    @Test fun effectsOffIsAlwaysColor() {
        assertEquals(1.0, GrayscaleRequest.from(effect(false, PostureZone.OUTSIDE)).targetSaturation(false), 0.0)
        assertEquals(1.0, GrayscaleRequest.OFF.targetSaturation(false), 0.0)
    }

    @Test fun cornerMaskOnlyWithinTarget() {
        assertTrue(effect(true, PostureZone.WITHIN).cornerMask)
        assertFalse(effect(true, PostureZone.OUTSIDE).cornerMask)
        assertFalse(effect(false, PostureZone.WITHIN).cornerMask)
        assertFalse(EffectState.OFF.grayscale)
    }
}
