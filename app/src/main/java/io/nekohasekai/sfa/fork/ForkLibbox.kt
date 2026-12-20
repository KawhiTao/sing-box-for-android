package io.nekohasekai.sfa.fork

import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.sfa.compose.model.Group

/**
 * Isolates the libbox calls used by fork code so the 1.14 (gomobile) and 1.15 (sing-ffi)
 * branches differ in this single file only.
 */
internal object ForkLibbox {
    fun startedAt(): Long = runCatching { Libbox.newStandaloneCommandClient().startedAt }.getOrDefault(0L)

    fun selectOutbound(groupTag: String, itemTag: String) {
        Libbox.newStandaloneCommandClient().selectOutbound(groupTag, itemTag)
    }

    fun urlTest(groupTag: String) {
        Libbox.newStandaloneCommandClient().urlTest(groupTag)
    }

    fun mergeGroups(newGroups: List<OutboundGroup>, previous: List<Group>): List<Group> = newGroups.map { Group(it) }
}
