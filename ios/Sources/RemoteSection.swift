import SwiftUI

/// "A distancia" in O telemóvel: entry to the grandparent's apps (docs/REMOTE_ORDERS.md).
struct RemoteSection: View {
    @EnvironmentObject var store: FamilyStore
    @StateObject private var remote = RemoteStore()

    var body: some View {
        Section {
            NavigationLink {
                RemoteAppsView()
                    .environmentObject(remote)
            } label: {
                Label {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Apps do telemóvel")
                        Text(subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                } icon: {
                    Image(systemName: "square.grid.2x2.fill").foregroundStyle(Brand.photosBlue)
                }
            }
            .accessibilityIdentifier("remote.apps")
            .task(id: store.selectedElderId) {
                remote.attach(store)
                await remote.reload()
            }
        } header: {
            Text("A distancia")
        } footer: {
            Text(footer)
        }
    }

    private var footer: String {
        let base = "Abre-lhe uma app, põe-lhe ou tira-lhe botões e esconde o que o baralha, sem tocar no telemóvel."
        return base
    }

    private var subtitle: String {
        if remote.isDemo { return "Exemplo, até ligares a nuvem" }
        if !remote.isPaired { return "Falta ligar o telemóvel" }
        return remote.apps.isEmpty ? "O telemóvel ainda não enviou a lista" : "\(remote.apps.count) apps"
    }
}
