package com.harmonichq.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class EncodingTest {
    private val entries = TABLES.single { it.name == "carb_entries" }

    @Test fun aRowComesBackAsItWas() {
        val row = listOf(12L, "2026-05-25 08:00:00", 30.0, "exact", "phone", "two \"rolls\"\nand jam, 日本", "2026-05-25 08:00:01")
        assertEquals(row, row(entries, line(row)))
        assertEquals(listOf(12L, null, 1.0E-5, null, null, null, null), row(entries, line(listOf(12L, null, 1.0E-5, null, null, null, null))))
    }

    @Test fun whatIsNoRowIsRefused() {
        for (line in listOf("[1]", "{}", "", "[1,2,3,4,5,6,[7]]", "[1,2,3,4,5,6,true]")) assertThrows(line, RuntimeException::class.java) { row(entries, line) }
    }

    /** His key and his records go to the address, so it is never one without encryption. */
    @Test fun theAddressIsHttpsAlone() {
        assertEquals("https://records.example.com", RecordsServer.address(" records.example.com/ "))
        assertEquals("https://records.example.com:8443/his", RecordsServer.address("https://records.example.com:8443/his/"))
        for (typed in listOf("http://records.example.com", "", "https://", "https://him:secret@records.example.com", "https://records.example.com?key=1", "ftp://records.example.com", "two words")) {
            assertNull(typed, RecordsServer.address(typed))
        }
    }
}
