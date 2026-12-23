package app.ledgerline.android.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * A screen whose content, title and all, sits at the bottom, within reach of one thumb (the way in: sign-in, the code, the
 * server address and the lock). What does not fit scrolls from the bottom: the button is what shows first, also above the
 * keyboard, and the title is a swipe away.
 */
@Composable
fun ReachFrame(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val screen = maxHeight
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), reverseScrolling = true).heightIn(min = screen).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(CardGap, Alignment.Bottom),
            content = content,
        )
    }
}
