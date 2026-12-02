import Foundation

/// iOS boundary only. It must not claim that the current device actually ran the selected backend.
enum AppleNativeInferencePlan {
    enum Workload {
        case autoregressiveTranslation
        case dynamicCodePredictor
        case fixedShapeSubgraph(String)
    }

    struct DeviceCapabilities {
        let metal: Bool
        /// Exact subgraph/shape identities measured and admitted by a future device capability probe.
        let qualifiedANESubgraphs: Set<String>
    }

    static func candidates(
        for workload: Workload,
        device: DeviceCapabilities,
        contract: HyMt3Contract
    ) -> [HyMt3Contract.VariantID] {
        var planned: [HyMt3Contract.VariantID] = []
        if case let .fixedShapeSubgraph(identity) = workload,
           device.qualifiedANESubgraphs.contains(identity),
           contract.variants[.coreMLANE] != nil {
            planned.append(.coreMLANE)
        }
        if device.metal && contract.variants[.mlx] != nil { planned.append(.mlx) }
        return planned
    }
}
