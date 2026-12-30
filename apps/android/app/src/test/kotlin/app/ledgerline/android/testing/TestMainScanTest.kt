package app.ledgerline.android.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A test that sets or resets Main itself can leave work running on it ([TestMain] says what happens then). */
class TestMainScanTest {
    private val sources = File("src/test/kotlin").walkTopDown().filter { it.extension == "kt" }.toList()

    @Test
    fun onlyTestMainSetsOrResetsMain() {
        assertTrue(sources.size > 100)
        val direct = Regex("""Dispatchers\s*\.\s*(setMain|resetMain)\s*\(""")
        val own = setOf("TestMain.kt", "TestMainScanTest.kt")
        val offenders = sources.filter { it.name !in own && direct.containsMatchIn(it.readText()) }.map { it.name }.sorted()
        assertEquals(emptyList<String>(), offenders)
    }
}
