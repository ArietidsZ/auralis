package com.dialect.interpreter.inference

import com.dialect.interpreter.data.HyMt3Contract
import com.dialect.interpreter.data.HyMt3Contract.VariantId

/**
 * Android boundary only. Future vendor adapters provide probe results and own loading/execution.
 * Returning a plan here does not mean that an SDK is linked or an artifact passed device gates.
 */
internal object AndroidNativeInferencePlan {
    enum class Chip { QUALCOMM, MEDIATEK, OTHER }
    enum class GpuApi { OPENCL, VULKAN }

    data class DeviceCapabilities(
        val chip: Chip,
        val qnnHtp: Boolean = false,
        val neuroPilot: Boolean = false,
        val gpuApis: Set<GpuApi> = emptySet(),
    )

    sealed interface Route {
        data object QnnHtp : Route
        data object NeuroPilot : Route
        data class Gpu(val api: GpuApi) : Route
    }

    /** A backend/module boundary with no SDK dependencies. Loading and runtime admission are separate. */
    fun candidates(device: DeviceCapabilities, contract: HyMt3Contract): List<Route> = buildList {
        when (device.chip) {
            Chip.QUALCOMM -> if (device.qnnHtp && VariantId.ANDROID_QNN_HTP in contract.variants) add(Route.QnnHtp)
            Chip.MEDIATEK -> if (device.neuroPilot && VariantId.ANDROID_NEUROPILOT in contract.variants) add(Route.NeuroPilot)
            Chip.OTHER -> Unit
        }
        if (VariantId.ANDROID_GPU_FALLBACK in contract.variants) {
            // Ordered candidate list, not a performance claim. Probe/measure before admitting an API.
            GpuApi.entries.filter { it in device.gpuApis }.forEach { add(Route.Gpu(it)) }
        }
    }
}
