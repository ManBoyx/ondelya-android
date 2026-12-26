package com.metrolist.android.ui.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InterfaceStoreTest {
    private val page = "<html><head><meta name=\"ondelya-ui\" content=\"25\"></head></html>\n"

    @Test
    fun onlyANewerPageReplacesTheBundledOne() {
        assertEquals(25, newestPage(listOf("24.html", "25.html", "26.part"), 23))
        assertNull(newestPage(listOf("21.html"), 23))
        assertNull(newestPage(listOf("23.html"), 23))
        assertNull(newestPage(emptyList(), 23))
    }

    @Test
    fun aPageMustBeCompleteAndCarryItsNumber() {
        assertTrue(isInterface(page, 25))
        assertFalse(isInterface(page, 26))
        assertFalse(isInterface(page.dropLast(9), 25))
        assertFalse(isInterface("<html></html>", 25))
    }
}
