package com.harmonichq.analysis.python

/**
 * `json.dumps(value, sort_keys=True)`, the text the engine's fingerprints are taken of: with [compact],
 * `separators=(",", ":")`. A Double is written as Python writes a float, so 10.0 is not 10: hand over an Int or a
 * Long where the engine has a whole number.
 *
 * [value] is a Map with text keys, a List, a String, a Double, an Int, a Long, a Boolean or null, at any depth.
 */
fun json(value: Any?, compact: Boolean): String = StringBuilder().also { write(it, value, if (compact) "," else ", ", if (compact) ":" else ": ") }.toString()

private fun write(out: StringBuilder, value: Any?, comma: String, colon: String) {
    when (value) {
        null -> out.append("null")
        is Boolean, is Int, is Long -> out.append(value)
        is Double -> {
            require(value.isFinite()) { "no fingerprint holds such a number" }
            out.append(repr(value))
        }
        is String -> text(out, value)
        is List<*> -> {
            out.append('[')
            value.forEachIndexed { i, each ->
                if (i > 0) out.append(comma)
                write(out, each, comma, colon)
            }
            out.append(']')
        }
        is Map<*, *> -> {
            out.append('{')
            value.entries.sortedBy { it.key as String }.forEachIndexed { i, (key, each) ->
                if (i > 0) out.append(comma)
                text(out, key as String)
                out.append(colon)
                write(out, each, comma, colon)
            }
            out.append('}')
        }
        else -> throw IllegalArgumentException("Python's JSON has no ${value.javaClass.simpleName}")
    }
}

private fun text(out: StringBuilder, value: String) {
    out.append('"')
    for (c in value) when (c) {
        '"' -> out.append("\\\"")
        '\\' -> out.append("\\\\")
        '\n' -> out.append("\\n")
        '\r' -> out.append("\\r")
        '\t' -> out.append("\\t")
        '\b' -> out.append("\\b")
        '\u000c' -> out.append("\\f")
        in ' '..'~' -> out.append(c)
        else -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
    }
    out.append('"')
}
