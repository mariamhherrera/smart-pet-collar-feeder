package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmailCheckTest {

    @Test
    fun goodEmails() {
        assertNull(EmailCheck.problem("isabel.alhaddad@gmail.com"))
        assertNull(EmailCheck.problem("  pet.owner+feeder@hotmail.ca  "))
        assertNull(EmailCheck.problem("i_alhad@live.concordia.ca"))
        assertNull(EmailCheck.problem("Someone@Outlook.com"))
        assertNull(EmailCheck.problem("a@ymail.com"))          // real, not a typo of gmail
        assertNull(EmailCheck.problem("team9@company.io"))
    }

    @Test
    fun wrongForms() {
        assertEquals("Enter your email", EmailCheck.problem("   "))
        assertEquals("An email has one @, like name@gmail.com", EmailCheck.problem("isabel.gmail.com"))
        assertEquals("An email has one @, like name@gmail.com", EmailCheck.problem("a@b@gmail.com"))
        assertEquals("Add your name before the @", EmailCheck.problem("@gmail.com"))
        assertEquals("Add the email's domain after the @, like gmail.com", EmailCheck.problem("isabel@"))
        assertEquals("The part after the @ needs an ending, like gmail.com", EmailCheck.problem("isabel@gmail"))
        assertEquals("Check the part after the @ (like gmail.com)", EmailCheck.problem("isabel@gmail.c"))
        assertEquals("Check the part after the @ (like gmail.com)", EmailCheck.problem("isabel@gmail..com"))
        assertEquals("Check the part after the @ (like gmail.com)", EmailCheck.problem("isabel@gmail.c0m"))
        assertEquals("Check the part before the @", EmailCheck.problem("isa..bel@gmail.com"))
        assertEquals("Check the part before the @", EmailCheck.problem(".isabel@gmail.com"))
        assertEquals("An email can't have spaces", EmailCheck.problem("isa bel@gmail.com"))
    }

    @Test
    fun typosOfBigDomains() {
        assertEquals("Did you mean isabel@gmail.com?", EmailCheck.problem("isabel@gmial.com"))
        assertEquals("Did you mean isabel@gmail.com?", EmailCheck.problem("isabel@gmail.con"))
        assertEquals("Did you mean isabel@gmail.com?", EmailCheck.problem("isabel@gmail.co"))
        assertEquals("Did you mean isabel@hotmail.com?", EmailCheck.problem("isabel@hotmial.com"))
        assertEquals("Did you mean isabel@outlook.com?", EmailCheck.problem("isabel@outlok.com"))
        assertEquals("Did you mean isabel@yahoo.com?", EmailCheck.problem("isabel@yaho.com"))
    }
}
