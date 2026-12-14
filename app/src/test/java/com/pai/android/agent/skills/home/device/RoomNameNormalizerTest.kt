package com.pai.android.agent.skills.home.device

import org.junit.Assert.assertEquals
import org.junit.Test

class RoomNameNormalizerTest {

    @Test
    fun normalizesPrepositionalAndNominativeForms() {
        assertEquals(
            RoomNameNormalizer.normalize("Коридор"),
            RoomNameNormalizer.normalize("в коридоре")
        )
        assertEquals(
            RoomNameNormalizer.normalize("Кухня"),
            RoomNameNormalizer.normalize("на кухне")
        )
        assertEquals(
            RoomNameNormalizer.normalize("Комната"),
            RoomNameNormalizer.normalize("в комнате")
        )
        assertEquals(
            RoomNameNormalizer.normalize("Гостиная"),
            RoomNameNormalizer.normalize("в гостиной")
        )
        assertEquals(
            RoomNameNormalizer.normalize("Спальня"),
            RoomNameNormalizer.normalize("в спальне")
        )
    }

    @Test
    fun handlesYoAndSpaces() {
        assertEquals(
            RoomNameNormalizer.normalize("Детская"),
            RoomNameNormalizer.normalize("в детской")
        )
        assertEquals(
            RoomNameNormalizer.normalize("Кабинет"),
            RoomNameNormalizer.normalize("в кабинете")
        )
    }

    @Test
    fun blankStaysBlank() {
        assertEquals("", RoomNameNormalizer.normalize(null))
        assertEquals("", RoomNameNormalizer.normalize("   "))
    }
}
