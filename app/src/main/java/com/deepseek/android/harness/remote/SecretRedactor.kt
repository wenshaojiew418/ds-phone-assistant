package com.deepseek.android.harness.remote

/**
 * Redacts relay tokens from URLs, headers and error messages.
 * WS /events uses ?token= because OkHttp forbids Authorization on WebSocket upgrade;
 * no relay log or logcat message may ever contain the full URL or raw token.
 */
object SecretRedactor {
    private const val MASK = "***"
    private val QUERY_TOKEN = Regex("([?&]token=)[^&\\s\"']*", RegexOption.IGNORE_CASE)
    private val BEARER = Regex("(Bearer\\s+)[^\\s\"']*", RegexOption.IGNORE_CASE)

    fun redact(text: String, vararg secrets: String): String {
        var out = QUERY_TOKEN.replace(text, "$1$MASK")
        out = BEARER.replace(out, "$1$MASK")
        for (secret in secrets) {
            if (secret.length >= 4) out = out.replace(secret, MASK)
        }
        return out
    }

    fun redactUrl(url: String): String = redact(url)
}
