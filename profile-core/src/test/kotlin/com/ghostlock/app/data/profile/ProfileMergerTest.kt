package com.ghostlock.app.data.profile

import com.ghostlock.app.data.asValueMap
import com.ghostlock.app.data.valueMapOf
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileMergerTest {
    @Test
    fun `sparse route group is filled field-wise from the preset`() {
        val profile = valueMapOf(
            "execution" to valueMapOf(
                "routes" to valueMapOf(
                    "select_stack" to valueMapOf("enter_delay_us" to 1L),
                ),
            ),
        )
        val preset = valueMapOf("enter_delay_us" to 50000L, "timeout_us" to 200000L)
        ProfileMerger.fillRouteExecutionDefaults(profile, mapOf("select_stack" to preset))

        val group = profile["execution"].asValueMap()!!["routes"].asValueMap()!!
            .get("select_stack").asValueMap()!!
        assertEquals(1L, group["enter_delay_us"])   // explicit value preserved
        assertEquals(200000L, group["timeout_us"])  // missing field filled from preset
    }

    @Test
    fun `cpu pair outranks an imported selected_cpus`() {
        val imported = valueMapOf(
            "execution" to valueMapOf(
                "selected_cpus" to valueMapOf("main" to 7L, "consumer" to 8L),
            ),
        )
        val builtin = valueMapOf(
            "release" to "r",
            "kernel_major" to 6L,
            "execution" to valueMapOf(),
        )
        val resolved = ProfileMerger.resolveMerged(
            deviceRelease = "r",
            builtin = builtin,
            imported = imported,
            overrides = null,
            tuningExecution = null,
            pair = CpuPairView(3, 4),
            routePresets = emptyMap(),
        )
        val selected = resolved["execution"].asValueMap()!!["selected_cpus"].asValueMap()!!
        assertEquals(3L, selected["main"])
        assertEquals(4L, selected["consumer"])
    }

    @Test
    fun `kernel major 4 is accepted`() {
        val builtin = valueMapOf(
            "release" to "r",
            "kernel_major" to 4L,
            "execution" to valueMapOf(),
        )
        val resolved = ProfileMerger.resolveMerged(
            deviceRelease = "r",
            builtin = builtin,
            imported = null,
            overrides = null,
            tuningExecution = null,
            pair = CpuPairView(0, 1),
            routePresets = emptyMap(),
        )
        assertEquals(4L, resolved["kernel_major"])
    }

    @Test
    fun `reusing one tuning preset across profiles does not leak overrides`() {
        /* The exporter parses execution-tuning.conf once and merges every
         * profile against it; an override in an earlier profile must not
         * survive into the next merge. */
        val tuning = valueMapOf("execution" to valueMapOf("stages" to valueMapOf("w1_attempts" to 15L)))
        fun resolve(stages: Long?): Long? {
            val builtin = valueMapOf(
                "release" to "r",
                "kernel_major" to 6L,
            ).apply {
                if (stages != null) {
                    put("execution", valueMapOf("stages" to valueMapOf("w1_attempts" to stages)))
                }
            }
            val resolved = ProfileMerger.resolveMerged(
                deviceRelease = "r",
                builtin = builtin,
                imported = null,
                overrides = null,
                tuningExecution = tuning["execution"].asValueMap(),
                pair = CpuPairView(0, 1),
                routePresets = emptyMap(),
            )
            return resolved["execution"].asValueMap()!!
                .get("stages").asValueMap()!!["w1_attempts"] as Long?
        }
        assertEquals(25L, resolve(25L))
        assertEquals(15L, resolve(null))
    }
}
