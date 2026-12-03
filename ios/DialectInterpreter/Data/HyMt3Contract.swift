import Foundation
import CoreFoundation

/// Read-only draft Hy-MT3 metadata. This does not activate an inference engine.
struct HyMt3Contract {
    enum VariantID: String, CaseIterable {
        case mlx = "ios-mlx"
        case coreMLANE = "ios-coreml-ane"
        case qnnHTP = "android-qnn-htp"
        case neuroPilot = "android-neuropilot"
        case gpuFallback = "android-gpu-fallback"

        var attributes: (platform: String, chip: String, format: String, execution: String) {
            switch self {
            case .mlx: return ("ios", "apple", "mlx", "metal")
            case .coreMLANE: return ("ios", "apple", "coreml-mlpackage", "fixed-shape-only")
            case .qnnHTP: return ("android", "qualcomm", "qnn-context-binary", "htp")
            case .neuroPilot: return ("android", "mediatek", "neuropilot-dla", "apu")
            case .gpuFallback: return ("android", "android-arm64", "gpu-runtime-bundle", "opencl-or-vulkan")
            }
        }
    }

    struct Prompt {
        let chatTemplate: String
        let addGenerationPrompt: Bool
        let englishPrefix: String
        let chinesePrefix: String
    }

    struct Sampling: Equatable {
        let temperature: Double
        let topP: Double
        let topK: Int
        let repetitionPenalty: Double
    }

    struct Message {
        let role: String
        let content: String
    }

    struct LanguageNames {
        let english: String
        let chinese: String
    }

    let variants: [VariantID: [String]]
    let prompt: Prompt
    let sampling: Sampling
    let upstreamLanguages: [String: LanguageNames]
    private static let target = "{targetLanguage}"

    /// The platform tokenizer renders this one message using the pinned Jinja template.
    func userMessage(_ text: String, targetLanguage: String, chineseInstruction: Bool = false) throws -> Message {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              let names = upstreamLanguages[targetLanguage] else {
            try PackageVerifier.ManifestError.fail("Hy-MT3 prompt needs nonblank text and a known language identifier")
        }
        let prefix = chineseInstruction ? prompt.chinesePrefix : prompt.englishPrefix
        let name = chineseInstruction ? names.chinese : names.english
        return Message(role: "user", content: prefix.replacingOccurrences(of: Self.target, with: name) + text)
    }

    static func parse(_ root: [String: Any], filePaths: Set<String>) throws -> Self? {
        guard let runtime = root["runtime"] as? [String: Any] else { return nil }
        guard root["nativeInference"] != nil || (runtime["backend"] as? String) == "native-routing" else { return nil }
        guard (root["packageId"] as? String) == "mt", (root["status"] as? String) == "draft",
              (runtime["backend"] as? String) == "native-routing", (runtime["apiContractVersion"] as? String) == "hymt3-1",
              let source = root["source"] as? [String: Any],
              (source["repoId"] as? String) == "tencent/Hy-MT3-1.8B",
              (source["upstreamModelId"] as? String) == "tencent/Hy-MT3-1.8B", source["revision"] is String,
              (source["licenseSource"] as? String) == "Apache-2.0 (LICENSE in upstream repository)",
              ["archive", "transform", "build"].allSatisfy({ source[$0] == nil }),
              let caps = root["capabilities"] as? [String: Any], (caps["modes"] as? [String]) == ["translate"],
              (caps["languages"] as? [String])?.isEmpty == true, let verification = caps["verification"] as? [String: String],
              verification.values.allSatisfy({ $0 == "unverified" }) else {
            try PackageVerifier.ManifestError.fail("Native Hy-MT3 requires a separate unverified draft package")
        }

        func obj(_ value: Any?, keys: Set<String>) throws -> [String: Any] {
            guard let result = value as? [String: Any], Set(result.keys) == keys else {
                try PackageVerifier.ManifestError.fail("Unexpected Hy-MT3 fields")
            }
            return result
        }
        let data = try obj(root["nativeInference"], keys: ["variants", "prompt", "sampling", "upstreamLanguages"])
        guard let rows = data["variants"] as? [[String: Any]], !rows.isEmpty else { try PackageVerifier.ManifestError.fail("Missing native variants") }
        let platforms = (runtime["targetPlatforms"] as? [[String: Any]] ?? []).compactMap { $0["platform"] as? String }
        var variants: [VariantID: [String]] = [:]
        for raw in rows {
            let row = try obj(raw, keys: ["id", "platform", "chip", "format", "execution", "artifactPaths"])
            guard let key = row["id"] as? String, let id = VariantID(rawValue: key), variants[id] == nil else {
                try PackageVerifier.ManifestError.fail("Unknown or duplicate native variant")
            }
            let a = id.attributes
            guard (row["platform"] as? String) == a.platform, (row["chip"] as? String) == a.chip,
                  (row["format"] as? String) == a.format, (row["execution"] as? String) == a.execution,
                  platforms.contains(a.platform), let paths = row["artifactPaths"] as? [String],
                  Set(paths).count == paths.count, Set(paths).isSubset(of: filePaths) else {
                try PackageVerifier.ManifestError.fail("Mismatched native variant or undeclared artifact")
            }
            variants[id] = paths
        }

        let p = try obj(data["prompt"], keys: ["role", "languageNames", "chatTemplate", "addGenerationPrompt", "englishPrefix", "chinesePrefix"])
        guard (p["role"] as? String) == "user", (p["languageNames"] as? String) == "full",
              let template = p["chatTemplate"] as? String, template == "chat_template.jinja",
              let flag = p["addGenerationPrompt"] as? NSNumber, CFGetTypeID(flag) == CFBooleanGetTypeID(), flag.boolValue,
              let english = p["englishPrefix"] as? String, let chinese = p["chinesePrefix"] as? String,
              [english, chinese].allSatisfy({ $0.components(separatedBy: Self.target).count == 2 && $0.hasSuffix("\n") }) else {
            try PackageVerifier.ManifestError.fail("Invalid Hy-MT3 prompt")
        }

        let settings = try obj(data["sampling"], keys: ["temperature", "topP", "topK", "repetitionPenalty"])
        func number(_ key: String) throws -> NSNumber {
            guard let n = settings[key] as? NSNumber, CFGetTypeID(n) != CFBooleanGetTypeID() else {
                try PackageVerifier.ManifestError.fail("Invalid Hy-MT3 sampling value")
            }
            return n
        }
        let temperature = try number("temperature")
        let topP = try number("topP")
        let topK = try number("topK")
        let repetitionPenalty = try number("repetitionPenalty")
        guard temperature.doubleValue == 0.7, topP.doubleValue == 0.6, topK.doubleValue == 20,
              !["d", "f"].contains(String(cString: topK.objCType)),
              repetitionPenalty.doubleValue == 1.05 else { try PackageVerifier.ManifestError.fail("Invalid Hy-MT3 sampling defaults") }
        let sampling = Sampling(temperature: temperature.doubleValue, topP: topP.doubleValue, topK: topK.intValue,
                                repetitionPenalty: repetitionPenalty.doubleValue)

        guard let rawLanguages = data["upstreamLanguages"] as? [String: Any], rawLanguages.count == 102 else {
            try PackageVerifier.ManifestError.fail("Hy-MT3 lists 102 upstream languages")
        }
        var languages: [String: LanguageNames] = [:]
        for (code, value) in rawLanguages {
            let names = try obj(value, keys: ["english", "chinese"])
            guard code.range(of: "^[a-z]{2,3}(?:-[A-Za-z]{2,4})?$", options: .regularExpression) != nil,
                  let en = names["english"] as? String, let zh = names["chinese"] as? String,
                  [en, zh].allSatisfy({ !$0.isEmpty && $0 != code && $0 == $0.trimmingCharacters(in: .whitespacesAndNewlines)
                      && !$0.contains("\n") && !$0.contains("\r") }) else {
                try PackageVerifier.ManifestError.fail("Invalid upstream full language names")
            }
            languages[code] = LanguageNames(english: en, chinese: zh)
        }
        return Self(variants: variants, prompt: Prompt(chatTemplate: template, addGenerationPrompt: flag.boolValue,
            englishPrefix: english, chinesePrefix: chinese), sampling: sampling, upstreamLanguages: languages)
    }
}
