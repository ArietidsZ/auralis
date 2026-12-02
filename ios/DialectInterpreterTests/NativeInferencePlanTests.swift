import Testing
import Foundation
@testable import DialectInterpreter

@MainActor
struct NativeInferencePlanTests {
    @Test func draftMetadataAndPrompt() throws {
        let data = try SharedContracts.manifestData(packageId: "mt-hymt3")
        let manifest = try PackageVerifier.decodeManifest(data, packageId: "mt")
        let contract = try #require(manifest.nativeInference)
        #expect(manifest.isDraft)
        #expect(manifest.files.isEmpty)
        #expect(contract.upstreamLanguages.count == 102)
        #expect(contract.prompt.chatTemplate == "chat_template.jinja")
        #expect(contract.sampling.topK == 20)
        let message = try contract.userMessage("你好", targetLanguage: "en")
        #expect(message.role == "user")
        #expect(message.content == "Translate the following text into English. Output only the translation:\n你好")
        let cantonese = try contract.userMessage("你好", targetLanguage: "yue", chineseInstruction: true)
        #expect(cantonese.content == "将以下文本翻译为粤语，只输出译文：\n你好")

        let json = try #require(String(data: data, encoding: .utf8))
        for mutated in [
            json.replacingOccurrences(of: "\"fixed-shape-only\"", with: "\"dynamic\""),
            json.replacingOccurrences(of: "\"unverified\"", with: "\"device-verified\""),
            json.replacingOccurrences(of: "\"topK\": 20", with: "\"topK\": \"20\""),
        ] {
            #expect(throws: PackageVerifier.ManifestError.self) {
                try PackageVerifier.decodeManifest(Data(mutated.utf8), packageId: "mt")
            }
        }
    }

    @Test func dynamicStageNeverRoutesThroughANE() throws {
        let candidate = try SharedContracts.manifestData(packageId: "mt-hymt3")
        let contract = try #require(PackageVerifier.decodeManifest(candidate, packageId: "mt").nativeInference)
        let device = AppleNativeInferencePlan.DeviceCapabilities(metal: true, qualifiedANESubgraphs: ["encoder/1x256"])
        #expect(AppleNativeInferencePlan.candidates(for: .dynamicCodePredictor, device: device, contract: contract) == [.mlx])
        #expect(AppleNativeInferencePlan.candidates(for: .autoregressiveTranslation, device: device, contract: contract) == [.mlx])
        #expect(AppleNativeInferencePlan.candidates(for: .fixedShapeSubgraph("encoder/1x256"),
            device: device, contract: contract) == [.coreMLANE, .mlx])
        #expect(AppleNativeInferencePlan.candidates(for: .fixedShapeSubgraph("encoder/1x257"),
            device: device, contract: contract) == [.mlx])
    }
}
