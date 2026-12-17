package dev.cornice.launcher

import dev.cornice.launcher.apps.normalized
import dev.cornice.launcher.apps.searchRank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchTest {

    @Test fun `accenti e maiuscole non contano`() = assertEquals("citta", " Città ".normalized())

    @Test fun `l'inizio del nome vince sull'inizio di una parola e sul resto`() {
        assertEquals(0, searchRank("notion", "not"))
        assertEquals(1, searchRank("samsung notes", "not"))
        assertEquals(2, searchRank("keynote", "not"))
        assertNull(searchRank("maps", "not"))
    }
}
