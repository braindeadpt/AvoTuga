import SwiftUI

/// The grandparent's apps (elder_apps) with per-app actions, the "Adicionar" forms and the
/// last orders (docs/REMOTE_ORDERS.md).
struct RemoteAppsView: View {
    @EnvironmentObject var remote: RemoteStore
    @EnvironmentObject var store: FamilyStore
    @State private var selected: RemoteApp?
    @State private var showWebForm = false
    /// The app whose home button text is being written («Pôr botão no início»).
    @State private var labelFor: RemoteApp?

    var body: some View {
        List {
            if remote.isDemo {
                Section {
                    Label("Exemplo: é assim que vais ver as apps do telemóvel quando ligares a nuvem.", systemImage: "info.circle")
                        .font(.footnote)
                        .foregroundStyle(.orange)
                }
            } else if !remote.isPaired {
                RemotePairingSection()
            }
            statusSection
            addSection
            appsSections
            RemoteOrdersSection()
            if remote.isPaired && !remote.isDemo {
                Section {
                    Button("Desligar este iPhone", role: .destructive) { remote.unpair() }
                } footer: {
                    Text("Para voltares a mandar ordens, tens de escrever outra vez o código do telemóvel.")
                }
            }
        }
        .navigationTitle("Apps de \(remote.elderName)")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await remote.reload() }
        .task {
            // Own load: the row's task in O telemóvel is cancelled as soon as this screen is pushed.
            remote.attach(store)
            await remote.reload()
            await remote.pollOrders()
        }
        .confirmationDialog(selected?.displayName ?? "", isPresented: isShowing($selected), titleVisibility: .visible,
                            presenting: selected) { app in
            actionButtons(app)
        } message: { app in
            // The list comes from the phone unsigned: show the real package before an order is signed.
            if !app.isWeb { Text(app.packageName) }
        }
        .sheet(isPresented: $showWebForm) {
            NavigationStack { RemoteWebButtonView() }
                .environmentObject(remote)
        }
        .sheet(item: $labelFor) { app in
            NavigationStack { RemoteButtonLabelView(app: app) }
                .environmentObject(remote)
        }
    }

    // MARK: Sections

    private var statusSection: some View {
        Section {
            HStack {
                Spacer()
                Button {
                    Task {
                        if await remote.send(.refreshApps) { await remote.reload() }
                    }
                } label: {
                    Label("Actualizar lista", systemImage: "arrow.clockwise")
                }
                .disabled(remote.isSending)
                .accessibilityIdentifier("remote.refresh")
            }
            if let error = remote.loadError {
                Label(error, systemImage: "exclamationmark.icloud").font(.footnote).foregroundStyle(Brand.danger)
            }
        } footer: {
            Text("O teu familiar não tem de fazer nada: o telemóvel apanha as ordens sozinho e diz-te aqui como correu.")
        }
    }

    private var addSection: some View {
        Section("Adicionar") {
            addRow("Botón con enlace web", symbol: "link.circle.fill", id: "web") { showWebForm = true }
        }
    }

    @ViewBuilder private var appsSections: some View {
        let onHome = remote.apps.filter(\.onHome)
        let others = remote.apps.filter { !$0.onHome }
        if !onHome.isEmpty {
            Section("Com botão no início") { ForEach(onHome) { appRow($0) } }
        }
        Section {
            if others.isEmpty && onHome.isEmpty {
                Text(remote.isLoading ? "Cargando…" : "O telemóvel ainda não enviou as aplicações. Carrega em «Atualizar lista».")
                    .foregroundStyle(.secondary)
            }
            ForEach(others) { appRow($0) }
        } header: {
            Text("Otras apps")
        } footer: {
            Text("Toca numa app para lha abrires, lhe pôr botão ou a esconderes.")
        }
    }

    // MARK: Rows

    private func addRow(_ title: String, symbol: String, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: symbol).foregroundStyle(.primary)
        }
        .accessibilityIdentifier("remote.add.\(id)")
    }

    private func appRow(_ app: RemoteApp) -> some View {
        Button { selected = app } label: {
            HStack(spacing: 12) {
                RemoteAppIcon(app: app)
                VStack(alignment: .leading, spacing: 3) {
                    Text(app.displayName).foregroundStyle(.primary)
                    HStack(spacing: 6) {
                        if app.onHome { tag(app.buttonLabel.isEmpty ? "Botón" : FamilyLabels.forDisplay(app.buttonLabel), Brand.callGreen) }
                        if app.hidden { tag("Oculta", .secondary) }
                        if app.isWeb { tag("Enlace web", Brand.photosBlue) }
                        if app.isSystem && !app.hidden { tag("De fábrica", .secondary) }
                    }
                }
                Spacer()
            }
        }
        .accessibilityIdentifier("remote.app.\(app.itemId)")
    }

    private func tag(_ text: String, _ color: Color) -> some View {
        Text(text)
            .font(.caption2.weight(.semibold))
            .lineLimit(1)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .foregroundStyle(color)
            .background(Capsule().fill(color.opacity(0.12)))
    }

    @ViewBuilder private func actionButtons(_ app: RemoteApp) -> some View {
        if app.isWeb {
            Button("Tirar botão", role: .destructive) { send(.removeButton, app.itemId) }
        } else {
            if !app.hidden { Button("Abrir agora no telemóvel") { send(.openApp, app.packageName) } }
            if app.onHome {
                Button("Tirar botão do início") { send(.removeButton, app.itemId) }
            } else if !app.hidden {
                // The text first: her pill fits 10 letters, and a cut name («CALCULADOR») must not
                // reach her screen without the family seeing it.
                Button("Pôr botão no início") { labelFor = app }
            }
            if app.hidden {
                Button("Mostrar") { send(.showApp, app.packageName) }
            } else if !app.isProtected {
                Button("Ocultar") { send(.hideApp, app.packageName) }
            }
        }
        Button("Cancelar", role: .cancel) {}
    }

    private func send(_ kind: RemoteKind, _ target: String, label: String = "") {
        Task { await remote.send(kind, target: target, label: label) }
    }

    private func isShowing<T>(_ item: Binding<T?>) -> Binding<Bool> {
        Binding(get: { item.wrappedValue != nil }, set: { if !$0 { item.wrappedValue = nil } })
    }
}

/// «Pôr botão no início»: the button text, editable before the order is sent.
private struct RemoteButtonLabelView: View {
    @EnvironmentObject var remote: RemoteStore
    @Environment(\.dismiss) private var dismiss
    let app: RemoteApp
    @State private var label: String

    init(app: RemoteApp) {
        self.app = app
        _label = State(initialValue: RemoteRules.suggestedLabel(package: app.packageName, name: app.label))
    }

    var body: some View {
        Form {
            Section {
                TextField("NOMBRE DEL BOTÓN", text: $label)
                    .textInputAutocapitalization(.characters)
                    .onChange(of: label) { _, new in
                        let fixed = RemoteRules.typedButtonLabel(new)
                        if fixed != new { label = fixed }
                    }
                    .accessibilityIdentifier("remote.buttonLabel")
            } footer: {
                Text("É assim que se lê no ecrã inicial. Cabem \(RemoteRules.maxButtonLabel) letras, sem emojis.")
            }
        }
        .navigationTitle("Botón de \(app.displayName)")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
            ToolbarItem(placement: .confirmationAction) {
                Button("Pôr") {
                    Task {
                        if await remote.send(.addButton, target: app.packageName, label: RemoteRules.buttonLabel(label)) { dismiss() }
                    }
                }
                .disabled(RemoteRules.buttonLabel(label).isEmpty || remote.isSending)
            }
        }
    }
}

/// Icon sent by the phone (96 px PNG), or a symbol.
struct RemoteAppIcon: View {
    let app: RemoteApp

    var body: some View {
        Group {
            if let icon = app.icon {
                Image(uiImage: icon).resizable().scaledToFit()
            } else {
                Image(systemName: symbol)
                    .font(.title3)
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(RoundedRectangle(cornerRadius: 9).fill(app.isWeb ? Brand.photosBlue : Brand.cameraSlate))
            }
        }
        .frame(width: 40, height: 40)
        .opacity(app.hidden ? 0.45 : 1)
    }

    private var symbol: String {
        if app.isWeb { return "globe" }
        return RemoteRules.quickPicks.first { $0.package == app.packageName }?.symbol ?? "app.fill"
    }
}
