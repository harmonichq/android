package com.harmonichq.android

import com.jwoglom.pumpx2.shared.L
import java.lang.reflect.Modifier

/** Where PumpX2 logs to when this is made: the activity and the service send it to Timber for the whole process, tests after it too. */
internal class PumpX2Log {
    private val before = L::class.java.fields.filterNot { Modifier.isFinal(it.modifiers) }.associateWith { it.get(null) }

    fun restore() = before.forEach { (field, value) -> field.set(null, value) }
}
