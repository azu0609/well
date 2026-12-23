package computer.bake.well.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import computer.bake.well.R
import computer.bake.well.model.Well

@Composable
fun AddHostDialog(show: Boolean, opener: FocusRequester, well: Well, onDismiss: () -> Unit) {
    TextDialog(
        show,
        opener,
        stringResource(R.string.add_host),
        stringResource(R.string.address),
        onDismiss = onDismiss,
        onConfirm = well::add,
        confirm = stringResource(R.string.add),
        address = true,
    )
}
