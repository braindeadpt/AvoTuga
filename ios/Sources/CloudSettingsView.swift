import SwiftUI

struct CloudSettingsView: View {
    @EnvironmentObject var store: FamilyStore
    @Environment(\.dismiss) private var dismiss
    @State private var url = ""
    @State private var key = ""
    @State private var busy = false
    @State private var confirmReset = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    statusRow
                } footer: {
                    Text("A nuvem é a caixa de correio entre este iPhone e os telemóveis dos avós: aqui deixas contactos, remédios e ajustes, e o telemóvel apanha-os a cada \(FamilyStore.phoneSyncMinutes) minutos e deixa a bateria e a localização.")
                }

                Section("Supabase") {
                    TextField("https://xxxx.supabase.co", text: $url)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                    SecureField("Clave pública (anon)", text: $key)
                    Button {
                        busy = true
                        Task {
                            await store.saveCloudCredentials(url: url, key: key)
                            if case .ok = store.cloud { await store.refresh() }
                            busy = false
                        }
                    } label: {
                        HStack {
                            Text("Guardar y comprobar")
                            if busy { Spacer(); ProgressView() }
                        }
                    }
                    .disabled(busy || url.isEmpty || key.isEmpty)
                }

                if store.isCloudConfigured {
                    Section {
                        Button("Desconectar", role: .destructive) {
                            store.disconnectCloud()
                            url = ""
                            key = ""
                        }
                    }
                }

                Section {
                    Button("Voltar aos dados de exemplo", role: .destructive) { confirmReset = true }
                } footer: {
                    Text("Apaga deste iPhone os contactos, remédios, fotos e lugares que tenhas adicionado nos testes.")
                }
            }
            .navigationTitle("Ligação com os telemóveis")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Hecho") { dismiss() }
                }
            }
            .confirmationDialog("Apagar o que adicionaste nos testes?", isPresented: $confirmReset, titleVisibility: .visible) {
                Button("Apagar e voltar ao exemplo", role: .destructive) { store.resetToSample() }
            }
            .onAppear {
                url = store.supabaseUrl
                key = store.supabaseKey
            }
        }
    }

    @ViewBuilder private var statusRow: some View {
        switch store.cloud {
        case .notConfigured:
            Label {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Sin conectar").font(.headline)
                    Text("Todo lo que hagas se guarda solo en este iPhone.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            } icon: { Image(systemName: "icloud.slash").foregroundStyle(.orange) }
        case .untested:
            Label("Guardada, sin comprobar", systemImage: "icloud")
        case .ok(let at):
            Label {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Conectada").font(.headline)
                    Text("Comprobado \(Fmt.relative(at))").font(.footnote).foregroundStyle(.secondary)
                }
            } icon: { Image(systemName: "checkmark.icloud.fill").foregroundStyle(Brand.callGreen) }
        case .failed(let why):
            Label {
                VStack(alignment: .leading, spacing: 2) {
                    Text("No funciona").font(.headline)
                    Text(why).font(.footnote).foregroundStyle(.secondary)
                }
            } icon: { Image(systemName: "exclamationmark.icloud.fill").foregroundStyle(Brand.danger) }
        }
    }
}
