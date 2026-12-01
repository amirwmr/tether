package app.tether.client.model

import app.tether.core.Sms

internal fun Sms.verificationCode(): String? = if (incoming) VerificationCode.extract(body) else null

/** The same code shapes and Persian/English cues as TetherCore's OTPExtractor. */
internal object VerificationCode {
    private val keywords = Regex(
        """(?<![\p{L}\p{N}])(?:security code|one[- ]time|verification|passcode|password|code|otp|pin|کلمه عبور|گذرواژه|کدتان|رمزتان|کد|رمز|ت[اأ]یید|پویا|یک[ ‌]?بار)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
    private val nonCodeLabels = Regex(
        """(?<!\p{L})(?:amount|balance|card|account|date|time|seconds?|minutes?|phone|tel|مبلغ|برداشت|واریز|مانده|موجودی|کارت|حساب|تاریخ|ساعت|زمان|تلفن)(?!\p{L})""",
        RegexOption.IGNORE_CASE
    )
    private val units = Regex(
        """^\s*(?:(?:rial|toman|irr|usd|seconds?|minutes?|sec|min|ریال|تومان|ثانیه|دقیقه)(?!\p{L})|[\$€])""",
        RegexOption.IGNORE_CASE
    )
    // Neither piece of a longer number nor part of a card mask, date, time or amount.
    private val candidate = Regex(
        """(?<![\p{Nd}+*/.,،٫٬\$€])(?<!\p{Nd}[-: \t\u00a0])(?:[0-9]{3}[- \t\u00a0][0-9]{3}|[0-9]{4,8})(?![\p{Nd}*/٫٬])(?![:.,،]\p{Nd})(?![- \t\u00a0]\p{Nd})"""
    )

    fun extract(body: String): String? {
        val text = NumberShape.asciiDigits(body)
        val cues = keywords.findAll(text).map { it.range }.toList()
        if (cues.isEmpty()) return null

        var bestCode: String? = null
        var bestScore = 0
        for (match in candidate.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            val afterCue = cues.map { start - it.last - 1 }.filter { it in 0..30 }.minOrNull()
            val beforeCue = cues.any { it.first - end in 0..30 }
            if (afterCue == null && !beforeCue) continue

            // In banking texts each line is typically a different field.
            val before = text.substring((start - 14).coerceAtLeast(0), start).substringAfterLast('\n')
            val after = text.substring(end, (end + 14).coerceAtMost(text.length)).substringBefore('\n')
            if ((afterCue == null || afterCue > 4) && nonCodeLabels.containsMatchIn(before)) continue
            if (units.containsMatchIn(after)) continue

            val code = match.value.filter { it in '0'..'9' }
            var score = if (code.length in 5..6) 3 else 1
            if (afterCue != null) score += if (afterCue <= 3) 6 else 4
            if (beforeCue) score += 2
            if (score > bestScore) {
                bestCode = code
                bestScore = score
            }
        }
        return bestCode
    }
}
