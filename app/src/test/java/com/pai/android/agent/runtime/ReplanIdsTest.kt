package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplanIdsTest {

    @Test
    fun `already prefixed ids are not prefixed twice`() {
        assertEquals("r1_1", ReplanIds.ensurePrefixed("r1_1", 1))
        assertEquals("r2_file", ReplanIds.ensurePrefixed("r2_file", 2))
    }

    @Test
    fun `plain ids get the replan prefix`() {
        assertEquals("r1_s1", ReplanIds.ensurePrefixed("s1", 1))
    }
}
