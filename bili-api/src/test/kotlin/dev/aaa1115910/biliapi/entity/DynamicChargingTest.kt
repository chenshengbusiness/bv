package dev.aaa1115910.biliapi.entity

import bilibili.app.dynamic.v2.DynModuleType
import bilibili.app.dynamic.v2.DynamicItem
import bilibili.app.dynamic.v2.MdlDynArchive
import bilibili.app.dynamic.v2.MdlDynPGC
import bilibili.app.dynamic.v2.Module
import bilibili.app.dynamic.v2.ModuleAuthor
import bilibili.app.dynamic.v2.ModuleDynamic
import bilibili.app.dynamic.v2.VideoBadge
import dev.aaa1115910.biliapi.entity.user.DynamicVideo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DynamicChargingTest {
    private fun item(dynamic: ModuleDynamic.Builder) = DynamicItem.newBuilder()
        .addModules(Module.newBuilder().setModuleType(DynModuleType.module_author)
            .setModuleAuthor(ModuleAuthor.newBuilder().setPtimeLabelText("今天")))
        .addModules(Module.newBuilder().setModuleType(DynModuleType.module_dynamic).setModuleDynamic(dynamic))
        .build()

    @Test
    fun `archive keeps charging badge even behind ordinary badge`() {
        val dynamic = DynamicVideo.fromDynamicVideoItem(item(ModuleDynamic.newBuilder().setDynArchive(
            MdlDynArchive.newBuilder().setAvid(1).setCid(2).setCanPlay(true)
                .setCoverLeftText2("0").setCoverLeftText3("0")
                .addBadge(VideoBadge.newBuilder().setText("动态视频"))
                .addBadgeCategory(VideoBadge.newBuilder().setText("充电专属"))
        )))!!
        assertEquals("充电专属", dynamic.badge)
        assertTrue(dynamic.isChargingExclusive)
    }

    @Test
    fun `archive carrying pgc identity retains episode and season`() {
        val dynamic = DynamicVideo.fromDynamicVideoItem(item(ModuleDynamic.newBuilder().setDynArchive(
            MdlDynArchive.newBuilder().setAvid(1).setCid(2).setIsPGC(true)
                .setEpisodeId(3).setPgcSeasonId(4).setCoverLeftText2("0").setCoverLeftText3("0")
        )))!!
        assertEquals(3, dynamic.epid)
        assertEquals(4, dynamic.seasonId)
    }

    @Test
    fun `disabled autoplay and normal badge do not imply charging`() {
        val dynamic = DynamicVideo.fromDynamicVideoItem(item(ModuleDynamic.newBuilder().setDynArchive(
            MdlDynArchive.newBuilder().setAvid(1).setCid(2).setCanPlay(false)
                .setCoverLeftText2("0").setCoverLeftText3("0")
                .addBadge(VideoBadge.newBuilder().setText("会员"))
        )))!!
        assertEquals("会员", dynamic.badge)
        assertFalse(dynamic.isChargingExclusive)
    }

    @Test
    fun `pgc keeps charging badge and episode identity`() {
        val dynamic = DynamicVideo.fromDynamicVideoItem(item(ModuleDynamic.newBuilder().setDynPgc(
            MdlDynPGC.newBuilder().setAid(1).setCid(2).setEpid(3).setSeasonId(4)
                .setCoverLeftText2("0").setCoverLeftText3("0")
                .addBadge(VideoBadge.newBuilder().setText("充电视频"))
        )))!!
        assertEquals("充电视频", dynamic.badge)
        assertEquals(3, dynamic.epid)
        assertEquals(4, dynamic.seasonId)
    }
}
