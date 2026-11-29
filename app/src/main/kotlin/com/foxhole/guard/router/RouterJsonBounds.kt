package com.foxhole.guard.router

internal fun requireBoundedRouterJson(bytes: ByteArray, maxDepth: Int = 32, maxNodes: Int = 16384) {
    require(maxDepth in 1..32 && maxNodes > 0)
    val nesting = ByteArray(maxDepth)
    var depth = 0
    var nodes = 0
    var stringState = JsonStringState.OUTSIDE
    for (value in bytes) {
        val char = value.toInt().toChar()
        if (stringState != JsonStringState.OUTSIDE) {
            stringState = stringState.advance(char)
            continue
        }
        when (char) {
            '"' -> {
                stringState = JsonStringState.QUOTED
                nodes++
            }
            '{', '[' -> {
                require(depth < maxDepth)
                nesting[depth++] = value
                nodes++
            }
            '}', ']' -> {
                require(depth > 0 && nesting[depth - 1].toInt().toChar() == openingDelimiter(char))
                depth--
            }
            ',', ':' -> nodes++
        }
        require(nodes <= maxNodes)
    }
    require(depth == 0 && stringState == JsonStringState.OUTSIDE)
}

private fun openingDelimiter(closing: Char): Char = if (closing == '}') '{' else '['

private enum class JsonStringState {
    OUTSIDE, QUOTED, ESCAPED;

    fun advance(char: Char): JsonStringState = when {
        this == ESCAPED -> QUOTED
        char == '\\' -> ESCAPED
        char == '"' -> OUTSIDE
        else -> QUOTED
    }
}
