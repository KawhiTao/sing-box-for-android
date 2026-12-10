package io.nekohasekai.sfa.fork

import android.content.Context
import android.util.Log
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.update.UpdateCheckException
import io.nekohasekai.sfa.update.UpdateState
import io.nekohasekai.sfa.vendor.Vendor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Looks for an update the way Settings → App → "Check Update" does. */
object UpdateCheck {
    /** Checks now. Returns the message to show, or null when an update is available. */
    suspend fun run(context: Context): String? {
        UpdateState.isChecking.value = true
        try {
            return withContext(Dispatchers.IO) {
                try {
                    val result = Vendor.checkUpdateAsync()
                    UpdateState.setUpdate(result)
                    if (result == null) context.getString(R.string.no_updates_available) else null
                } catch (_: UpdateCheckException.TrackNotSupported) {
                    UpdateState.setUpdate(null)
                    context.getString(R.string.update_track_not_supported)
                } catch (e: Exception) {
                    Log.e("UpdateCheck", "checkUpdateAsync failed", e)
                    UpdateState.setUpdate(null)
                    e.message ?: e.toString()
                }
            }
        } finally {
            UpdateState.isChecking.value = false
        }
    }
}
