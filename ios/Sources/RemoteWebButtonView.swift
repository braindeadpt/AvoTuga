import SwiftUI

/// A home button that opens a web page in full screen on the phone.
struct RemoteWebButtonView: View {
    @EnvironmentObject var remote: RemoteStore
    @Environment(\.dismiss) private var dismiss
    @State private var url = "https://"
    @State private var label = ""

    private var valid: Bool { RemoteRules.isHTTPS(url) && !RemoteRules.buttonLabel(label).isEmpty }

    var body: some View {
        Form {
            Section {
                TextField("https://www.rtve.es/play/radio/", text: $url)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                TextField("NOMBRE DEL BOTÓN", text: $label)
                    .textInputAutocapitalization(.characters)
                    .onChange(of: label) { _, new in
                        let fixed = RemoteRules.typedButtonLabel(new)
                        if fixed != new { label = fixed }
                    }
            } footer: {
                Text("Só ligações seguras (https). No telemóvel abre em ecrã inteiro com um botão gigante para voltar ao início. Cabem 4 botões próprios.")
            }
        }
        .navigationTitle("Botón con enlace web")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
            ToolbarItem(placement: .confirmationAction) {
                Button("Pôr") {
                    let target = url.trimmingCharacters(in: .whitespacesAndNewlines)
                    // No drawing: her phone draws every family web button with the same picture, and
                    // emoji never go on her tiles (spec §5.3, graft A5).
                    Task { if await remote.send(.addButton, target: target, label: RemoteRules.buttonLabel(label), args: "{}") { dismiss() } }
                }
                .disabled(!valid || remote.isSending)
            }
        }
    }
}
