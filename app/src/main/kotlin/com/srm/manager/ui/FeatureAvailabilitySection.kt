package com.srm.manager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostlock.app.ui.PhantomGroup
import com.srm.manager.data.FeatureAvailability

@Composable
private fun featureLabel(feature: FeatureAvailability): String = stringResource(
    when (feature) {
        FeatureAvailability.ROOT_GRANT -> com.ghostlock.app.R.string.mgr_feature_root_grant
        FeatureAvailability.MODULE_MANAGEMENT -> com.ghostlock.app.R.string.mgr_feature_module_management
        FeatureAvailability.MODULE_SERVICE_RELOAD -> com.ghostlock.app.R.string.mgr_feature_module_service_reload
        FeatureAvailability.WEBUI_DOWNLOAD -> com.ghostlock.app.R.string.mgr_feature_webui_download
        FeatureAvailability.ROOT_PROFILES -> com.ghostlock.app.R.string.mgr_feature_root_profiles
        FeatureAvailability.KERNEL_PROFILES -> com.ghostlock.app.R.string.mgr_feature_kernel_profiles
        FeatureAvailability.LIVE_SELINUX_POLICY -> com.ghostlock.app.R.string.mgr_feature_live_selinux
        FeatureAvailability.KERNEL_FEATURES -> com.ghostlock.app.R.string.mgr_feature_kernel_controls
        FeatureAvailability.SECONDARY_USERS -> com.ghostlock.app.R.string.mgr_feature_secondary_users
        FeatureAvailability.USERSPACE_REBOOT -> com.ghostlock.app.R.string.mgr_feature_userspace_reboot
    },
)

@Composable
private fun featureDetail(feature: FeatureAvailability): String = stringResource(
    when (feature) {
        FeatureAvailability.ROOT_GRANT -> com.ghostlock.app.R.string.mgr_feature_root_grant_detail
        FeatureAvailability.MODULE_MANAGEMENT -> com.ghostlock.app.R.string.mgr_feature_module_management_detail
        FeatureAvailability.MODULE_SERVICE_RELOAD -> com.ghostlock.app.R.string.mgr_feature_module_service_reload_detail
        FeatureAvailability.WEBUI_DOWNLOAD -> com.ghostlock.app.R.string.mgr_feature_webui_download_detail
        FeatureAvailability.ROOT_PROFILES -> com.ghostlock.app.R.string.mgr_feature_root_profiles_detail
        FeatureAvailability.KERNEL_PROFILES -> com.ghostlock.app.R.string.mgr_feature_kernel_profiles_detail
        FeatureAvailability.LIVE_SELINUX_POLICY -> com.ghostlock.app.R.string.mgr_feature_live_selinux_detail
        FeatureAvailability.KERNEL_FEATURES -> com.ghostlock.app.R.string.mgr_feature_kernel_controls_detail
        FeatureAvailability.SECONDARY_USERS -> com.ghostlock.app.R.string.mgr_feature_secondary_users_detail
        FeatureAvailability.USERSPACE_REBOOT -> com.ghostlock.app.R.string.mgr_feature_userspace_reboot_detail
    },
)

/**
 * Reports which Manager features work on this device and which need kernel
 * support. Unsupported rows stay visible and are never simulated.
 */
@Composable
internal fun FeatureAvailabilitySection(modifier: Modifier = Modifier) {
    PhantomGroup(stringResource(com.ghostlock.app.R.string.mgr_feature_availability_title)) {
        Text(
            stringResource(com.ghostlock.app.R.string.mgr_feature_availability_desc),
            modifier = modifier,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FeatureAvailability.entries.forEach { feature ->
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            featureLabel(feature),
                            modifier = Modifier.weight(1f),
                            fontWeight = FontWeight.Medium,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(
                                if (feature.supported) com.ghostlock.app.R.string.mgr_feature_supported
                                else com.ghostlock.app.R.string.mgr_feature_unsupported,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (feature.supported) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        featureDetail(feature),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
