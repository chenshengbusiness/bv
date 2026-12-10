package dev.aaa1115910.bv.entity.carddata

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class VideoCardDataTest {
    private fun card(badge: String?, isChargingExclusive: Boolean = false) = VideoCardData(
        avid = 1,
        title = "video",
        cover = "cover",
        upName = "author",
        badge = badge,
        isChargingExclusive = isChargingExclusive
    )

    @Test
    fun `投稿视频 is not marked as charging`() {
        assertEquals(false, card("投稿视频").isChargingVideo)
    }

    @Test
    fun `charging badge is marked for title prefix`() {
        assertEquals(true, card("充电视频").isChargingVideo)
    }

    @Test
    fun `charging flag marks title when badge text is missing`() {
        assertEquals(true, card(null, isChargingExclusive = true).isChargingVideo)
    }

    @Test
    fun `unrelated badge does not mark title as charging`() {
        assertEquals(false, card("会员").isChargingVideo)
    }
}
