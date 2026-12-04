// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/ui/PasswordEyeTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every field that hides what is typed can show it with an eye, and the two labels of the eye exist in the eight languages. */
class PasswordEyeTest {
    @Test
    fun everyHiddenFieldHasAnEyeAndItsLabelsAreTranslated() {
        val module = listOf("src", "app/src").map { File(it) }.first { File(it, "main/java").isDirectory }
        val bare = File(module, "main/java").walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            val lines = file.readLines(Charsets.UTF_8)
            lines.indices.filter { lines[it].contains("PasswordVisualTransformation()") && !lines[it].contains("VisualTransformation.None") }
                .map { "${file.name}:${it + 1}" }
        }.toList()
        assertEquals("a hidden field without an eye", emptyList<String>(), bare)
        for (folder in listOf("values", "values-de", "values-es", "values-fr", "values-it", "values-ja", "values-pt", "values-zh")) {
            val xml = File(module, "main/res/$folder/strings.xml").readText(Charsets.UTF_8)
            assertTrue("$folder lacks show_password", Regex("name=\"show_password\">[^<]+<").containsMatchIn(xml))
            assertTrue("$folder lacks hide_password", Regex("name=\"hide_password\">[^<]+<").containsMatchIn(xml))
        }
    }
}
