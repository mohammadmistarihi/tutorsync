package com.example.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for TutorRepository helpers that do not need the database.
 *
 * Run: open this file in Android Studio and click the green arrow next to
 * "class TutorRepositoryTest". Every test should show a green tick.
 */
class TutorRepositoryTest {

    private val allowedChars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    @Test
    fun fix6a_inviteCode_isPrefixPlus10AllowedCharacters() {
        repeat(1000) {
            val code = TutorRepository.generateInviteCode("STU")
            assertEquals(13, code.length)
            assertTrue(code.startsWith("STU"))
            assertTrue(code.drop(3).all { it in allowedChars })
        }
    }

    @Test
    fun fix6a_inviteCodes_doNotRepeat() {
        val codes = (1..10_000).map { TutorRepository.generateInviteCode("SUP") }
        assertEquals(codes.size, codes.toSet().size)
    }

    @Test
    fun fix6a_inviteCodes_useEveryAllowedCharacter() {
        val seen = (1..2000).flatMap { TutorRepository.generateInviteCode("STU").drop(3).toList() }.toSet()
        assertEquals(allowedChars.toSet(), seen)
    }
}
