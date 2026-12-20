package io.nekohasekai.sfa.fork

import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.libbox.newStandaloneCommandClient
import io.nekohasekai.sfa.compose.model.Group
import io.nekohasekai.sfa.compose.model.mergeGroups

/**
 * Isolates the libbox calls used by fork code so the 1.14 (gomobile) and 1.15 (sing-ffi)
 * branches differ in this single file only.
 */
internal object ForkLibbox {
    fun startedAt(): Long = runCatching { checkNotNull(newStandaloneCommandClient()).use { it.getStartedAt() } }.getOrDefault(0L)

    fun selectOutbound(groupTag: String, itemTag: String) {
        checkNotNull(newStandaloneCommandClient()).use { it.selectOutbound(groupTag, itemTag) }
    }

    fun urlTest(groupTag: String) {
        checkNotNull(newStandaloneCommandClient()).use { it.urlTest(groupTag) }
    }

    fun mergeGroups(newGroups: List<OutboundGroup>, previous: List<Group>): List<Group> = newGroups.mergeGroups(previous)
}
