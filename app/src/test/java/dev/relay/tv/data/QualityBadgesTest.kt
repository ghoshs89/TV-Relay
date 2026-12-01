package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class QualityBadgesTest {
    private fun badges(name: String) = QualityBadges.of(SourceParser.traits(name))

    @Test
    fun aRemuxWithDolbyVisionAndAtmos() {
        assertEquals(
            listOf("4k", "remux", "dv", "atmos", "71"),
            badges("Movie.2019.2160p.UHD.BluRay.REMUX.DV.HDR10.TrueHD.7.1.Atmos-GRP"),
        )
    }

    @Test
    fun aWebDlWithPlainHdrAndDigitalPlus() {
        assertEquals(listOf("1080p", "webdl", "hdr", "ddp", "51"), badges("Show.S01E02.1080p.WEB-DL.HDR.DDP5.1.H.264-GRP"))
    }

    @Test
    fun hdr10AndHdr10PlusAreTold() {
        assertEquals("hdr10", badges("Film.2160p.WEB-DL.HDR10.x265").first { it.startsWith("hdr") })
        assertEquals("hdr10p", badges("Film.2160p.WEB-DL.HDR10+.x265").first { it.startsWith("hdr") })
    }

    @Test
    fun dtsFlavoursAreTold() {
        assertEquals("dtsx", badges("Film.1080p.BluRay.DTS-X.7.1").first { it.startsWith("dts") })
        assertEquals("dtshdma", badges("Film.1080p.BluRay.DTS-HD.MA.5.1").first { it.startsWith("dts") })
        assertEquals("dtshd", badges("Film.1080p.BluRay.DTS-HD.5.1").first { it.startsWith("dts") })
        assertEquals("dts", badges("Film.1080p.BluRay.DTS.5.1").first { it.startsWith("dts") })
    }

    @Test
    fun imaxAndSourceKinds() {
        assertEquals("imax-e", badges("Film.2024.IMAX.Enhanced.2160p.WEB-DL").last())
        assertEquals("imax", badges("Film.2024.IMAX.1080p.BluRay").last())
        assertEquals("webrip", badges("Film.1080p.WEBRip.x264").first { it != "1080p" })
        assertEquals("hdtv", badges("Show.S01E01.720p.HDTV.x264").first { it != "720p" })
    }

    @Test
    fun aFilmCalledCamIsNotACamRip() {
        assertNull(SourceParser.traits("Cam.2018.1080p.WEB-DL").medium.takeIf { it == Medium.CAM })
        assertEquals(Medium.CAM, SourceParser.traits("Film.2024.CAM.x264").medium)
    }

    @Test
    fun aNameWithNothingToSayGetsNoBadges() {
        assertEquals(emptyList<String>(), badges("Some Film"))
    }

    @Test
    fun everyBadgeNameHasAPictureFile() {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/assets/badges") }.first { it.exists() }
        val names = listOf(
            "4k", "1440p", "1080p", "720p", "480p", "remux", "bluray", "webdl", "webrip", "hdtv", "dvdrip", "dvdscr", "cam",
            "dv", "hdr10p", "hdr10", "hdr", "hlg", "atmos", "truehd", "dtsx", "dtshdma", "dtshd", "dts", "ddp", "dd", "aac", "opus",
            "71", "51", "20", "10", "imax-e", "imax",
        )
        val missing = names.filter { !File(dir, "$it.svg").exists() }
        assertEquals(emptyList<String>(), missing)
    }
}
