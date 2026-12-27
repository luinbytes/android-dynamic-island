// Adapted from OtpExtractor.kt in Essentials, https://github.com/sameerasw/essentials
//
// Copyright (c) 2025 Sameera Sandakelum
//
// Permission is hereby granted, free of charge, to any person obtaining a copy
// of this software and associated documentation files (the "Software"), to deal
// in the Software without restriction, including without limitation the rights
// to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
// copies of the Software, and to permit persons to whom the Software is
// furnished to do so, subject to the following conditions:
//
// The above copyright notice and this permission notice shall be included in all
// copies or substantial portions of the Software.
//
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
// IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
// FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
// AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
// LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
// OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
// SOFTWARE.

package dev.luinbytes.dynamicisland.sources.notification

/**
 * A one time code as it is copied: letters and digits only, no spaces or dashes. It is as
 * private as the notification it came from and is never logged.
 */
@JvmInline
value class OtpCode(val value: String) {
    /** How the code is shown, in groups that are easy to read off: "123 456", "1234 5678". */
    val shown: String
        get() = when (value.length) {
            6 -> "${value.take(3)} ${value.drop(3)}"
            8 -> "${value.take(4)} ${value.drop(4)}"
            else -> value
        }
}

/**
 * Finds a sign in or verification code in a notification's words. A code counts only near a
 * word that says it is one ("code", "OTP", "PIN", "verification" and their Spanish, Portuguese,
 * German, French and Italian cousins), and never when it reads as money, an order or card
 * number, a phone number, a discount code, a time, a decimal, a percentage or a year.
 */
object OtpExtractor {
    private val KEYWORD = Regex(
        "\\b(otp|code|codes|passcode|pin|2fa|mfa|verification|verify|one[- ]time|" +
            "c[oó]digo|clave|verificaci[oó]n|contrase[nñ]a|senha|verifica[cç][aã]o|" +
            "bestätigungscode|sicherheitscode|vérification|codice|token|nip)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val CANDIDATES = listOf(
        Regex("\\b[A-Z]{1,3}-(\\d{4,8})\\b"),
        Regex("(?<![\\d-])(\\d{3,4}[ -]\\d{3,4})(?![\\d-])"),
        Regex("\\b(\\d{4,8})\\b"),
        Regex("\\b((?=[A-Z0-9]*\\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{4,8})\\b"),
    )

    /** A text message's last line in the web's format for one time codes, "@example.com #123456", which names the code outright. */
    private val DOMAIN_BOUND =
        Regex("@[\\w.-]+\\.[a-z]{2,}\\s+#((?=[A-Za-z0-9]*\\d)[A-Za-z0-9]{4,10})\\b", RegexOption.IGNORE_CASE)

    private val CURRENCY_BEFORE = Regex(
        "([$€£¥₹#]|\\b(usd|mxn|eur|gbp|cop|ars|clp|pen|brl|rs|inr|no|nr|num)\\.?)\\s*$",
        RegexOption.IGNORE_CASE,
    )

    private val CURRENCY_AFTER = Regex(
        "^\\s*([$€£¥₹]|(usd|mxn|eur|gbp|cop|ars|clp|pen|brl|rs|inr|pesos|dollars|d[oó]lares|reais)\\b)",
        RegexOption.IGNORE_CASE,
    )

    /** A number that names an order, an account or a seat. Unless a code word labels it, see [looksLikeCode]. */
    private val NUMBER_LABEL_BEFORE = Regex(
        "\\b(order|pedido|orden|ref|reference|referencia|account|cuenta|card|tarjeta|ending( in)?|" +
            "terminaci[oó]n|terminada en|tracking|gu[ií]a|invoice|factura|ticket|flight|vuelo|seat)\\b[^\\d]{0,12}$",
        RegexOption.IGNORE_CASE,
    )

    /** A code that gets a discount, not a sign in, however it is labelled. */
    private val PROMOTION_BEFORE = Regex(
        "\\b(promo|promotional|coupon|cup[oó]n|discount|descuento|referral|gift)\\b[^\\d]{0,12}$",
        RegexOption.IGNORE_CASE,
    )

    /** Words of an offer. "Use code SAVE20 at checkout" never calls it a discount code. */
    private val OFFER = Regex(
        "\\b(off|checkout|sale|deals?|offers?|discount|coupon|voucher|promo|descuento|oferta|desconto|rabatt|remise|sconto)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** Words only a code for signing in or confirming comes with, so the code stands beside an offer too. */
    private val SIGN_IN = Regex(
        "\\b(otp|passcode|password|pin|2fa|mfa|v[eé]rif\\w*|authenti\\w*|confirm\\w*|security|log[- ]?in|sign(ing)?[- ]?in|" +
            "clave|contrase[nñ]a|senha|nip|bestätigungscode|sicherheitscode)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** A phone number written in groups: "800 555 1234", "(555) 201-4478", "+44 20 7946 0958". No part of it is a code. */
    private val PHONE_NUMBER =
        Regex("(?<!\\d)(?:\\+?\\d{1,3}[ .-])?(?:\\(\\d{2,4}\\)[ .-]?|\\d{2,4}[ .-])\\d{2,4}[ .-]\\d{3,4}(?!\\d)")

    private val KEYWORD_RIGHT_BEFORE = Regex("(${KEYWORD.pattern})\\s*(is|es|é)?\\s*:?\\s*$", RegexOption.IGNORE_CASE)

    private val NUMBER_GOES_ON = Regex("^[.,:/]\\d.*", RegexOption.DOT_MATCHES_ALL)
    private val NUMBER_CAME_BEFORE = Regex(".*\\d[.,:/]$", RegexOption.DOT_MATCHES_ALL)

    private const val MAX_KEYWORD_DISTANCE = 120

    /** How far around a code the words of an offer still speak of it. */
    private const val OFFER_REACH = 60

    /** The code in [text], the one nearest a word that says it is a code, or null when there is none. */
    fun extract(text: String): OtpCode? {
        if (text.isBlank()) return null
        DOMAIN_BOUND.find(text)?.let { return OtpCode(it.groupValues[1]) }
        val keywords = KEYWORD.findAll(text).map { it.range }.toList()
        if (keywords.isEmpty()) return null

        val seen = PHONE_NUMBER.findAll(text).mapTo(mutableSetOf()) { it.range }
        var best: Pair<String, Int>? = null
        for (pattern in CANDIDATES) {
            for (match in pattern.findAll(text)) {
                val group = match.groups[1] ?: continue
                if (seen.any { it.overlaps(group.range) }) continue
                seen += group.range
                if (!looksLikeCode(text, group.range, group.value)) continue
                val distance = keywords.minOf { distance(it, group.range) }
                if (distance > MAX_KEYWORD_DISTANCE) continue
                if (best == null || distance < best.second) best = normalize(group.value) to distance
            }
        }
        return best?.first?.let(::OtpCode)
    }

    private fun looksLikeCode(text: String, range: IntRange, value: String): Boolean {
        val before = text.substring(maxOf(0, range.first - 24), range.first)
        val after = text.substring(range.last + 1, minOf(text.length, range.last + 4))
        if (CURRENCY_BEFORE.containsMatchIn(before)) return false
        if (CURRENCY_AFTER.containsMatchIn(text.substring(range.last + 1, minOf(text.length, range.last + 12)))) return false
        if (PROMOTION_BEFORE.containsMatchIn(before)) return false
        // Only a code with letters: "Enter 482913 at checkout" is how a shop confirms a payment.
        if (value.any { it.isLetter() }) {
            val around = text.substring(maxOf(0, range.first - OFFER_REACH), minOf(text.length, range.last + 1 + OFFER_REACH))
            if (OFFER.containsMatchIn(around) && !SIGN_IN.containsMatchIn(around)) return false
        }
        // "Your account code is 482913": the code word right before it says what it is.
        if (NUMBER_LABEL_BEFORE.containsMatchIn(before) && !KEYWORD_RIGHT_BEFORE.containsMatchIn(before)) return false
        if (after.matches(NUMBER_GOES_ON)) return false
        if (after.startsWith("%")) return false
        if (before.matches(NUMBER_CAME_BEFORE)) return false
        val digits = value.filter { it.isDigit() }
        if (digits.length == value.length && digits.length == 4 && digits.toInt() in 1900..2099) {
            if (!KEYWORD_RIGHT_BEFORE.containsMatchIn(before)) return false
        }
        return true
    }

    private fun IntRange.overlaps(other: IntRange) = first <= other.last && other.first <= last

    private fun distance(a: IntRange, b: IntRange): Int = when {
        a.overlaps(b) -> 0
        a.last < b.first -> b.first - a.last
        else -> a.first - b.last
    }

    private fun normalize(value: String) = value.filterNot { it == ' ' || it == '-' }
}
