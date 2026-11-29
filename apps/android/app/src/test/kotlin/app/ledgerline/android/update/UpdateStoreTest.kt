package app.ledgerline.android.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the update check keeps on the phone: one answer, written in one piece, readable after a restart. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun release(name: String) = Release("android-v$name", name, 100, "Notes of $name", "ledgerline-android-$name.apk", 11, "ledgerline-android-$name.apk.sha256")

    @Test
    fun aNewPhoneHasNothingSaved() {
        val store = PrefsUpdateStore(context)
        assertEquals(0L, store.lastCheckMillis)
        assertNull(store.found)
        assertNull(store.recent)
        assertNull(store.etag)
        assertEquals(0, store.dismissedCode)
    }

    @Test
    fun aCheckIsKeptWhole() {
        val one = release("0.2.0")
        val two = release("0.1.0")
        PrefsUpdateStore(context).recordCheck(5_000L, one, listOf(one, two), "W/\"abc\"")
        val later = PrefsUpdateStore(context)
        assertEquals(5_000L, later.lastCheckMillis)
        assertEquals(one, later.found)
        assertEquals(listOf(one, two), later.recent)
        assertEquals("W/\"abc\"", later.etag)
    }

    @Test
    fun aLaterCheckReplacesEverythingTheEarlierOneSaved() {
        val one = release("0.2.0")
        val store = PrefsUpdateStore(context)
        store.recordCheck(5_000L, one, listOf(one), "\"a\"")
        store.recordCheck(9_000L, null, listOf(release("0.1.0")), null)
        val later = PrefsUpdateStore(context)
        assertEquals(9_000L, later.lastCheckMillis)
        assertNull(later.found)
        assertEquals(listOf("0.1.0"), later.recent?.map { it.name })
        assertNull(later.etag)
    }

    @Test
    fun aCheckThatFoundNoReleaseIsSavedAsNoneNotAsNothing() {
        PrefsUpdateStore(context).recordCheck(5_000L, null, emptyList(), null)
        assertEquals(emptyList<Release>(), PrefsUpdateStore(context).recent)
    }

    @Test
    fun aSavedAnswerThatCannotBeReadIsNothingSaved() {
        PrefsUpdateStore(context).recordCheck(5_000L, null, listOf(release("0.1.0")), "\"a\"")
        context.getSharedPreferences("update-state", Context.MODE_PRIVATE).edit().putString("recent", "{not a list").commit()
        assertNull(PrefsUpdateStore(context).recent)
    }

    @Test
    fun theDismissedVersionIsNotTouchedByACheck() {
        val store = PrefsUpdateStore(context)
        store.dismissedCode = 103
        store.recordCheck(5_000L, null, emptyList(), null)
        assertEquals(103, PrefsUpdateStore(context).dismissedCode)
    }
}
