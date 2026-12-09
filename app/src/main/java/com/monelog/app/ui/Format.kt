package com.monelog.app.ui

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs

object Money {
    private val symbols = mapOf(
        "USD" to "$", "GBP" to "£", "EUR" to "€", "THB" to "฿", "JPY" to "¥",
        "INR" to "₹", "KRW" to "₩", "VND" to "₫", "ILS" to "₪", "PHP" to "₱",
    )
    private val fmt = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))

    fun symbol(code: String) = symbols[code.uppercase()] ?: "$code "

    /** "-€37.80" / "+$11.31"; sign only when [signed]. */
    private val fmt4 = DecimalFormat("#,##0.0000", DecimalFormatSymbols(Locale.US))

    fun format(amount: Double, code: String, signed: Boolean = false, negative: Boolean = amount < 0, decimals: Int = 2): String {
        val sign = when {
            !signed -> if (amount < 0) "-" else ""
            negative -> "-"
            else -> "+"
        }
        return sign + symbol(code) + (if (decimals == 4) fmt4 else fmt).format(abs(amount))
    }

    /** Short form for tight spots: $17.3k, £950, €1.2M (no sign). */
    fun compact(amount: Double, code: String): String {
        val a = abs(amount)
        val body = when {
            a >= 1_000_000 -> DecimalFormat("0.#", DecimalFormatSymbols(Locale.US)).format(a / 1_000_000) + "M"
            a >= 10_000 -> DecimalFormat("0.#", DecimalFormatSymbols(Locale.US)).format(a / 1_000) + "k"
            else -> DecimalFormat("#,##0", DecimalFormatSymbols(Locale.US)).format(a)
        }
        return symbol(code) + body
    }

    val common = listOf("USD", "EUR", "GBP", "JPY", "AED", "AUD", "CAD", "CHF", "CNY", "CZK", "DKK", "HKD", "HUF", "IDR", "INR", "KRW", "MYR", "NOK", "NZD", "PLN", "SEK", "SGD", "THB", "VND")
}

/** Evaluates the amount field's little calculator: 120+35, 1000*0.07, 300-10%. */
object Calc {
    fun eval(input: String): Double? {
        val s = input.replace(" ", "").replace(",", "").replace('×', '*').replace('÷', '/').replace('−', '-')
        if (s.isEmpty()) return null
        return runCatching { Parser(s).parse() }.getOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }
    }

    private class Parser(val s: String) {
        var i = 0
        fun parse(): Double { val v = expr(); require(i == s.length); return v }
        fun expr(): Double {
            var v = term()
            while (i < s.length && (s[i] == '+' || s[i] == '-')) {
                val op = s[i++]
                val t = term()
                val pct = i < s.length && s[i] == '%'
                if (pct) i++
                val rhs = if (pct) v * t / 100 else t
                v = if (op == '+') v + rhs else v - rhs
            }
            return v
        }
        fun term(): Double {
            var v = factor()
            while (i < s.length && (s[i] == '*' || s[i] == '/')) {
                val op = s[i++]
                var f = factor()
                if (i < s.length && s[i] == '%') { i++; f /= 100 }
                v = if (op == '*') v * f else v / f
            }
            return v
        }
        fun factor(): Double {
            if (i < s.length && s[i] == '-') { i++; return -factor() }
            if (i < s.length && s[i] == '(') { i++; val v = expr(); require(s[i++] == ')'); return v }
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(start, i).toDouble()
        }
    }
}
