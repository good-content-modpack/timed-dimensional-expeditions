package com.goodcontent.timedexpeditions.api

sealed interface RunBeginResult {
    data class Accepted(val run: RunHandle) : RunBeginResult
    data class Rejected(val reason: String) : RunBeginResult
}
