import AVFoundation
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers
import Vision
import VisionKit

/// The ways to add a subscription or nodes. Each ends in the text to import.
struct AddSheet: View {
    let onContent: (String) -> Void

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var link: Route?
    @State private var scanning = false
    @State private var choosing = false

    /// Larger files are not subscriptions.
    private static let limit = 8 * 1024 * 1024

    var body: some View {
        NavigationStack {
            List {
                // The system's button reads the clipboard without asking again.
                HStack {
                    RowSymbol("doc.on.clipboard")
                    RowText(title: L10n.importClipboard, detail: L10n.importClipboardDesc)
                    Spacer()
                    PasteButton(payloadType: String.self) { items in
                        finish(items.joined(separator: "\n"))
                    }
                    .labelStyle(.iconOnly)
                }
                LinkRow(title: L10n.importLink, detail: L10n.importLinkDesc, symbol: "link") {
                    link = .subscription(id: nil, url: "", name: "")
                }
                LinkRow(title: L10n.importScan, symbol: "qrcode.viewfinder") { scanning = true }
                LinkRow(title: L10n.importFile, detail: L10n.importFileDesc, symbol: "folder") { choosing = true }
            }
            .navigationTitle(L10n.importTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } } }
        }
        .showsMessages()
        .sheet(item: $link, onDismiss: { dismiss() }) { route in NavigationStack { PageView(route: route) } }
        .sheet(isPresented: $scanning) { ScanSheet(onCode: finish) }
        .fileImporter(isPresented: $choosing, allowedContentTypes: [.item]) { result in
            guard case let .success(file) = result else { return }
            guard file.startAccessingSecurityScopedResource() else { return engine.show(L10n.errorContent, isError: true) }
            defer { file.stopAccessingSecurityScopedResource() }
            if let data = try? Data(contentsOf: file), data.count <= Self.limit {
                finish(String(decoding: data, as: UTF8.self))
            } else {
                engine.show(L10n.errorContent, isError: true)
            }
        }
    }

    private func finish(_ text: String) {
        dismiss()
        // One sheet has to be gone before the next one can come.
        Task {
            try? await Task.sleep(for: .milliseconds(500))
            onContent(text)
        }
    }
}

/// Says what was recognised and lets the user decide.
struct ImportSheet: View {
    let text: String

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @State private var preview: ImportPreview?

    var body: some View {
        NavigationStack {
            SwiftUI.Group {
                switch preview {
                case nil: ProgressView()
                case let .subscription(url, name): SubscriptionEditor(id: nil, url: url, name: name)
                case let .nodes(count, skipped, names): nodes(Int(count), Int(skipped), names)
                case .unrecognized:
                    ContentUnavailableView(L10n.importUnrecognized, systemImage: "questionmark.circle")
                        .toolbar { cancel }
                }
            }
            .task {
                let text = self.text
                preview = try? await engine.call { $0.inspectImport(text: text) }
            }
        }
        .showsMessages()
    }

    private var cancel: some ToolbarContent {
        ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } }
    }

    private func nodes(_ count: Int, _ skipped: Int, _ names: [String]) -> some View {
        List {
            Section {
                ForEach(Array(names.prefix(6).enumerated()), id: \.offset) { Text($0.element) }
                if count > 6 { Text("…").foregroundStyle(.secondary) }
            } footer: {
                if skipped > 0 { Text(L10n.importSkipped(skipped)).foregroundStyle(Color.signalPoor) }
            }
            Section {
                Button(L10n.importAsLocal) { add { _ = try $0.addNodes(text: $1) } }
                if count > 1 {
                    Button(L10n.importAsSubscription) {
                        let draft = SubscriptionDraft(name: L10n.nodesLocal, autoUpdate: false, route: .auto)
                        add { _ = try $0.saveSubscription(draft: draft, content: $1) }
                    }
                }
            }
        }
        .navigationTitle(L10n.importFoundNodes(count))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { cancel }
    }

    private func add(_ body: @escaping @Sendable (BoxPilot, String) throws -> Void) {
        let text = self.text
        Task {
            if await engine.attempt({ try body($0, text) }) != nil {
                engine.show(L10n.importDone)
                dismiss()
            }
        }
    }
}

/// The camera, or a picture of a code from the photo library.
private struct ScanSheet: View {
    let onCode: (String) -> Void

    @Environment(EngineClient.self) private var engine
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var photo: PhotosPickerItem?
    @State private var isAllowed = AVCaptureDevice.authorizationStatus(for: .video) == .authorized

    var body: some View {
        NavigationStack {
            SwiftUI.Group {
                if DataScannerViewController.isSupported, isAllowed {
                    Scanner { code in
                        dismiss()
                        onCode(code)
                    }
                    .ignoresSafeArea(edges: .bottom)
                    .overlay(alignment: .bottom) {
                        Text(L10n.scanHint)
                            .padding(Space.md)
                            .background(.regularMaterial, in: .capsule)
                            .padding(.bottom, Space.xl)
                    }
                } else {
                    ContentUnavailableView {
                        Label(L10n.scanPermission, systemImage: "qrcode.viewfinder")
                    } actions: {
                        Button(L10n.actionOpenSettings) {
                            if let settings = URL(string: UIApplication.openSettingsURLString) { openURL(settings) }
                        }
                    }
                }
            }
            .navigationTitle(L10n.scanTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L10n.actionCancel) { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) {
                    PhotosPicker(selection: $photo, matching: .images) { Label(L10n.scanFromImage, systemImage: "photo") }
                }
            }
            .onChange(of: photo) { _, item in
                guard let item else { return }
                Task { await read(item) }
            }
        }
        .showsMessages()
        .task {
            if !isAllowed { isAllowed = await AVCaptureDevice.requestAccess(for: .video) }
        }
    }

    private func read(_ item: PhotosPickerItem) async {
        photo = nil
        let data = try? await item.loadTransferable(type: Data.self)
        let code = await Task.detached { data.flatMap(Self.code) }.value
        if let code {
            dismiss()
            onCode(code)
        } else {
            engine.show(L10n.scanNoCode, isError: true)
        }
    }

    private nonisolated static func code(_ image: Data) -> String? {
        let request = VNDetectBarcodesRequest()
        request.symbologies = [.qr]
        try? VNImageRequestHandler(data: image).perform([request])
        return request.results?.first?.payloadStringValue
    }
}

private struct Scanner: UIViewControllerRepresentable {
    let onCode: (String) -> Void

    func makeUIViewController(context: Context) -> DataScannerViewController {
        let scanner = DataScannerViewController(recognizedDataTypes: [.barcode(symbologies: [.qr])], isHighlightingEnabled: true)
        scanner.delegate = context.coordinator
        return scanner
    }

    func updateUIViewController(_ scanner: DataScannerViewController, context: Context) {
        try? scanner.startScanning()
    }

    static func dismantleUIViewController(_ scanner: DataScannerViewController, coordinator: Coordinator) {
        scanner.stopScanning()
    }

    func makeCoordinator() -> Coordinator { Coordinator(onCode: onCode) }

    final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        private let onCode: (String) -> Void
        private var isDone = false

        init(onCode: @escaping (String) -> Void) {
            self.onCode = onCode
        }

        func dataScanner(_ scanner: DataScannerViewController, didAdd added: [RecognizedItem], allItems: [RecognizedItem]) {
            for case let .barcode(code) in added {
                guard !isDone, let text = code.payloadStringValue, !text.isEmpty else { continue }
                isDone = true
                onCode(text)
            }
        }
    }
}
