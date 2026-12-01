package com.pai.android.data.graph

import com.pai.android.data.model.GraphEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlatFactGraphMapperTest {

    @Test
    fun wifeNameAndAddressShareEntity() {
        val name = requireNotNull(FlatFactGraphMapper.parse("wife_name"))
        val address = requireNotNull(FlatFactGraphMapper.parse("wife_address"))
        assertEquals(MemoryRelationTypes.SPOUSE, name.relationType)
        assertEquals(MemoryAttributeKeys.NAME, name.attributeKey)
        assertEquals(MemoryRelationTypes.SPOUSE, address.relationType)
        assertEquals(MemoryAttributeKeys.ADDRESS, address.attributeKey)
        assertEquals(GraphEntity.GENDER_FEMALE, name.gender)
        assertTrue(name.aliases.contains("жена"))
    }

    @Test
    fun camelCaseKeysAreNormalized() {
        val name = requireNotNull(FlatFactGraphMapper.parse("wifeName"))
        assertEquals(MemoryRelationTypes.SPOUSE, name.relationType)
        assertEquals(MemoryAttributeKeys.NAME, name.attributeKey)
    }

    @Test
    fun inLawKeysUseDirectRelations() {
        val mother = requireNotNull(FlatFactGraphMapper.parse("mother_in_law_name"))
        assertEquals(MemoryRelationTypes.MOTHER_IN_LAW, mother.relationType)
        assertEquals(MemoryAttributeKeys.NAME, mother.attributeKey)

        val stepDaughter = requireNotNull(FlatFactGraphMapper.parse("stepdaughter_name"))
        assertEquals(MemoryRelationTypes.STEPCHILD, stepDaughter.relationType)
    }

    @Test
    fun selfFactsBecomeSelfAttributes() {
        val name = requireNotNull(FlatFactGraphMapper.parse("user_name"))
        assertTrue(name.selfAttribute)
        assertEquals(MemoryAttributeKeys.NAME, name.attributeKey)

        val surname = FlatFactGraphMapper.parse("surname")
        assertNull(surname)
    }

    @Test
    fun systemKeysAreIgnored() {
        assertNull(FlatFactGraphMapper.parse("scheduler_tasks"))
        assertNull(FlatFactGraphMapper.parse("smart_home_network"))
    }
}
