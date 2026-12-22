package computer.bake.well.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import computer.bake.well.model.Well

@Composable
fun AddHostDialog(show: Boolean, well: Well, onDismiss: () -> Unit) {
    TextDialog(
        show,
        "Add a Host",
        "Address",
        onDismiss = onDismiss,
        onConfirm = well::add,
        confirm = "Add",
        address = true,
    )
}
