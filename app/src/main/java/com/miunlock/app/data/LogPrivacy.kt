package com.miunlock.app.data

/**
 * Ховає в журналі те, що вказує на людину або відкриває її акаунт.
 *
 * Останні цифри лишаються: за ними видно, чи той самий це акаунт.
 */
internal object LogPrivacy {
    private const val TAIL = 3

    private val accountId = Regex("""((?:user_?id|uid|сесія)["»]?\s*[=:]?\s*["«]?)(\d{5,})""", RegexOption.IGNORE_CASE)

    /** Від восьми символів: коротші числа — це довжини, які журнал пише навмисно. */
    private val secret = Regex(
        """((?:cUserId|passToken|serviceToken|ssecurity|psecurity)"?\s*[=:]\s*"?)([^\s",;&]{8,})""",
        RegexOption.IGNORE_CASE,
    )

    fun tail(value: String): String = when {
        value.isBlank() -> "немає"
        value.length <= TAIL * 2 -> "…"
        else -> "…${value.takeLast(TAIL)}"
    }

    fun clean(text: String): String = text
        .replace(secret) { "${it.groupValues[1]}…" }
        .replace(accountId) { it.groupValues[1] + tail(it.groupValues[2]) }
}
