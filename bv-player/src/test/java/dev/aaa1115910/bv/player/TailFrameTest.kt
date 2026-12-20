package dev.aaa1115910.bv.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TailFrameTest {
    @Test fun rejectsBlackFadesAndSmallLogos() {
        assertFalse(hasPicture { _, _ -> 0xff000000.toInt() })
        assertFalse(hasPicture { _, _ -> 0x101010 })
        assertFalse(hasPicture { x, y -> if (x < 3 && y < 3) 0xffffff else 0 })
    }

    @Test fun keepsPictureBetweenBlackBars() {
        assertTrue(hasPicture { _, y -> if (y in 2..6) 0x205030 else 0 })
    }
}
