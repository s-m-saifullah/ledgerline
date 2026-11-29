package app.ledgerline.android.update

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the update check keeps on the phone: the last answer (when it was had, the newer release it found, the changelog and
 * the ETag that names the list) and the version the owner dismissed. The answer is written whole by [recordCheck], so the
 * ETag can never name a list other than the changelog saved with it.
 */
interface UpdateStore {
    /** Wall-clock milliseconds of the last check that reached GitHub; 0 when there has been none. */
    val lastCheckMillis: Long

    /** The newest release found that was newer than the app then; the notices work from this, so they survive closing the app. */
    val found: Release?

    /** The newest releases of the last check, highest first; null when none was saved (a phone from before, or unreadable). */
    val recent: List<Release>?

    /** The ETag GitHub gave the list [recent] came from; only meaningful with [recent]. */
    val etag: String?

    /** The version code whose notices the owner dismissed; 0 when none. */
    var dismissedCode: Int

    /** Saves a check that reached GitHub, all of it at once. */
    fun recordCheck(at: Long, found: Release?, recent: List<Release>, etag: String?)
}

@Singleton
class PrefsUpdateStore @Inject constructor(@ApplicationContext context: Context) : UpdateStore {
    private val prefs = context.getSharedPreferences("update-state", Context.MODE_PRIVATE)

    private val recentSerializer = ListSerializer(Release.serializer())

    override val lastCheckMillis: Long
        get() = prefs.getLong(LastCheck, 0)

    override val found: Release?
        get() = prefs.getString(Found, null)?.let {
            try {
                UpdateJson.decodeFromString(Release.serializer(), it)
            } catch (e: SerializationException) {
                null
            }
        }

    override val recent: List<Release>?
        get() = prefs.getString(Recent, null)?.let {
            try {
                UpdateJson.decodeFromString(recentSerializer, it)
            } catch (e: SerializationException) {
                null
            }
        }

    override val etag: String? get() = prefs.getString(Etag, null)

    override fun recordCheck(at: Long, found: Release?, recent: List<Release>, etag: String?) {
        prefs.edit(commit = true) {
            putLong(LastCheck, at)
            if (found == null) remove(Found) else putString(Found, UpdateJson.encodeToString(Release.serializer(), found))
            putString(Recent, UpdateJson.encodeToString(recentSerializer, recent))
            if (etag == null) remove(Etag) else putString(Etag, etag)
        }
    }

    override var dismissedCode: Int
        get() = prefs.getInt(Dismissed, 0)
        set(value) = prefs.edit(commit = true) { putInt(Dismissed, value) }

    private companion object {
        const val LastCheck = "lastCheck"
        const val Found = "found"
        const val Recent = "recent"
        const val Etag = "etag"
        const val Dismissed = "dismissed"
    }
}
