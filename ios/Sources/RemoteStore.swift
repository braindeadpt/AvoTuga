import Foundation
import SwiftUI

/// State of the remote-order screens for the selected grandparent: their apps (elder_apps),
/// the last orders (elder_commands) and the pairing with their phone.
@MainActor
final class RemoteStore: ObservableObject {
    @Published private(set) var elderId = ""
    @Published private(set) var elderName = ""
    @Published private(set) var apps: [RemoteApp] = []
    @Published private(set) var commands: [RemoteCommand] = []
    @Published private(set) var isLoading = false
    @Published private(set) var loadError: String?
    @Published private(set) var isPaired = false
    @Published private(set) var isSending = false

    private weak var family: FamilyStore?
    private static let pollSeconds: UInt64 = 5

    var cloud: RemoteCloud? { family.flatMap { RemoteCloud(url: $0.supabaseUrl, key: $0.supabaseKey) } }
    var isDemo: Bool { cloud == nil }
    var hasActiveOrders: Bool { commands.contains { $0.status == "pending" || $0.status == "running" } }

    func attach(_ family: FamilyStore) {
        self.family = family
        let elder = family.currentElder
        if elder.id != elderId {
            apps = []
            commands = []
            loadError = nil
        }
        elderId = elder.id
        elderName = elder.name
        isPaired = RemotePairing.code(for: elder.id) != nil
    }

    // MARK: Loading

    func reload() async {
        isLoading = true
        defer { isLoading = false }
        guard let cloud else { showDemo(); return }
        let elder = elderId
        async let appsResult = RemoteAPI.apps(cloud, elderId: elder)
        async let commandsResult = RemoteAPI.commands(cloud, elderId: elder)
        let (a, c) = await (appsResult, commandsResult)
        // The family switched grandparent meanwhile, or the screen went away (cancelled requests).
        guard elder == elderId, !Task.isCancelled else { return }
        switch a {
        case .success(let list): apps = list; loadError = nil
        case .failure(let e): loadError = e.message
        }
        if case .success(let list) = c { commands = list }
    }

    func reloadCommands() async {
        guard let cloud, case .success(let list) = await RemoteAPI.commands(cloud, elderId: elderId) else { return }
        commands = list
    }

    /// While a screen is visible: refresh the orders every few seconds as long as some are in flight.
    /// When the last one settles, the app list is reloaded too (a new button or app shows up).
    func pollOrders() async {
        while !Task.isCancelled {
            try? await Task.sleep(nanoseconds: Self.pollSeconds * 1_000_000_000)
            guard hasActiveOrders, !Task.isCancelled else { continue }
            await reloadCommands()
            if !hasActiveOrders { await reloadApps() }
        }
    }

    func reloadApps() async {
        guard let cloud, case .success(let list) = await RemoteAPI.apps(cloud, elderId: elderId),
              !Task.isCancelled else { return }
        apps = list
    }

    // MARK: Pairing

    func pair(_ raw: String) -> Bool {
        guard RemotePairing.save(raw, for: elderId) else { return false }
        isPaired = true
        family?.showToast("Ligado ao telemóvel de \(elderName).", kind: .success)
        return true
    }

    func unpair() {
        RemotePairing.remove(for: elderId)
        isPaired = false
    }

    // MARK: Orders

    /// Signs and queues one order. True when the cloud accepted it.
    @discardableResult
    func send(_ kind: RemoteKind, target: String = "", label: String = "", args: String = "{}") async -> Bool {
        if let problem = precheck(kind, target: target, label: label) {
            family?.showToast(problem, kind: .warning)
            return false
        }
        guard let cloud else {
            family?.showToast("Isto é um exemplo. Liga a nuvem para o enviares para o telemóvel.", kind: .info)
            return false
        }
        guard let code = RemotePairing.code(for: elderId) else {
            isPaired = false
            family?.showToast("Primeiro liga este iPhone ao telemóvel.", kind: .warning)
            return false
        }
        isSending = true
        defer { isSending = false }
        let row = Self.signedRow(code: code, elderId: elderId, kind: kind, target: target, label: label, args: args)
        switch await RemoteAPI.insert(cloud, row: row) {
        case .success:
            family?.showToast("Enviado. O telemóvel fá-lo em menos de um minuto se estiver ligado.", kind: .success)
            await reloadCommands()
            return true
        case .failure(let e):
            family?.showToast("Não foi possível enviar: \(e.message)", kind: .warning)
            return false
        }
    }

    func cancel(_ command: RemoteCommand) async {
        guard let cloud else { return }
        switch await RemoteAPI.cancel(cloud, commandId: command.id) {
        case .success(true): family?.showToast("Orden cancelada.", kind: .success)
        case .success(false): family?.showToast("Já não se pode cancelar: o telemóvel já a tinha começado.", kind: .info)
        case .failure(let e): family?.showToast("No se pudo cancelar: \(e.message)", kind: .warning)
        }
        await reloadCommands()
    }

    func toast(_ text: String, kind: Toast.Kind) { family?.showToast(text, kind: kind) }

    /// The row exactly as elder_commands stores it; `args` is signed and sent as the same text.
    nonisolated static func signedRow(code: String, elderId: String, kind: RemoteKind, target: String, label: String,
                          args: String, now: Date = Date()) -> [String: Any] {
        let id = UUID().uuidString.lowercased()
        let issuedAt = Int64((now.timeIntervalSince1970 * 1000).rounded(.down))
        let sig = RemoteSigner.sign(key: code, id: id, elderId: elderId, kind: kind.rawValue, target: target,
                                   label: label, args: args, issuedAt: issuedAt)
        return ["id": id, "elder_id": elderId, "kind": kind.rawValue, "target": target, "label": label,
                "args": args, "issued_at": issuedAt, "sig": sig, "created_by": RemoteRules.createdBy]
    }

    private func precheck(_ kind: RemoteKind, target: String, label: String) -> String? {
        if target.contains("\n") || label.contains("\n") { return "O texto não pode ter quebras de linha." }
        if kind == .addButton && label.utf16.count > RemoteRules.maxButtonLabel {
            return "El nombre del botón es muy largo (máximo \(RemoteRules.maxButtonLabel) letras)."
        }
        return nil
    }

    // MARK: Demo (no cloud yet: first launch)

    private func showDemo() {
        loadError = nil
        commands = []
        apps = Self.demoApps
    }

    private static let demoApps: [RemoteApp] = [
        ["item_id": "com.whatsapp", "label": "WhatsApp", "package_name": "com.whatsapp", "approved": true,
         "on_home": true, "button_label": "WHATSAPP"],
        ["item_id": "com.google.android.youtube", "label": "YouTube", "package_name": "com.google.android.youtube",
         "approved": true],
        ["item_id": "web:demo-radio", "kind": "web", "label": "Radio Nacional", "url": "https://www.rtve.es/play/radio/",
         "on_home": true, "button_label": "RADIO NACIONAL"],
        ["item_id": "com.google.android.apps.photos", "label": "Google Fotos",
         "package_name": "com.google.android.apps.photos", "is_system": true],
        ["item_id": "com.android.chrome", "label": "Chrome", "package_name": "com.android.chrome",
         "is_system": true, "hidden": true],
    ].map(RemoteApp.init(row:))
}
