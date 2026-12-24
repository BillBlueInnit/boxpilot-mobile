import CoreImage.CIFilterBuiltins
import SwiftUI

/// The links of nodes: as text, and as a QR code while there is only one.
struct SharePage: View {
    let keys: [String]

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var link: String?

    var body: some View {
        ScrollView {
            VStack(spacing: Space.lg) {
                if keys.count == 1, let link, let image = Self.code(link) {
                    Image(uiImage: image)
                        .interpolation(.none)
                        .resizable()
                        .scaledToFit()
                        .padding(Space.lg)
                        // Scanners need dark on light, also in dark mode.
                        .background(.white, in: .rect(cornerRadius: Space.corner))
                        .frame(maxWidth: 320)
                        .accessibilityLabel(L10n.nodesShareQr)
                }
                Text(L10n.nodesShareWarning).font(.footnote).foregroundStyle(.secondary)
                if let link {
                    Button(L10n.nodesCopyLink, systemImage: "doc.on.doc") {
                        UIPasteboard.general.string = link
                        engine.show(L10n.copied)
                    }
                    .buttonStyle(.bordered)
                    ShareLink(item: link) { Label(L10n.actionShare, systemImage: "square.and.arrow.up") }
                        .buttonStyle(.borderedProminent)
                }
            }
            .padding(Space.xl)
            .frame(maxWidth: .infinity)
        }
        .navigationTitle(keys.count == 1 ? engine.nodesByKey[keys[0]]?.title ?? "" : L10n.countNodes(keys.count))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.actionDone) { dismiss() } } }
        .task {
            let keys = self.keys
            link = await engine.attempt { try $0.shareNodes(keys: keys) }?.text
            if link == nil { dismiss() }
        }
    }

    private static func code(_ text: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage,
              let image = CIContext().createCGImage(output, from: output.extent)
        else { return nil }
        return UIImage(cgImage: image)
    }
}
