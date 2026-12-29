package app.ledgerline.android.ui.design

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.currentCompositeKeyHashCode
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

/**
 * Runs [onLeave] when the screen goes away for good: a tab change, Back, another screen. Two things take a screen down without
 * the person leaving it, so neither closes anything and an open sheet keeps what was typed and the keys that make a retry
 * safe: the activity being recreated (a rotation, dark mode, font size; AND-P4) and the app locking (ADR 0056). If a lock
 * ends in a sign-out instead of an unlock, [onLeave] runs then.
 */
@Composable
fun OnLeaving(onLeave: () -> Unit) {
    val latest by rememberUpdatedState(onLeave)
    val activity = LocalContext.current.activity()
    val lock = LocalLockHold.current
    OnSignOut { latest() }
    DisposableEffect(Unit) {
        onDispose { if (activity?.isChangingConfigurations != true && lock?.locked != true) latest() }
    }
}

/**
 * Runs [clear] when the session ends, even if this screen is no longer shown. For what a lock leaves in memory, so the next
 * sign-in never sees it; leaving the screen does not run it (that is [OnLeaving]).
 */
@Composable
fun OnSignOut(clear: () -> Unit) {
    val latest by rememberUpdatedState(clear)
    val lock = LocalLockHold.current ?: return
    // One per place in the app, so a screen opened again replaces what it left before.
    val place = currentCompositeKeyHashCode
    DisposableEffect(Unit) {
        lock.onSignOut(place) { latest() }
        onDispose { }
    }
}

private fun Context.activity(): Activity? {
    var context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}

/** The lock, as a screen being taken down needs to know it (`KeptWork` is the real one). */
interface LockHold {
    val locked: Boolean

    /** Keeps [clear] under [key], to run when the session ends. */
    fun onSignOut(key: Any, clear: () -> Unit)
}

/** Null where there is no lock to speak of (a preview, a test of one screen). */
val LocalLockHold = staticCompositionLocalOf<LockHold?> { null }
