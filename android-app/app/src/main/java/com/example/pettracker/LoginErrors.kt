package com.example.pettracker

/**
 * Login page: turns Firebase's error codes into short messages an owner understands,
 * instead of raw text like "An internal error has occurred. [ connection closed ]".
 * Plain Kotlin (no Android), so it is unit tested.
 */
object LoginErrors {

    const val NO_INTERNET = "No internet connection. Check your Wi-Fi or data and try again."
    const val WRONG_LOGIN = "Wrong email or password."
    const val TOO_MANY = "Too many tries. Wait a few minutes, or reset your password."
    const val DISABLED = "This account has been turned off."
    const val OTHER = "Couldn't log in. Please try again."

    /**
     * code: FirebaseAuthException.errorCode (like "ERROR_INVALID_CREDENTIAL"), or null.
     * message: the exception's own text, used only to spot network problems.
     * network: true when the exception is a FirebaseNetworkException.
     */
    @JvmStatic
    fun message(code: String?, message: String?, network: Boolean): String {
        val text = message?.lowercase() ?: ""
        if (network || "network" in text || "connection" in text || "timeout" in text || "unreachable" in text) {
            return NO_INTERNET
        }
        return when (code) {
            "ERROR_INVALID_CREDENTIAL", "ERROR_WRONG_PASSWORD", "ERROR_USER_NOT_FOUND",
            "ERROR_INVALID_EMAIL", "ERROR_INVALID_LOGIN_CREDENTIALS" -> WRONG_LOGIN
            "ERROR_TOO_MANY_REQUESTS" -> TOO_MANY
            "ERROR_USER_DISABLED" -> DISABLED
            else -> if ("too many" in text) TOO_MANY else OTHER
        }
    }

    /** After "Forgot password?": Firebase does not say whether the account exists, so neither do we. */
    @JvmStatic
    fun resetSent(email: String): String =
        "If an account exists for $email, we sent it a link to reset the password. Check your inbox and spam."
}
