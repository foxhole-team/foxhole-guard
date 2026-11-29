package com.foxhole.guard

private val snippetToken = Regex("""\"(?:\\.|[^\"\\])*\"|[A-Za-z_][A-Za-z_0-9]*|\d+|\?\.|::|->|!=|==|\S""")

/** Match a short source contract across line wraps while retaining identifiers, punctuation and string contents. */
internal fun kotlinSnippet(source: String): Regex {
    val tokens = snippetToken.findAll(source).map { it.value }
    val pattern = tokens.joinToString("""\s*""") { token ->
        val literal = Regex.escape(token)
        if (token.first().isLetterOrDigit() || token.first() == '_') """\b$literal\b""" else literal
    }
    return Regex(pattern)
}
