package app.ledgerline.android.ui.lock

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.RootState
import app.ledgerline.android.session.SessionManager
import app.ledgerline.android.session.SessionState
import app.ledgerline.android.ui.design.LockHold
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * What the signed-in screens left behind a lock (ADR 0056). Their forms stay in their view models while the app is locked;
 * if the session ends instead, each screen's clearing runs here, whether or not it is shown.
 */
@HiltViewModel
class KeptWork @Inject constructor(private val session: SessionManager) : ViewModel(), LockHold {
    private val clears = mutableMapOf<Any, () -> Unit>()

    override val locked: Boolean get() = session.state.value == SessionState.Locked

    init {
        viewModelScope.launch {
            session.state.collect { now ->
                if (now != SessionState.SignedOut) return@collect
                val left = clears.values.toList()
                clears.clear()
                left.forEach { it() }
            }
        }
    }

    override fun onSignOut(key: Any, clear: () -> Unit) {
        clears[key] = clear
    }
}

private const val SignedInPlace = "signedIn"

/**
 * Keeps the person's place in the signed-in screens through a lock. While locked they are not composed at all, so nothing of
 * theirs is drawn (a sheet is a window of its own and would sit over a lock screen laid on top), and where they were (the
 * tab, the open screen) waits for the unlock. Signing out forgets it.
 */
@Composable
fun KeptPlace(state: RootState, screens: @Composable (RootState) -> Unit) {
    val place = rememberSaveableStateHolder()
    if (state is RootState.SignedIn) {
        place.SaveableStateProvider(SignedInPlace) { screens(state) }
    } else {
        if (state is RootState.SignIn) LaunchedEffect(Unit) { place.removeState(SignedInPlace) }
        screens(state)
    }
}
