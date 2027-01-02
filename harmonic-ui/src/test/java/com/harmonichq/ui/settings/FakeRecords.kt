package com.harmonichq.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A made-up records server: it keeps what the page asked for in [asked]. */
class FakeRecords(state: RecordsState = RecordsState()) : RecordsLink {
    override var state by mutableStateOf(state)
    val asked = mutableListOf<String>()

    override fun scan() { asked += "scan" }
    override fun sync() { asked += "sync" }
    override fun disconnect() { asked += "disconnect" }
}
