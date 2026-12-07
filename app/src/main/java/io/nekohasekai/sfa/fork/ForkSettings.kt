package io.nekohasekai.sfa.fork

import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.ktx.boolean

/**
 * Settings added by this fork. They live in the same key-value store as the upstream
 * [Settings], under keys prefixed with "fork_" so they never collide with upstream keys.
 */
object ForkSettings {
    private const val KEY_HIDE_FROM_RECENTS = "fork_hide_from_recents"
    private const val KEY_RESTART_AFTER_UPDATE = "fork_restart_after_update"

    var hideFromRecents by Settings.dataStore.boolean(KEY_HIDE_FROM_RECENTS) { false }

    /** The service was running when an update started installing, so it has to come back afterwards. */
    var restartAfterUpdate by Settings.dataStore.boolean(KEY_RESTART_AFTER_UPDATE) { false }
}
