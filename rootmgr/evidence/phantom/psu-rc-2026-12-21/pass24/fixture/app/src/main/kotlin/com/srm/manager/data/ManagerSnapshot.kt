package com.srm.manager.data

data class ManagerSnapshot(
    val serviceDown: Boolean = false,
    val moduleError: String? = null,
    val sessionLive: Boolean = false,
    val actorUid: Int = -1,
    val modules: List<ModuleInfo> = emptyList(),
)
