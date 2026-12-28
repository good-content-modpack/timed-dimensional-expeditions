package com.goodcontent.timedexpeditions.commands

import java.util.UUID

/** Retry only owned smoke runs; neither a rejected close nor a throwing check hides the original error. */
internal fun cleanupSmokeCycles(
    pending: Map<UUID, UUID>, original: Throwable,
    close: (UUID) -> Boolean, released: (UUID, UUID) -> Boolean
): Map<UUID, UUID> {
    fun attempt(run: UUID, site: UUID, step: String, action: () -> Boolean): Boolean = try {
        action()
    } catch (failure: Throwable) {
        if (failure !== original) original.addSuppressed(IllegalStateException("Smoke $step failed for run $run site $site", failure))
        false
    }
    return pending.filter { (run, site) ->
        if (attempt(run, site, "initial verification") { released(run, site) }) false
        else {
            attempt(run, site, "close") { close(run) }
            !attempt(run, site, "final verification") { released(run, site) }
        }
    }
}
