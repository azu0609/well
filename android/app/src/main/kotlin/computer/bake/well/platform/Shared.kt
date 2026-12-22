package computer.bake.well.platform

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri

class Shared(val text: String?, val files: List<Uri>)

internal fun Intent.shared(): Shared? {
    if (flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    val files =
        when (action) {
            Intent.ACTION_SEND ->
                listOfNotNull(getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return null
        }
    return Shared(
        getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
        files.filter { it.scheme == ContentResolver.SCHEME_CONTENT },
    )
}
