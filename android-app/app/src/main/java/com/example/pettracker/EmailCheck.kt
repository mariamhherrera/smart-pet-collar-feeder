package com.example.pettracker

/**
 * Sign up: checks the email before an account is made with it.
 * Android's Patterns.EMAIL_ADDRESS let through addresses like "name@gmail.con", "name@gmial.com",
 * "name@x.c" or "name..x@gmail.com", and Firebase made an account with them.
 *  - The form: one @, a normal name part, and a domain like "gmail.com" (letters-only ending, 2+).
 *  - Common typos of big email domains: "Did you mean name@gmail.com?"
 * Kept apart from Android so it can be unit tested.
 */
object EmailCheck {

    /** The big email domains, to catch typos like gmial.com or gmail.con. */
    private val common = listOf(
        "gmail.com", "hotmail.com", "outlook.com", "yahoo.com", "icloud.com", "live.com",
        "hotmail.ca", "outlook.ca", "yahoo.ca", "live.ca", "live.concordia.ca", "mail.concordia.ca"
    )

    /** Real domains that look like typos of the ones above, so they are never "corrected". */
    private val real = setOf(
        "ymail.com", "mail.com", "gmx.com", "aol.com", "me.com", "mac.com", "msn.com", "email.com",
        "outlook.fr", "hotmail.fr", "yahoo.fr", "videotron.ca", "concordia.ca", "proton.me", "protonmail.com"
    )

    private val namePart = Regex("""[A-Za-z0-9._%+\-]{1,64}""")
    private val domainLabel = Regex("""[a-z0-9]([a-z0-9\-]{0,61}[a-z0-9])?""")
    private val ending = Regex("""[a-z]{2,24}""")

    /** What is wrong with the email, to show under the box, or null when it looks right. */
    @JvmStatic
    fun problem(input: String?): String? {
        val email = input?.trim() ?: ""
        if (email.isEmpty()) return "Enter your email"
        if (email.contains(' ')) return "An email can't have spaces"
        if (email.count { it == '@' } != 1) return "An email has one @, like name@gmail.com"

        val name = email.substringBefore('@')
        val domain = email.substringAfter('@').lowercase()
        if (name.isEmpty()) return "Add your name before the @"
        if (!namePart.matches(name) || name.startsWith('.') || name.endsWith('.') || name.contains(".."))
            return "Check the part before the @"
        if (domain.isEmpty()) return "Add the email's domain after the @, like gmail.com"

        val labels = domain.split('.')
        if (labels.size < 2) return "The part after the @ needs an ending, like gmail.com"
        if (labels.any { !domainLabel.matches(it) } || !ending.matches(labels.last()))
            return "Check the part after the @ (like gmail.com)"

        suggestion(domain)?.let { return "Did you mean $name@$it?" }
        return null
    }

    /** A big email domain this one is probably a typo of ("gmial.com" -> "gmail.com"), or null. */
    @JvmStatic
    fun suggestion(domain: String): String? {
        val d = domain.lowercase()
        if (d in common || d in real) return null
        return common.firstOrNull { distance(d, it) <= 2 }
    }

    /** How many letters to add, remove, change or swap to go from a to b. */
    private fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1])
                d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)   // two letters swapped
        }
        return d[a.length][b.length]
    }
}
