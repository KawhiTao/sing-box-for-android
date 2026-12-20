package io.nekohasekai.sfa.fork

import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.ktx.boolean
import io.nekohasekai.sfa.ktx.int

/**
 * Settings added by this fork. They live in the same key-value store as the upstream
 * [Settings], under keys prefixed with "fork_" so they never collide with upstream keys.
 */
object ForkSettings {
    private const val KEY_HIDE_FROM_RECENTS = "fork_hide_from_recents"
    private const val KEY_RESTART_AFTER_UPDATE = "fork_restart_after_update"
    private const val KEY_NOTIFIED_UPDATE_VERSION = "fork_notified_update_version"
    private const val KEY_PICKER_SORT_BY_DELAY = "fork_picker_sort_by_delay"

    var hideFromRecents by Settings.dataStore.boolean(KEY_HIDE_FROM_RECENTS) { false }

    /** The service was running when an update started installing, so it has to come back afterwards. */
    var restartAfterUpdate by Settings.dataStore.boolean(KEY_RESTART_AFTER_UPDATE) { false }

    /** Version code of the last update announced by notification, so each one is announced once. */
    var notifiedUpdateVersion by Settings.dataStore.int(KEY_NOTIFIED_UPDATE_VERSION) { 0 }

    /** Whether the quick node picker sorts nodes by measured delay. */
    var pickerSortByDelay by Settings.dataStore.boolean(KEY_PICKER_SORT_BY_DELAY) { false }
}
