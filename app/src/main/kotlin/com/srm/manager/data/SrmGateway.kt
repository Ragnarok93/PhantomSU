package com.srm.manager.data

/** Transport boundary for PhantomSU's policy and package manager. */
interface SrmGateway {
    val available: Boolean
    suspend fun srm(session: Long? = null, vararg args: String): CommandResult
    suspend fun shell(script: String, stdin: String? = null): CommandResult
}

/**
 * Temporary merge boundary: the unified APK never starts SRM through Shizuku.
 *
 * Batch 2 replaces this with the authenticated GhostLock root-child transport.
 * Until then, manager operations fail closed rather than silently selecting a
 * different privilege provider.
 */
class PendingGhostlockGateway : SrmGateway {
    override val available: Boolean = false

    override suspend fun srm(session: Long?, vararg args: String): CommandResult = unavailable()

    override suspend fun shell(script: String, stdin: String?): CommandResult = unavailable()

    private fun unavailable(): CommandResult = CommandResult(
        exit = 69,
        stdout = "",
        stderr = "PhantomSU direct root gateway is not installed",
    )
}
