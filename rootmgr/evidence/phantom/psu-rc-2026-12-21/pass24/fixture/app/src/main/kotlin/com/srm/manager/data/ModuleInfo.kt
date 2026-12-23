package com.srm.manager.data

data class ModuleInfo(
    val id: String,
    val state: String,
    val version: String,
    val metamodule: Boolean = false,
    val hasAction: Boolean = false,
    val hasWebroot: Boolean = false,
    val hasZygisk: Boolean = false,
    val zygisk: Boolean = false,
    val zygiskProvider: Boolean = false,
    val isZygiskProvider: Boolean = false,
    val hasZygiskLegacy: Boolean = false,
    val zygiskLegacy: Boolean = false,
    val isZygiskLegacy: Boolean = false,
) {
    val isZygisk: Boolean get() = hasZygisk || zygisk || zygiskProvider || isZygiskProvider
    val isZygiskLegacyProvider: Boolean get() = hasZygiskLegacy || zygiskLegacy || isZygiskLegacy
    val enabled: Boolean get() = state == "enabled"
    val removePending: Boolean get() = state == "remove-pending"
}
