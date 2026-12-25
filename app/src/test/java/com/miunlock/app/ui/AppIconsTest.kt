package com.miunlock.app.ui

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import com.miunlock.app.ui.theme.AppIcons
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Набір іконок лишається одним цілим: однакова лінія, без повторів і без чужих наборів. */
class AppIconsTest {
    private val icons = AppIcons::class.java.declaredMethods
        .filter { it.returnType == ImageVector::class.java && it.parameterCount == 0 }
        .associate { it.name.removePrefix("get") to it.invoke(AppIcons) as ImageVector }

    private fun ImageVector.path() = root.single() as VectorPath

    @Test
    fun `усі іконки намальовано однаковою лінією`() {
        assertTrue(icons.size > 30)
        for ((name, icon) in icons) {
            assertEquals(name, icon.name)
            assertEquals(name, 2f, icon.path().strokeLineWidth)
            assertEquals(name, StrokeCap.Round, icon.path().strokeLineCap)
            assertNull(name, icon.path().fill)
        }
    }

    @Test
    fun `двох однакових іконок немає, і кожна десь потрібна`() {
        assertEquals(icons.size, icons.values.map { it.path().pathData }.toSet().size)
        val code = File("src/main/java").walk().filter { it.extension == "kt" && it.name != "AppIcons.kt" }.joinToString("\n") { it.readText() }
        assertEquals(emptyList<String>(), icons.keys.filterNot { Regex("AppIcons\\.$it\\b").containsMatchIn(code) })
        assertTrue("material.icons" !in code)
    }
}
