package com.dialect.interpreter.inference

import com.dialect.interpreter.data.ModelManifests
import com.dialect.interpreter.inference.AndroidNativeInferencePlan.Chip
import com.dialect.interpreter.inference.AndroidNativeInferencePlan.DeviceCapabilities
import com.dialect.interpreter.inference.AndroidNativeInferencePlan.GpuApi
import com.dialect.interpreter.inference.AndroidNativeInferencePlan.Route
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeInferencePlanTest {
    private val json = generateSequence(File(System.getProperty("user.dir")!!)) { it.parentFile }
        .map { File(it, "shared/model-manifests/mt-hymt3.json") }
        .first { it.isFile }.readText()
    private val manifest = ModelManifests.parse(json)
    private val contract = requireNotNull(manifest.nativeInference)

    @Test fun draftMetadataAndPrompt() {
        assertNotNull(ModelManifests.validateForReady(manifest))
        assertEquals(102, contract.upstreamLanguages.size)
        assertEquals(20, contract.sampling.topK)
        assertEquals("chat_template.jinja", contract.prompt.chatTemplate)
        val message = contract.userMessage("你好", "en")
        assertEquals("user", message.role)
        assertEquals("Translate the following text into English. Output only the translation:\n你好", message.content)
        assertTrue(runCatching { contract.userMessage("text", "English") }.isFailure)
    }

    @Test fun rejectsMismatchedPlatformAndUnverifiedClaims() {
        for (mutated in listOf(
            json.replace("\"metal\"", "\"htp\""),
            json.replace("\"unverified\"", "\"device-verified\""),
            json.replace("\"topK\": 20", "\"topK\": \"20\""),
        )) {
            assertTrue(runCatching { ModelManifests.parse(mutated) }.exceptionOrNull() is ModelManifests.ContractError)
        }
    }

    @Test fun dispatchDoesNotCrossVendorsAndRetainsExplicitGpuAlternatives() {
        val both = setOf(GpuApi.VULKAN, GpuApi.OPENCL)
        assertEquals(listOf(Route.QnnHtp, Route.Gpu(GpuApi.OPENCL), Route.Gpu(GpuApi.VULKAN)),
            AndroidNativeInferencePlan.candidates(DeviceCapabilities(Chip.QUALCOMM, true, true, both), contract))
        assertEquals(listOf(Route.NeuroPilot),
            AndroidNativeInferencePlan.candidates(DeviceCapabilities(Chip.MEDIATEK, true, true), contract))
        assertEquals(listOf(Route.Gpu(GpuApi.VULKAN)),
            AndroidNativeInferencePlan.candidates(DeviceCapabilities(Chip.OTHER, true, true, setOf(GpuApi.VULKAN)), contract))
        assertTrue(AndroidNativeInferencePlan.candidates(DeviceCapabilities(Chip.QUALCOMM), contract).isEmpty())
    }
}
