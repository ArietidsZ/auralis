package com.dialect.interpreter.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** Draft model metadata only; this is not a runtime or an installed package. */
data class HyMt3Contract private constructor(
    val variants: Map<VariantId, Variant>,
    val prompt: Prompt,
    val sampling: Sampling,
    val upstreamLanguages: Map<String, LanguageNames>,
) {
    enum class VariantId(val key: String, val platform: String, val chip: String, val format: String, val execution: String) {
        IOS_MLX("ios-mlx", "ios", "apple", "mlx", "metal"),
        IOS_COREML_ANE("ios-coreml-ane", "ios", "apple", "coreml-mlpackage", "fixed-shape-only"),
        ANDROID_QNN_HTP("android-qnn-htp", "android", "qualcomm", "qnn-context-binary", "htp"),
        ANDROID_NEUROPILOT("android-neuropilot", "android", "mediatek", "neuropilot-dla", "apu"),
        ANDROID_GPU_FALLBACK("android-gpu-fallback", "android", "android-arm64", "gpu-runtime-bundle", "opencl-or-vulkan"),
    }

    data class Variant(val id: VariantId, val artifactPaths: List<String>)
    data class LanguageNames(val english: String, val chinese: String)
    data class Prompt(val chatTemplate: String, val addGenerationPrompt: Boolean, val englishPrefix: String, val chinesePrefix: String)
    data class Sampling(val temperature: Double, val topP: Double, val topK: Int, val repetitionPenalty: Double)
    data class Message(val role: String, val content: String)

    /** The backend supplies this message to its pinned tokenizer's Jinja chat template. */
    fun userMessage(text: String, targetLanguage: String, chineseInstruction: Boolean = false): Message {
        require(text.isNotBlank())
        val names = requireNotNull(upstreamLanguages[targetLanguage]) { "Unknown Hy-MT3 target language" }
        val prefix = if (chineseInstruction) prompt.chinesePrefix else prompt.englishPrefix
        val name = if (chineseInstruction) names.chinese else names.english
        return Message("user", prefix.replace(TARGET, name) + text)
    }

    companion object {
        private const val TARGET = "{targetLanguage}"
        private fun bad(message: String): Nothing = throw ModelManifests.ContractError("bad-value", message)
        private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonObject.fields(vararg keys: String): JsonObject {
            if (this.keys != keys.toSet()) bad("Unexpected Hy-MT3 fields")
            return this
        }
        private fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: bad("Missing $key object")

        internal fun parse(root: JsonObject, source: JsonObject, runtime: JsonObject, caps: JsonObject,
                           paths: Set<String>): HyMt3Contract {
            if (root["packageId"].str() != "mt" || root["status"].str() != "draft" ||
                runtime["backend"].str() != "native-routing" || runtime["apiContractVersion"].str() != "hymt3-1" ||
                source["repoId"].str() != "tencent/Hy-MT3-1.8B" || source["upstreamModelId"].str() != "tencent/Hy-MT3-1.8B" ||
                source["revision"].str() == null || source["licenseSource"].str() != "Apache-2.0 (LICENSE in upstream repository)" ||
                setOf("archive", "build", "transform").any { it in source } ||
                (caps["modes"] as? JsonArray)?.map { it.str() } != listOf("translate") ||
                (caps["languages"] as? JsonArray)?.isEmpty() != true ||
                caps.obj("verification").values.any { it.str() != "unverified" }) {
                bad("Native Hy-MT3 requires a separate unverified draft package")
            }
            val data = root.obj("nativeInference").fields("variants", "prompt", "sampling", "upstreamLanguages")
            val platforms = (runtime["targetPlatforms"] as? JsonArray).orEmpty().map { (it as? JsonObject)?.get("platform").str() }
            val variants = linkedMapOf<VariantId, Variant>()
            val rows = data["variants"] as? JsonArray ?: bad("Missing native variants")
            if (rows.isEmpty()) bad("Missing native variants")
            for (r in rows) {
                val row = (r as? JsonObject)?.fields("id", "platform", "chip", "format", "execution", "artifactPaths")
                    ?: bad("Invalid native variant")
                val id = VariantId.entries.firstOrNull { it.key == row["id"].str() } ?: bad("Unknown native variant")
                if (id in variants || row["platform"].str() != id.platform || row["chip"].str() != id.chip ||
                    row["format"].str() != id.format || row["execution"].str() != id.execution || id.platform !in platforms) {
                    bad("Duplicate or mismatched native variant")
                }
                val artifacts = (row["artifactPaths"] as? JsonArray)?.map { it.str() ?: bad("Invalid artifact reference") }
                    ?: bad("Invalid artifactPaths")
                if (artifacts.toSet().size != artifacts.size || artifacts.any { it !in paths }) bad("Invalid artifact reference")
                variants[id] = Variant(id, artifacts)
            }
            val p = data.obj("prompt").fields("role", "languageNames", "chatTemplate", "addGenerationPrompt", "englishPrefix", "chinesePrefix")
            val template = p["chatTemplate"].str()
            if (p["role"].str() != "user" || p["languageNames"].str() != "full" ||
                template != "chat_template.jinja" || p["addGenerationPrompt"] != JsonPrimitive(true)) bad("Invalid Hy-MT3 prompt")
            fun prefix(key: String): String {
                val value = p[key].str() ?: bad("Missing prompt prefix")
                val first = value.indexOf(TARGET)
                if (first < 0 || value.indexOf(TARGET, first + TARGET.length) != -1 || !value.endsWith("\n")) bad("Invalid prompt prefix")
                return value
            }
            val settings = data.obj("sampling").fields("temperature", "topP", "topK", "repetitionPenalty")
            fun numeric(key: String): JsonPrimitive =
                (settings[key] as? JsonPrimitive)?.takeUnless { it.isString } ?: bad("Invalid sampling value")
            val sampling = Sampling(numeric("temperature").doubleOrNull ?: bad("Missing temperature"),
                numeric("topP").doubleOrNull ?: bad("Missing topP"), numeric("topK").intOrNull ?: bad("Missing topK"),
                numeric("repetitionPenalty").doubleOrNull ?: bad("Missing repetitionPenalty"))
            if (sampling != Sampling(0.7, 0.6, 20, 1.05)) bad("Invalid Hy-MT3 sampling defaults")
            val languages = data.obj("upstreamLanguages")
            if (languages.size != 102) bad("Hy-MT3 lists 102 upstream languages")
            val names = languages.mapValues { (code, value) ->
                val row = (value as? JsonObject)?.fields("english", "chinese") ?: bad("Invalid language names")
                if (!Regex("^[a-z]{2,3}(?:-[A-Za-z]{2,4})?$").matches(code)) bad("Invalid language identifier")
                fun name(key: String): String = row[key].str()?.takeIf {
                    it.isNotBlank() && it.trim() == it && it != code && '\n' !in it && '\r' !in it
                } ?: bad("Invalid full language name")
                LanguageNames(name("english"), name("chinese"))
            }
            return HyMt3Contract(variants, Prompt(template, true, prefix("englishPrefix"), prefix("chinesePrefix")), sampling, names)
        }
    }
}
