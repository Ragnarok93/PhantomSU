package com.ghostlock.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostlock.app.BuildConfig
import com.ghostlock.app.R
import com.ghostlock.app.domain.model.ProfileConfig
import com.ghostlock.app.domain.model.ProfileFieldNode
import com.ghostlock.app.domain.model.UserProfileFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* Field reference and validation rules live in the repository docs; pick the
 * page matching the system language. */
private const val ProfileDocsBase =
    "https://github.com/Ragnarok93/PhantomSU/blob/main/docs/kernel_profiles/"

private fun profileDocsUrl(): String =
    ProfileDocsBase + if (Locale.getDefault().language == "zh") {
        "PROFILE_SCHEMA_ZH.md"
    } else {
        "PROFILE_SCHEMA.md"
    }

private fun Modifier.preferencePageItem(): Modifier =
    this.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp)

private fun Modifier.profileTreeItem(depth: Int): Modifier =
    this.fillMaxWidth().padding(start = (12 + depth * 12).dp, end = 12.dp, bottom = 12.dp)

@Composable
private fun ProfileDocsCard(onOpen: () -> Unit) {
    ProfileCard {
        ProfileLink(
            title = stringResource(R.string.profile_docs),
            summary = stringResource(R.string.profile_docs_summary),
            onClick = onOpen,
        )
    }
}

@Composable
private fun ProfileHintBanner(
    text: String,
    modifier: Modifier = Modifier,
    warning: Boolean = false,
    title: String? = null,
) {
    ProfileCard(
        modifier = modifier.fillMaxWidth(),
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        colors = if (warning) {
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            )
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (title != null) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (warning) MaterialTheme.colorScheme.onErrorContainer
                    else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (text.isNotBlank()) {
                Text(
                    text = text,
                    fontSize = 13.sp,
                    color = if (warning) MaterialTheme.colorScheme.onErrorContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Advanced screen: offsets tooling, parameter overrides and the debug-only
 * log export switches. Debug preferences are hidden in release builds.
 */
@Composable
internal fun AdvancedScreen(
    state: GhostlockUiState,
    actions: GhostlockActions,
) {
    val embedded = LocalPhantomPage.current == PhantomPage.Profile
    ProfilePageContent(title = stringResource(R.string.advanced_settings), onBack = actions::onCloseAdvanced) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = pageContentPadding(paddingValues),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (embedded) {
                item(key = "rootConfiguration") {
                    ProfileCard {
                        ProfileSwitch(
                            title = stringResource(R.string.shizuku_label),
                            summary = stringResource(R.string.shizuku_summary),
                            checked = state.shizukuEnabled,
                            onCheckedChange = actions::onShizukuChanged,
                            enabled = !state.running,
                        )
                        HorizontalDivider()
                        ProfileChoice(
                            title = stringResource(R.string.cpu_pair_label),
                            items = state.cpuPairLabels,
                            selectedIndex = if (state.customCpuPair == null) state.cpuPairIndex else -1,
                            summary = state.customCpuPair?.let { "${it.primary}, ${it.consumer}" },
                            onSelectedIndexChange = actions::onCpuPairSelected,
                            enabled = !state.running,
                        )
                        HorizontalDivider()
                        ProfileSwitch(
                            title = stringResource(R.string.safe_mode_label),
                            summary = stringResource(R.string.safe_mode_summary),
                            checked = state.safeModeEnabled,
                            onCheckedChange = actions::onSafeModeChanged,
                            enabled = !state.running,
                        )
                        HorizontalDivider()
                        ProfileLink(
                            title = stringResource(R.string.manager_label),
                            summary = state.managerCandidates.firstOrNull { it.packageName == state.selectedManagerPackage }?.label
                                ?: state.selectedManagerPackage ?: stringResource(R.string.manager_summary_auto),
                            onClick = actions::onOpenManagerPicker,
                            enabled = !state.running,
                        )
                    }
                }
            }
            item(key = "forceAttack") {
                ProfileCard {
                    ProfileSwitch(
                        checked = state.forceAttackTestEnabled,
                        onCheckedChange = actions::onForceAttackTestChanged,
                        title = stringResource(R.string.force_attack_test_label),
                        summary = stringResource(R.string.force_attack_test_summary),
                    )
                }
            }
            item(key = "override") {
                ProfileCard {
                    ProfileLink(
                        title = stringResource(R.string.parameters),
                        summary = stringResource(R.string.parameters_summary),
                        onClick = actions::onOpenParameters,
                    )
                }
            }
            item(key = "export") {
                ProfileCard {
                    Column {
                        ProfileSwitch(
                            checked = state.debugExportEnabled,
                            onCheckedChange = actions::onDebugExportChanged,
                            title = stringResource(R.string.debug_export_log),
                            summary = stringResource(R.string.debug_export_log_summary),
                        )
                        AnimatedVisibility(
                            visible = state.debugExportEnabled,
                            enter = expandVertically(),
                            exit = shrinkVertically(),
                        ) {
                            Column {
                                ProfileLink(
                                    title = stringResource(R.string.debug_export_location),
                                    summary = state.debugExportLocation,
                                    onClick = actions::onDebugExportLocationPick,
                                )
                                ProfileSwitch(
                                    checked = state.debugKernelLogEnabled,
                                    onCheckedChange = actions::onDebugKernelLogChanged,
                                    title = stringResource(R.string.debug_kernel_log),
                                    summary = stringResource(R.string.debug_kernel_log_summary),
                                )
                            }
                        }
                        if (!BuildConfig.DEBUG) {
                            Text(
                                text = stringResource(R.string.debug_build_hint),
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (!embedded) {
                item(key = "about") {
                    ProfileCard {
                        ProfileLink(
                            title = stringResource(R.string.about),
                            summary = stringResource(R.string.about_summary),
                            onClick = actions::onShowAbout,
                        )
                    }
                }
            }
        }
    }
}

/** Parameters screen: configuration loading and the parameter-override submenu. */
@Composable
internal fun ParameterScreen(
    state: GhostlockUiState,
    actions: GhostlockActions,
) {
    val uriHandler = LocalUriHandler.current
    ProfilePageContent(title = stringResource(R.string.parameters), onBack = actions::onCloseParameters) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = pageContentPadding(paddingValues),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "loaded") {
                ProfileHintBanner(
                    text = if (!state.executionHasProfile) {
                        stringResource(R.string.profile_not_loaded)
                    } else {
                        state.activeUserProfile?.let { profile ->
                            stringResource(R.string.loaded_user_profile, profile)
                        } ?: stringResource(
                            R.string.builtin_profile_label,
                            state.activeBuiltinProfile ?: stringResource(R.string.load_builtin_auto),
                        )
                    },
                )
            }
            item(key = "load") {
                ProfileCard {
                    ProfileLink(
                        title = stringResource(R.string.load_config_title),
                        summary = stringResource(R.string.load_config_summary),
                        onClick = actions::onOpenLoadConfig,
                    )
                }
            }
            if (state.executionHasProfile) {
                item(key = "override") {
                    ProfileCard {
                        ProfileLink(
                            title = stringResource(R.string.edit_loaded_profile),
                            summary = stringResource(R.string.override_summary),
                            onClick = actions::onOpenProfileOverrides,
                        )
                    }
                }
            }
            item(key = "docs") {
                ProfileDocsCard { uriHandler.openUri(profileDocsUrl()) }
            }
            if (state.executionHasProfile) {
                item(key = "actions") {
                    ProfileAction(
                        text = stringResource(R.string.override_export),
                        onClick = actions::onExportProfile,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * Configuration loading: the import/parse buttons, the builtin picker and the
 * list of verbatim user-imported documents (export, rename, delete).
 */
@Composable
internal fun LoadConfigScreen(
    state: GhostlockUiState,
    actions: GhostlockActions,
) {
    ProfilePageContent(title = stringResource(R.string.load_config_title), onBack = actions::onCloseLoadConfig) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = pageContentPadding(
                paddingValues, top = 0.dp, bottom = 0.dp, horizontalMin = 0.dp,
            ),
        ) {
            item(key = "top-space") { Spacer(Modifier.height(12.dp)) }
            item(key = "import-conf") {
                ProfileCard(modifier = Modifier.preferencePageItem()) {
                    ProfileLink(
                        title = stringResource(R.string.action_import_offsets_conf),
                        onClick = actions::onImportOffsetsHocon,
                    )
                }
            }
            item(key = "import-json") {
                ProfileCard(modifier = Modifier.preferencePageItem()) {
                    ProfileLink(
                        title = stringResource(R.string.action_import_offsets_json),
                        onClick = actions::onImportOffsetsJson,
                    )
                }
            }
            item(key = "parse-ota") {
                ProfileCard(modifier = Modifier.preferencePageItem()) {
                    ProfileLink(
                        title = stringResource(R.string.action_parse_ota),
                        onClick = actions::onParseOta,
                    )
                }
            }
            item(key = "parse-image") {
                ProfileCard(modifier = Modifier.preferencePageItem()) {
                    ProfileLink(
                        title = stringResource(R.string.action_parse),
                        onClick = actions::onParseImage,
                    )
                }
            }
            item(key = "user-title") {
                ProfileSectionTitle(text = stringResource(R.string.user_profiles_title))
            }
            item(key = "builtin") {
                ProfileCard(modifier = Modifier.preferencePageItem()) {
                    ProfileLink(
                        title = stringResource(R.string.load_builtin_profile),
                        summary = stringResource(R.string.load_builtin_summary),
                        onClick = actions::onOpenBuiltinProfiles,
                        endActions = {
                            if (state.executionHasProfile && state.activeUserProfile == null) {
                                Text(
                                    text = stringResource(R.string.user_profile_loaded_badge),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = OverrideHighlight,
                                )
                            }
                        },
                    )
                }
            }
            if (state.userProfiles.isEmpty()) {
                item(key = "user-empty") {
                    ProfileHintBanner(
                        text = stringResource(R.string.user_profiles_empty),
                        modifier = Modifier.preferencePageItem(),
                    )
                }
            }
            items(state.userProfiles, key = { it.name }) { profile ->
                UserProfileCard(
                    profile = profile,
                    loaded = state.executionHasProfile && profile.name == state.activeUserProfile,
                    onClick = { actions.onOpenUserProfileDetail(profile.name) },
                    modifier = Modifier.preferencePageItem(),
                )
            }
            item(key = "bottom-space") {
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** One stored document; taps open the secondary menu with its actions. */
@Composable
private fun UserProfileCard(
    profile: UserProfileFile,
    loaded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ProfileCard(modifier = modifier.fillMaxWidth()) {
        val status = if (profile.parseError) {
            stringResource(R.string.user_profile_parse_error)
        } else {
            releaseSummary(profile.releases)
        }
        val metadata = stringResource(
            R.string.user_profile_meta,
            formatFileSize(profile.sizeBytes),
            formatProfileTime(profile.importedAt),
        )
        ProfileLink(
            title = profile.name,
            summary = "$status\n$metadata",
            onClick = onClick,
            endActions = {
                Text(
                    text = "v${profile.version}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (profile.version == 1) FieldErrorHighlight
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (loaded) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = stringResource(R.string.user_profile_loaded_badge),
                        tint = OverrideHighlight,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .size(18.dp),
                    )
                }
            },
        )
    }
}

/**
 * Secondary menu for one stored document: load/unload, modify (the shared
 * parameter-override editor), export, rename and delete.
 */
@Composable
internal fun UserProfileDetailScreen(
    state: GhostlockUiState,
    actions: GhostlockActions,
    name: String,
) {
    val profile = state.userProfiles.firstOrNull { it.name == name }
    val loaded = state.executionHasProfile && name == state.activeUserProfile
    ProfilePageContent(title = stringResource(R.string.user_profile_detail), onBack = actions::onCloseUserProfileDetail) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = pageContentPadding(paddingValues),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "info") {
                val details = if (profile == null) "" else buildList {
                    add(
                        if (profile.parseError) stringResource(R.string.user_profile_parse_error)
                        else releaseSummary(profile.releases),
                    )
                    add(
                        stringResource(
                            R.string.user_profile_meta,
                            formatFileSize(profile.sizeBytes),
                            formatProfileTime(profile.importedAt),
                        ),
                    )
                    add(stringResource(R.string.user_profile_version, profile.version))
                    if (loaded) add(stringResource(R.string.user_profile_loaded_badge))
                }.joinToString("\n")
                ProfileHintBanner(
                    title = profile?.name ?: name,
                    text = details,
                    warning = profile?.parseError == true,
                )
            }
            if (profile != null) {
                item(key = "load") {
                    ProfileAction(
                        text = stringResource(
                            if (loaded) R.string.user_profile_unload
                            else R.string.user_profile_load,
                        ),
                        onClick = {
                            if (loaded) actions.onUnloadUserProfile()
                            else actions.onLoadUserProfile(profile.name)
                        },
                        primary = !loaded,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (profile.version == 1) {
                    item(key = "legacy-notice") {
                        ProfileHintBanner(text = stringResource(R.string.user_profile_legacy_notice))
                    }
                    item(key = "convert") {
                        ProfileAction(
                            text = stringResource(R.string.user_profile_convert),
                            onClick = { actions.onConvertUserProfile(profile.name) },
                            primary = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    item(key = "edit") {
                        ProfileCard {
                            ProfileLink(
                                title = stringResource(R.string.user_profile_edit),
                                onClick = { actions.onEditUserProfile(profile.name) },
                            )
                        }
                    }
                }
                item(key = "export") {
                    ProfileAction(
                        text = stringResource(R.string.user_profile_export),
                        onClick = { actions.onUserProfileExport(profile.name) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item(key = "rename") {
                    ProfileAction(
                        text = stringResource(R.string.user_profile_rename),
                        onClick = { actions.onUserProfileRename(profile.name) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item(key = "delete") {
                    ProfileAction(
                        text = stringResource(R.string.user_profile_delete),
                        onClick = { actions.onUserProfileDelete(profile.name) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
    val deleteTarget = state.userProfileDeleteTarget
    ProfileConfirmDialog(
        show = deleteTarget != null,
        title = stringResource(R.string.user_profile_delete_title),
        summary = deleteTarget?.let { stringResource(R.string.user_profile_delete_message, it) },
        onDismissRequest = actions::onUserProfileDeleteDismiss,
        content = {
            Row(modifier = Modifier.fillMaxWidth()) {
                ProfileAction(
                    modifier = Modifier.weight(1f),
                    text = stringResource(R.string.cancel),
                    onClick = actions::onUserProfileDeleteDismiss,
                )
                Spacer(modifier = Modifier.width(12.dp))
                ProfileAction(
                    modifier = Modifier.weight(1f),
                    text = stringResource(R.string.user_profile_delete),
                    primary = true,
                    onClick = actions::onUserProfileDeleteConfirm,
                )
            }
        },
    )
}

private fun releaseSummary(releases: List<String>): String {
    if (releases.isEmpty()) return ""
    val head = releases.take(3).joinToString(", ")
    return if (releases.size > 3) "$head +${releases.size - 3}" else head
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatProfileTime(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))

/** Parameter overrides: general editor, its reset and the advanced submenu. */
@Composable
internal fun ProfileOverrideScreen(
    state: GhostlockUiState,
    actions: GhostlockActions,
) {
    ProfilePageContent(title = stringResource(R.string.override_title), onBack = actions::onCloseProfileOverrides) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = pageContentPadding(
                paddingValues, top = 0.dp, bottom = 0.dp, horizontalMin = 0.dp,
            ),
        ) {
            item(key = "top-space") { Spacer(Modifier.height(12.dp)) }
            item(key = "general-banner") {
                val source = buildList {
                    add(
                        stringResource(
                            R.string.loaded_profile,
                            state.activeBuiltinProfile ?: state.executionRelease,
                        ),
                    )
                    if (state.activeBuiltinProfile != null) {
                        add(stringResource(R.string.target_kernel, state.executionRelease))
                    }
                    state.activeUserProfile?.let {
                        add(stringResource(R.string.loaded_user_profile, it))
                    }
                    state.editTargetName?.let {
                        add(stringResource(R.string.editing_profile, it))
                    }
                }.joinToString("\n")
                ProfileHintBanner(
                    text = source,
                    warning = state.activeBuiltinProfile != null,
                    modifier = Modifier.preferencePageItem(),
                )
            }
            if (state.executionHasProfile) {
                item(key = "fields") {
                    MaterialExecutionEditor(
                        state = state,
                        actions = actions,
                        modifier = Modifier.preferencePageItem(),
                    )
                }
            }
            item(key = "advanced") {
                ProfileCard(modifier = Modifier.preferencePageItem()) {
                    ProfileLink(
                        title = stringResource(R.string.debug_profile_override),
                        summary = stringResource(R.string.debug_profile_override_summary),
                        onClick = actions::onOpenAdvancedOverrides,
                    )
                }
            }
            item(key = "actions") {
                Column(
                    modifier = Modifier.preferencePageItem(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (state.editTargetName == null) {
                        ProfileHintBanner(
                            text = stringResource(R.string.builtin_edit_save_hint),
                            warning = true,
                        )
                    }
                    ProfileAction(
                        text = stringResource(R.string.profile_save),
                        enabled = state.editTargetName != null,
                        onClick = actions::onSaveProfileEdits,
                        primary = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ProfileAction(
                            text = stringResource(R.string.profile_save_as),
                            onClick = actions::onSaveProfileAs,
                            modifier = Modifier.weight(1f),
                        )
                        ProfileAction(
                            text = stringResource(R.string.override_export),
                            onClick = actions::onExportProfileEdits,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    ProfileAction(
                        text = stringResource(R.string.profile_revert),
                        onClick = actions::onRevertProfileEdits,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item(key = "bottom-space") {
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/**
 * Builtin picker: the device kernel stays pinned on top, every bundled
 * release follows, ordered by how close it is to the device kernel.
 */
@Composable
internal fun BuiltinProfileScreen(
    state: GhostlockUiState,
    actions: GhostlockActions,
) {
    ProfilePageContent(title = stringResource(R.string.load_builtin_profile), onBack = actions::onCloseBuiltinProfiles) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize(),
            contentPadding = pageContentPadding(
                paddingValues, top = 0.dp, bottom = 0.dp, horizontalMin = 0.dp,
            ),
        ) {
            item(key = "top-space") { Spacer(Modifier.height(12.dp)) }
            item(key = "local-kernel") {
                ProfileHintBanner(
                    text = stringResource(R.string.local_kernel, state.kernelRelease),
                    modifier = Modifier.preferencePageItem(),
                )
            }
            if (state.activeBuiltinProfile == null && state.activeUserProfile == null &&
                !state.executionHasProfile
            ) {
                item(key = "auto-no-match") {
                    ProfileHintBanner(
                        text = stringResource(R.string.builtin_auto_no_match),
                        warning = true,
                        modifier = Modifier.preferencePageItem(),
                    )
                }
            }
            item(key = "immutable-notice") {
                ProfileHintBanner(
                    text = stringResource(R.string.builtin_immutable_notice),
                    modifier = Modifier.preferencePageItem(),
                )
            }
            item(key = "auto") {
                BuiltinProfileRow(
                    title = stringResource(R.string.load_builtin_auto),
                    selected = state.activeUserProfile == null &&
                            state.activeBuiltinProfile == null,
                    onClick = { actions.onSelectBuiltinProfile(null) },
                    modifier = Modifier.preferencePageItem(),
                )
            }
            if (state.builtinTemplates.isNotEmpty()) {
                item(key = "templates-title") {
                    ProfileSectionTitle(text = stringResource(R.string.templates_section))
                }
                items(state.builtinTemplates, key = { "template:$it" }) { release ->
                    BuiltinProfileRow(
                        title = release,
                        selected = state.activeUserProfile == null &&
                                state.activeBuiltinProfile == release,
                        onClick = { actions.onSelectBuiltinProfile(release) },
                        modifier = Modifier.preferencePageItem(),
                    )
                }
            }
            if (state.builtinProfiles.isNotEmpty()) {
                item(key = "kernels-title") {
                    ProfileSectionTitle(text = stringResource(R.string.kernels_section))
                }
                items(state.builtinProfiles, key = { "kernel:$it" }) { release ->
                    BuiltinProfileRow(
                        title = release,
                        selected = state.activeUserProfile == null &&
                                state.activeBuiltinProfile == release,
                        onClick = { actions.onSelectBuiltinProfile(release) },
                        modifier = Modifier.preferencePageItem(),
                    )
                }
            }
            item(key = "bottom-space") {
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun BuiltinProfileRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ProfileCard(modifier = modifier.fillMaxWidth()) {
        ProfileRadio(
            title = title,
            selected = selected,
            onClick = onClick,
        )
    }
}

/** Tree editor for every numeric leaf of the resolved profile. */
@Composable
internal fun AdvancedOverrideScreen(
    state: GhostlockUiState,
    actions: GhostlockActions,
) {
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    ProfilePageContent(title = stringResource(R.string.debug_profile_override), onBack = actions::onCloseAdvancedOverrides) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = pageContentPadding(
                paddingValues, top = 0.dp, bottom = 0.dp, horizontalMin = 0.dp,
            ),
        ) {
            item(key = "top-space") { Spacer(Modifier.height(12.dp)) }
            item(key = "warning") {
                ProfileHintBanner(
                    text = stringResource(R.string.debug_profile_override_warning),
                    warning = true,
                    modifier = Modifier.preferencePageItem(),
                )
            }
            item(key = "route") {
                ProfileCard(modifier = Modifier.preferencePageItem()) {
                    Column {
                        ProfileChoice(
                            title = stringResource(R.string.route_label),
                            items = (listOf(stringResource(R.string.route_auto)) + ProfileConfig.Routes),
                            selectedIndex = ProfileConfig.Routes.indexOf(state.profileRoute) + 1,
                            onSelectedIndexChange = actions::onRouteChanged,
                        )
                        ProfileChoice(
                            title = stringResource(R.string.fallback_label),
                            items = (listOf(stringResource(R.string.fallback_none)) + ProfileConfig.Routes),
                            selectedIndex = ProfileConfig.Routes.indexOf(state.profileFallback) + 1,
                            onSelectedIndexChange = actions::onFallbackChanged,
                        )
                    }
                }
            }
            item(key = "release") {
                val source = buildList {
                    add(
                        stringResource(
                            R.string.loaded_profile,
                            state.activeBuiltinProfile ?: state.profileOverrideRelease,
                        ),
                    )
                    if (state.activeBuiltinProfile != null) {
                        add(stringResource(R.string.target_kernel, state.profileOverrideRelease))
                    }
                    state.activeUserProfile?.let {
                        add(stringResource(R.string.loaded_user_profile, it))
                    }
                }.joinToString("\n")
                ProfileHintBanner(
                    text = source,
                    warning = state.activeBuiltinProfile != null,
                    modifier = Modifier.preferencePageItem(),
                )
            }
            item(key = "tree") {
                Column {
                    ProfileTree(
                        nodes = state.profileOverrideRoots,
                        depth = 0,
                        editing = state.profileOverrideEditing,
                        invalidPaths = state.profileInvalidPaths,
                        expanded = expanded,
                        onToggle = { path, value -> expanded[path] = value },
                        onValueChange = actions::onProfileOverrideChanged,
                    )
                }
            }
            item(key = "actions") {
                ProfileAction(
                    text = stringResource(R.string.profile_revert),
                    onClick = actions::onRevertProfileEdits,
                    modifier = Modifier.preferencePageItem(),
                )
            }
            item(key = "bottom-space") {
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** Parent/child tree with collapsible groups and highlighted overrides. */
@Composable
private fun ProfileTree(
    nodes: List<ProfileFieldNode>,
    depth: Int,
    editing: Map<String, String>,
    invalidPaths: Set<String>,
    expanded: MutableMap<String, Boolean>,
    onToggle: (String, Boolean) -> Unit,
    onValueChange: (String, String) -> Unit,
) {
    nodes.forEach { node ->
        if (node.isGroup) {
            val isExpanded = expanded[node.path] ?: false
            val arrowRotation by animateFloatAsState(
                targetValue = if (isExpanded) 90f else 0f,
                label = "group-arrow",
            )
            Column {
                ProfileCard(
                    modifier = Modifier.profileTreeItem(depth),
                    onClick = { onToggle(node.path, !isExpanded) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = node.name,
                            modifier = Modifier.weight(1f),
                            fontSize = if (depth == 0) 17.sp else 15.sp,
                            fontWeight = if (node.overridden) FontWeight.Bold
                            else FontWeight.SemiBold,
                            color = if (node.overridden) OverrideHighlight
                            else MaterialTheme.colorScheme.onSurface,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(18.dp)
                                .rotate(arrowRotation),
                        )
                    }
                }
                AnimatedVisibility(
                    visible = isExpanded,
                    enter = expandVertically(),
                    exit = shrinkVertically(),
                ) {
                    Column {
                        ProfileTree(
                            nodes = node.children,
                            depth = depth + 1,
                            editing = editing,
                            invalidPaths = invalidPaths,
                            expanded = expanded,
                            onToggle = onToggle,
                            onValueChange = onValueChange,
                        )
                    }
                }
            }
        } else {
            val text = editing[node.path].orEmpty()
            val invalid = isFieldInputInvalid(text) || node.path in invalidPaths
            ProfileNumberField(
                value = text,
                onValueChange = { value -> onValueChange(node.path, value) },
                label = fieldLabel(node.path, node.name),
                invalid = invalid,
                overridden = node.overridden,
                modifier = Modifier.profileTreeItem(depth),
                singleLine = true,
            )
        }
    }
}


/** The PhantomSU host owns the app bar and insets; only standalone callers need a shell. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfilePageContent(
    title: String,
    onBack: () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    if (LocalPhantomPage.current == PhantomPage.Profile) {
        content(PaddingValues(0.dp))
    } else {
        Scaffold(
            topBar = {
                TopAppBar(title = { Text(title) }, navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back))
                    }
                })
            },
            content = content,
        )
    }
}

@Composable
private fun ProfileCard(
    modifier: Modifier = Modifier,
    insideMargin: PaddingValues = PaddingValues(0.dp),
    colors: CardColors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(24.dp),
        colors = colors,
    ) { Column(Modifier.padding(insideMargin)) { content() } }
}

@Composable
internal fun ProfileLink(
    title: String,
    onClick: () -> Unit,
    summary: String? = null,
    enabled: Boolean = true,
    endActions: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            if (!summary.isNullOrBlank()) Text(summary, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        endActions()
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ProfileSwitch(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    summary: String? = null,
    enabled: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (!summary.isNullOrBlank()) Text(summary, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
internal fun ProfileChoice(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    summary: String? = null,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        ProfileLink(title, { expanded = true }, summary ?: items.getOrNull(selectedIndex),
            enabled = enabled && items.isNotEmpty())
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEachIndexed { index, item ->
                DropdownMenuItem(text = { Text(item) }, onClick = {
                    expanded = false
                    onSelectedIndexChange(index)
                }, trailingIcon = {
                    if (index == selectedIndex) Icon(Icons.Outlined.Check, null)
                })
            }
        }
    }
}

@Composable
private fun ProfileRadio(title: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        RadioButton(selected = selected, onClick = null)
    }
}

@Composable
private fun ProfileSectionTitle(text: String) {
    Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ProfileAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
) {
    if (primary) Button(onClick = onClick, modifier = modifier, enabled = enabled) { Text(text) }
    else OutlinedButton(onClick = onClick, modifier = modifier, enabled = enabled) { Text(text) }
}

@Composable
private fun ProfileNumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    invalid: Boolean,
    overridden: Boolean,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
) {
    OutlinedTextField(
        value = value, onValueChange = onValueChange, modifier = modifier,
        label = { Text(label) }, singleLine = singleLine, isError = invalid,
        colors = if (overridden && !invalid) OutlinedTextFieldDefaults.colors(
            focusedLabelColor = OverrideHighlight, unfocusedLabelColor = OverrideHighlight,
        ) else OutlinedTextFieldDefaults.colors(),
    )
}

@Composable
private fun MaterialExecutionEditor(state: GhostlockUiState, actions: GhostlockActions, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.executionFields.forEach { field ->
            val text = state.executionEditing[field.path] ?: field.value.toString()
            ProfileNumberField(
                value = text,
                onValueChange = { actions.onExecutionFieldChanged(field.path, it) },
                label = fieldLabel(field.path, field.path.substringAfterLast('.')),
                invalid = isFieldInputInvalid(text) || field.path in state.profileInvalidPaths,
                overridden = field.overridden,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ProfileConfirmDialog(
    show: Boolean,
    title: String,
    summary: String?,
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (show) AlertDialog(
        onDismissRequest = onDismissRequest, title = { Text(title) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (summary != null) Text(summary)
            content()
        } },
        confirmButton = {},
    )
}
