package computer.bake.well.platform

import android.content.Context
import androidx.core.content.edit

class Prefs(context: Context) {
    private val shared = context.getSharedPreferences("well", Context.MODE_PRIVATE)

    operator fun get(key: String): String? = shared.getString(key, null)

    operator fun set(key: String, value: String?) = shared.edit { putString(key, value) }
}
