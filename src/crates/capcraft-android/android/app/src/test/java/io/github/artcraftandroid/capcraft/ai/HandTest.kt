package io.github.artcraftandroid.capcraft.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The buttons the helper presses in Gemini: guessed by their whole name, or known again as shown. */
class HandTest {
    private fun spot(label: String, top: Int, id: String = "", left: Int = 0) = Spot(id, label, "android.view.View", left, top, left + 100, top + 100)

    @Test fun onlyAWholeNameIsGuessed() {
        val send = spot("Envoyer", 900)
        assertEquals(send, guessSend(listOf(spot("Envoyer des commentaires", 0), send, spot("Partager", 950))))
        assertNull(guessSend(listOf(spot("Supprimer", 0), spot("Envoyer à un ami", 10))))
        assertEquals("Télécharger l’image", guessSave(listOf(spot("Télécharger l’image", 5), spot("Télécharger l'application", 900)))?.label)
    }

    @Test fun aButtonShownIsKnownAgainAndTheLastOneIsMeant() {
        val shown = spot("Download", 300, "g:id/action", 500)
        val sign = Sign.of(shown, 1000, 2000)
        assertEquals(listOf(sign), signsOf(signsToJson(listOf(sign))))
        val lower = shown.copy(top = 1200, bottom = 1300)
        assertEquals(lower, find(sign, listOf(shown, lower, spot("Share", 1500, "g:id/action")), 1000, 2000))
        assertNull(find(sign, listOf(spot("Share", 300, "g:id/action", 500), spot("Download", 300)), 1000, 2000))
        assertEquals(emptyList<Sign>(), signsOf(null))
    }

    @Test fun oneWithNoNameIsTakenOnlyWhereItWas() {
        val bare = spot("", 1800, left = 800)
        val sign = Sign.of(bare, 1000, 2000)
        assertEquals(bare, find(sign, listOf(bare, spot("", 0)), 1000, 2000))
        assertNull(find(sign, listOf(spot("Supprimer", 1800, left = 800)), 1000, 2000))
        assertEquals(bare, spotAt(listOf(bare, bare.copy(left = 0, top = 0, right = 1000, bottom = 2000)), 850, 1850))
    }
}
