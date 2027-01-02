package com.srm.manager.ui

import android.app.KeyguardManager
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Wakes an idle physical device before Compose rules launch their activity.
 * It never changes credentials or app data. If the device stays locked, the
 * failure names the exact prerequisite instead of hiding it behind a Compose
 * hierarchy error.
 */
internal class DeviceReadyRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val context = instrumentation.targetContext
            val power = context.getSystemService(PowerManager::class.java)
            if (power != null && !power.isInteractive) {
                runCatching {
                    ParcelFileDescriptor.AutoCloseInputStream(
                        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP"),
                    ).use { it.readBytes() }
                }
                waitUntil(5_000) { power.isInteractive }
            }
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            if (keyguard?.isKeyguardLocked == true) {
                runCatching {
                    ParcelFileDescriptor.AutoCloseInputStream(
                        instrumentation.uiAutomation.executeShellCommand("wm dismiss-keyguard"),
                    ).use { it.readBytes() }
                }
                waitUntil(5_000) { !keyguard.isKeyguardLocked }
            }
            if (power != null && !power.isInteractive) {
                throw AssertionError(
                    "Device screen did not wake. Run 'adb shell input keyevent KEYCODE_WAKEUP' and retry.",
                )
            }
            if (keyguard?.isKeyguardLocked == true) {
                throw AssertionError(
                    "Device keyguard is still locked. Unlock the device without changing credentials and retry.",
                )
            }
            base.evaluate()
        }
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (!condition() && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(50)
        }
    }
}
