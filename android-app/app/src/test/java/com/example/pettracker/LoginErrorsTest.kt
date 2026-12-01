package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginErrorsTest {

    @Test
    fun wrongEmailOrPassword() {
        assertEquals(LoginErrors.WRONG_LOGIN, LoginErrors.message("ERROR_INVALID_CREDENTIAL", "The supplied auth credential is incorrect", false))
        assertEquals(LoginErrors.WRONG_LOGIN, LoginErrors.message("ERROR_WRONG_PASSWORD", null, false))
        assertEquals(LoginErrors.WRONG_LOGIN, LoginErrors.message("ERROR_USER_NOT_FOUND", null, false))
    }

    @Test
    fun noInternet() {
        // The error from the demo phone: "An internal error has occurred. [ connection closed ]"
        assertEquals(LoginErrors.NO_INTERNET, LoginErrors.message(null, "An internal error has occurred. [ connection closed ]", false))
        assertEquals(LoginErrors.NO_INTERNET, LoginErrors.message(null, "A network error (such as timeout, interrupted connection or unreachable host) has occurred.", true))
        assertEquals(LoginErrors.NO_INTERNET, LoginErrors.message(null, null, true))
    }

    @Test
    fun otherCases() {
        assertEquals(LoginErrors.TOO_MANY, LoginErrors.message("ERROR_TOO_MANY_REQUESTS", null, false))
        assertEquals(LoginErrors.DISABLED, LoginErrors.message("ERROR_USER_DISABLED", null, false))
        assertEquals(LoginErrors.OTHER, LoginErrors.message("ERROR_SOMETHING_NEW", "Something odd", false))
        assertEquals(LoginErrors.OTHER, LoginErrors.message(null, null, false))
    }

    @Test
    fun resetMessageNamesTheEmail() {
        assertTrue(LoginErrors.resetSent("demo@pettracker.com").contains("demo@pettracker.com"))
    }
}
