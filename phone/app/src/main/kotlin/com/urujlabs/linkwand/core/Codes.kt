package com.urujlabs.linkwand.core

import kotlin.math.abs

/**
 * Finds the code in a message like "123 456 is your sign-in code". Only where the message speaks of a code at all, and
 * never an amount, a card's last digits, a phone number or a year.
 */
object Codes {
    /** Words for a code, as messages in many languages say it. Short ones have to stand by themselves. */
    private val WHOLE =
        setOf(
            "code",
            "codes",
            "otp",
            "pin",
            "tan",
            "2fa",
            "passcode",
            "password",
            "kode",
            "kod",
            "koda",
            "codice",
            "codigo",
            "código",
            "sandi",
            "mã",
            "hasło",
            "ओटीपी",
            "कोड",
            "কোড",
            "ওটিপি",
            "கோடு",
            "కోడ్",
            "কোডটি",
            "رمز",
            "كود",
            "کد",
            "קוד",
        )
    private val PART =
        listOf(
            "one-time",
            "one time",
            "onetime",
            "verification",
            "passwort",
            "sicherheitscode",
            "bestätigungscode",
            "verificación",
            "verificação",
            "vérification",
            "подтверж",
            "код",
            "κωδικ",
            "验证码",
            "驗證碼",
            "校验码",
            "動態密碼",
            "認証",
            "確認コード",
            "コード",
            "인증",
            "รหัส",
            "mot de passe",
        )
    private val DIGITS =
        Regex(
            "(?<![\\p{L}\\p{N}.,/:*#+@_-])(?:[A-Z]{1,2}-)?" +
                "(\\d{4,8}|\\d{3}[ -]\\d{3}|\\d{4}[ -]\\d{4}|\\d{2}[ -]\\d{2}[ -]\\d{2})" +
                "(?![\\p{Alpha}\\p{N}*@_/-]|[.,:]\\d)"
        )
    private val MIXED =
        Regex(
            "(?<![\\p{L}\\p{N}*/_.@-])(?=[A-Z0-9]*\\d[A-Z0-9]*\\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{5,8}" +
                "(?![\\p{L}\\p{N}*/_@-])"
        )
    private val MONEY = Regex("(?:rs\\.?|inr|usd|eur|gbp|aed|sgd|aud|cad|mrp|[₹$€£¥₩])\\s*$", RegexOption.IGNORE_CASE)
    private val AFTER =
        Regex(
            "^\\s*(?:rs\\b|inr|usd|eur|gbp|aed|[₹€£¥%]|" +
                "(?:minutes?|mins?|hours?|days?|points?|coins?|people|km|kg|gb|mb)\\b)",
            RegexOption.IGNORE_CASE,
        )
    private val TAIL =
        Regex(
            "(?:ending(?: in| with)?|a/c|acct?\\.?|account|card|last (?:four|4)(?: digits)?|x{2,}|" +
                "no\\.?|number|order|ref(?:erence)?\\.?|call|sms|helpline)[ :#.-]*$",
            RegexOption.IGNORE_CASE,
        )

    fun find(text: String): String? {
        val t = text.take(1200)
        val low = t.lowercase()
        val at = ArrayList<IntRange>()
        for (m in Regex("[\\p{L}\\p{M}\\p{N}]+").findAll(low)) if (m.value in WHOLE) at += m.range
        for (w in PART) {
            var i = low.indexOf(w)
            while (i >= 0) {
                at += i until i + w.length
                i = low.indexOf(w, i + w.length)
            }
        }
        if (at.isEmpty()) return null
        val all =
            DIGITS.findAll(t).map { it.groups[1]!! }.map { it.range to it.value.filter(Char::isDigit) } +
                MIXED.findAll(t).filter { Regex("[A-Z]{4,}").find(it.value) == null }.map { it.range to it.value }
        return all.filter { (r, v) ->
                val before = t.substring(maxOf(0, r.first - 26), r.first)
                val after = t.substring(r.last + 1, minOf(t.length, r.last + 14))
                !MONEY.containsMatchIn(before) &&
                    !AFTER.containsMatchIn(after) &&
                    !TAIL.containsMatchIn(before) &&
                    !(v.length == 4 &&
                        v.all(Char::isDigit) &&
                        v.toInt() in 1990..2099 &&
                        Regex(
                                "(?:\\bin|\\bof|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)" +
                                    "[a-z]*[ ,.]*(?:\\d{1,2},? )?$",
                                RegexOption.IGNORE_CASE,
                            )
                            .containsMatchIn(before))
            }
            .map { (r, v) ->
                // The nearest one, and rather after the word than before it. Far away it belongs to something else.
                val d = at.minOf { w ->
                    if (r.first > w.last) r.first - w.last else if (r.last < w.first) (w.first - r.last) * 5 / 4 else 0
                }
                Triple(d, abs(v.length - 6), v)
            }
            .filter { it.first <= 90 }
            .minWithOrNull(compareBy({ it.first / 12 }, { it.second }, { it.first }))
            ?.third
    }
}
