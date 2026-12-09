package com.phoneagent.agent

/**
 * Safety rules applied to every automated action.
 *  - PAYMENT actions always require confirmation, even with auto-send on.
 *  - DESTRUCTIVE and SEND actions require confirmation unless auto-send is on.
 *  - Denylisted packages (banking, payments, wallets by default) can never be automated.
 */
object Safety {

    enum class Kind { NONE, PAYMENT, DESTRUCTIVE, SEND }

    private val payment = Regex(
        "\\b(pay|payment|purchase|buy|checkout|place order|order now|subscribe|donate|transfer|withdraw|add money|send money|book now|confirm payment)\\b",
        RegexOption.IGNORE_CASE
    )
    private val destructive = Regex(
        "\\b(delete|remove|uninstall|erase|reset|format|factory reset|clear all|sign out|log out|logout|deactivate)\\b",
        RegexOption.IGNORE_CASE
    )
    private val send = Regex(
        "\\b(send|submit|publish|post|confirm|reply)\\b",
        RegexOption.IGNORE_CASE
    )

    fun kind(label: String): Kind = when {
        label.isBlank() -> Kind.NONE
        payment.containsMatchIn(label) -> Kind.PAYMENT
        destructive.containsMatchIn(label) -> Kind.DESTRUCTIVE
        send.containsMatchIn(label) -> Kind.SEND
        else -> Kind.NONE
    }

    /** Patterns are case-insensitive substrings of the package name, e.g. "bank" matches "com.chase.bank". */
    fun isDenied(pkg: String?, patterns: List<String>): Boolean {
        if (pkg.isNullOrBlank()) return false
        val p = pkg.lowercase()
        return patterns.any { it.isNotBlank() && p.contains(it.lowercase()) }
    }
}
