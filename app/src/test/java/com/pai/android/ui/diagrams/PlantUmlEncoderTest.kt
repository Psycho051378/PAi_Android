package com.pai.android.ui.diagrams

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlantUmlEncoderTest {

    private val sequence = "@startuml\nAlice -> Bob: Hello\n@enduml"

    @Test
    fun encodesWithPlantUmlAlphabetNotBase64() {
        // Значение проверено запросом к plantuml.com: сервер вернул SVG,
        // а не страницу "HUFFMAN encoding".
        assertEquals(
            "SoWkIImgAStDuNBCoKnELT2rKt3AJx9Iy4ZDoSddSaZDIm7A0G0",
            PlantUmlEncoder.encode(sequence)
        )
        assertTrue(PlantUmlEncoder.encode(sequence).matches(Regex("[0-9A-Za-z_-]+")))
    }

    @Test
    fun decodeRestoresOriginalText() {
        assertEquals(sequence, PlantUmlEncoder.decode(PlantUmlEncoder.encode(sequence)))
    }

    @Test
    fun urlsUseHttps() {
        val url = PlantUmlEncoder.createPlantUmlUrl(sequence)
        assertTrue(url.startsWith("https://www.plantuml.com/plantuml/svg/"))
    }
}
