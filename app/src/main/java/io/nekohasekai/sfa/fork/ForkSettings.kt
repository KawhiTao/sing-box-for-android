package io.nekohasekai.sfa.fork

import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.ktx.boolean

/**
 * Settings added by this fork. They live in the same key-value store as the upstream
 * [Settings], under keys prefixed with "fork_" so they never collide with upstream keys.
 */
object ForkSettings {
    private const val KEY_HIDE_FROM_RECENTS = "fork_hide_from_recents"

    var hideFromRecents by Settings.dataStore.boolean(KEY_HIDE_FROM_RECENTS) { false }
}
