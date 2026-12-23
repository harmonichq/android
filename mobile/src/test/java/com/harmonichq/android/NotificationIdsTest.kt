package com.harmonichq.android

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Two notifications with one number replace each other, so each number in the app's source is there once. */
class NotificationIdsTest {
    @Test
    fun `no two notifications have the same number`() {
        val number = Regex("""(?:const val (?:\w*NOTIFICATION\w*|ID)\s*=\s*|(?:\.notify|startForeground)\(\s*)(\d+)""")
        val each = File("src/main/java").walk().filter { it.extension == "kt" || it.extension == "java" }
            .flatMap { file -> file.readLines().mapNotNull { number.find(it) }.map { it.groupValues[1].toInt() to "${file.name}: ${it.value}" } }.toList()
        assertTrue("it reads the source: $each", each.any { "HistoryNotice" in it.second } && each.any { "OvernightCorrectionRound" in it.second })
        assertEquals(emptyMap<Int, List<String>>(), each.groupBy({ it.first }, { it.second }).filterValues { it.size > 1 })
    }
}
