package com.pai.android.agent.skills.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeRequestResolverTest {

    @Test
    fun `parses typed commands from model JSON`() {
        assertEquals(
            HomeRequestResolver.Command.SCAN,
            HomeRequestResolver.parse("""{"command":"home_scan"}""")
        )
        assertEquals(
            HomeRequestResolver.Command.STATUS,
            HomeRequestResolver.parse("```json\n{\"command\": \"status\"}\n```")
        )
        assertEquals(
            HomeRequestResolver.Command.CONTROL,
            HomeRequestResolver.parse("""{"command":"home_control"}""")
        )
    }

    @Test
    fun `unknown or malformed output is rejected`() {
        assertNull(HomeRequestResolver.parse("no json here"))
        assertNull(HomeRequestResolver.parse("""{"command":"something_else"}"""))
    }
}
