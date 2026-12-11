import SwiftUI

/// Status line and buttons under a face (contact editor) or a medicine box photo (medicine
/// editor): where the photo is, «Enviá-la para o telemóvel», «Reintentar» and «Tirar foto».
struct PhotoStatusView: View {
    @EnvironmentObject var store: FamilyStore
    @ObservedObject private var outbox = PhotoOutbox.shared
    let kind: PhotoKind
    let rowId: String
    let elderId: String
    let picked: Bool
    let removeTitle: String
    let removeMessage: String
    /// Runs after «Quitar» is confirmed; the editor also clears its own copy.
    let onRemove: () -> Void

    @State private var confirmRemove = false

    var body: some View {
        let note = outbox.note(kind, rowId: rowId, elderId: elderId, picked: picked, store: store)
        if let text = PhotoCopy.note(note, box: kind == .reminders) {
            Label(text, systemImage: icon(note))
                .font(.footnote)
                .foregroundStyle(tint(note))
                .fixedSize(horizontal: false, vertical: true)
        }
        if note == .localOnly {
            Button(PhotoCopy.sendIt) { outbox.sendLocal(kind, rowId: rowId, elderId: elderId, store: store) }
        }
        if case .failed = note, let job = outbox.job(kind, rowId: rowId) {
            Button(PhotoCopy.retry) { outbox.retry(job.jobId) }
        }
        Button(PhotoCopy.removePhoto, role: .destructive) { confirmRemove = true }
            .confirmationDialog(removeTitle, isPresented: $confirmRemove, titleVisibility: .visible) {
                Button(PhotoCopy.remove, role: .destructive) { onRemove() }
                Button(PhotoCopy.cancel, role: .cancel) {}
            } message: {
                Text(removeMessage)
            }
    }

    private func icon(_ note: PhotoNote) -> String {
        switch note {
        case .sending: return "arrow.up.circle"
        case .offline: return "wifi.slash"
        case .done: return "checkmark.circle"
        case .failed: return "exclamationmark.triangle"
        default: return "info.circle"
        }
    }

    private func tint(_ note: PhotoNote) -> Color {
        if case .failed = note { return Brand.danger }
        return .secondary
    }
}
