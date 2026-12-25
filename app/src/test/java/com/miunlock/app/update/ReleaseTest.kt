package com.miunlock.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    private fun asset(size: Long = 42, extra: String = "") = """
        {"name":"MiUnlockApp-v1.2.3-build4.apk","size":$size,
         "browser_download_url":"https://github.com/example/app.apk"$extra}
    """

    private fun parse(assets: String) = Release.parse("""[null,{"assets":[null,$assets]}]""")

    @Test
    fun skipsInvalidEntriesAndNormalizesDigest() {
        val hash = "AB".repeat(32)
        val valid = asset(extra = ""","digest":"sha256:$hash"""")
        val release = parse("${asset(0)},${asset(-1)},$valid").single()
        assertEquals(hash.lowercase(), release.sha256)
        assertEquals(42L, release.size)
    }

    @Test
    fun rejectsMalformedDigest() {
        for (value in listOf("sha256:abc", "sha256:" + "x".repeat(64), "md5:abc")) {
            assertTrue(parse(asset(extra = ""","digest":"$value"""")).isEmpty())
        }
    }

    @Test
    fun acceptsOlderAssetsWithoutDigest() {
        assertNull(parse(asset()).single().sha256)
        assertNull(parse(asset(extra = ""","digest":null""")).single().sha256)
    }
}
