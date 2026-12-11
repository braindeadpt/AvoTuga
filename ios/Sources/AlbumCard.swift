import SwiftUI
import PhotosUI

/// Estado card «Fotos para o telemóvel»: what her FOTOS album holds, what is on its way, and the
/// buttons to send more or remove some.
struct AlbumCard: View {
    @EnvironmentObject var store: FamilyStore
    @ObservedObject private var outbox = PhotoOutbox.shared
    let elder: ElderProfile

    @State private var showSheet = false
    @StateObject private var picker = AlbumPicker()

    var body: some View {
        Card {
            CardHeader(title: PhotoCopy.cardTitle, subtitle: PhotoCopy.cardBody,
                       systemImage: "photo.on.rectangle.angled", tint: Brand.photosBlue)

            if !store.isCloudConfigured {
                line(PhotoCopy.noCloud, systemImage: "icloud.slash")
            } else if outbox.cloudNotReady {
                line(PhotoCopy.notReady, systemImage: "hourglass")
            } else {
                content
            }
        }
        .task(id: elder.id) {
            guard store.isCloudConfigured else { return }
            await outbox.refreshAlbum(elder.id, store: store)
        }
        .sheet(isPresented: $showSheet) { AlbumSheet(elder: elder) }
        .albumPicker(picker, elder: elder)
    }

    @ViewBuilder private var content: some View {
        let state = AlbumSummary(elderId: elder.id, outbox: outbox)
        Text(PhotoCopy.counter(state.rowCount))
            .font(.subheadline.weight(.semibold))
        if let queue = state.queueLine {
            line(queue, systemImage: state.waiting > 0 ? "wifi.slash" : "arrow.up.circle")
        }
        if state.isFull {
            line(PhotoCopy.albumFull, systemImage: "exclamationmark.circle")
        }

        HStack(spacing: 10) {
            PhotosPicker(selection: $picker.items, maxSelectionCount: PhotoRules.pickMax, matching: .images) {
                Label(PhotoCopy.send, systemImage: "paperplane.fill")
                    .font(.subheadline.weight(.semibold))
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .tint(Brand.photosBlue)
            .disabled(state.isFull)

            Button {
                showSheet = true
            } label: {
                Label(PhotoCopy.seeAndRemove, systemImage: "square.grid.2x2")
                    .font(.subheadline.weight(.semibold))
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
        }

        let localOnly = outbox.localOnly(elder.id, store: store).count
        if localOnly > 0 {
            VStack(alignment: .leading, spacing: 8) {
                line(PhotoCopy.backfill(localOnly), systemImage: "iphone")
                Button(PhotoCopy.backfillButton(localOnly)) { outbox.sendLocalOnly(elder.id, store: store) }
                    .font(.footnote.weight(.semibold))
                    .buttonStyle(.bordered)
            }
        }

        line(PhotoCopy.hint, systemImage: "info.circle")
        line(PhotoCopy.privacy, systemImage: "lock.shield")
    }

    private func line(_ text: String, systemImage: String) -> some View {
        Label(text, systemImage: systemImage)
            .font(.footnote)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// Counts the card and the sheet show.
@MainActor
struct AlbumSummary {
    let rowCount: Int
    let sending: Int
    let waiting: Int
    let isFull: Bool

    init(elderId: String, outbox: PhotoOutbox) {
        let rows = outbox.albums[elderId]?.rows ?? []
        let jobs = outbox.albumJobs(elderId)
        let pending = jobs.filter(\.isPending)
        rowCount = rows.count
        waiting = pending.filter { $0.error == PhotoRules.StorageResult.offline.rawValue }.count
        sending = pending.count - waiting + (outbox.preparing[elderId] ?? 0)
        // Her album rows decide it: a job stopped at full goes back to the queue once R4 shows room.
        isFull = PhotoRules.albumIsFull(rowCount: rows.count)
    }

    var queueLine: String? {
        if waiting > 0 { return PhotoCopy.waiting(waiting + sending) }
        return sending > 0 ? PhotoCopy.sending(sending) : nil
    }
}

// MARK: - Picking album photos

/// Holds the picker selection and asks for the sender's name before the first send.
@MainActor
final class AlbumPicker: ObservableObject {
    @Published var items: [PhotosPickerItem] = []
    @Published var askName = false
    @Published var typedName = ""
    fileprivate var waiting: [PhotosPickerItem] = []
}

private struct AlbumPickerModifier: ViewModifier {
    @EnvironmentObject var store: FamilyStore
    @ObservedObject var picker: AlbumPicker
    let elder: ElderProfile
    @AppStorage("photoSenderName") private var senderName = ""
    @AppStorage("photoSenderAsked") private var senderAsked = false

    func body(content: Content) -> some View {
        content
            .onChange(of: picker.items) { _, items in
                guard !items.isEmpty else { return }
                picker.items = []
                if PhotoRules.cleanSender(senderName).isEmpty && !senderAsked {
                    picker.waiting = items
                    picker.typedName = ""
                    picker.askName = true
                } else {
                    send(items)
                }
            }
            .alert(PhotoCopy.askNameTitle, isPresented: $picker.askName) {
                TextField(PhotoCopy.signaturePlaceholder, text: $picker.typedName)
                    .textContentType(.givenName)
                    .onChange(of: picker.typedName) { _, v in
                        let typed = PhotoRules.typedSender(v)
                        if typed != v { picker.typedName = typed }
                    }
                Button(PhotoCopy.askNameGo) {
                    senderName = PhotoRules.cleanSender(picker.typedName)
                    senderAsked = true
                    send(picker.waiting)
                }
                Button(PhotoCopy.askNameNone, role: .cancel) {
                    senderAsked = true
                    send(picker.waiting)
                }
            } message: {
                Text(PhotoCopy.signatureHelp(PhotoRules.cleanSender(picker.typedName)))
            }
    }

    private func send(_ items: [PhotosPickerItem]) {
        picker.waiting = []
        let elderId = elder.id
        Task {
            var photos: [Data] = []
            for item in items.prefix(PhotoRules.pickMax) {
                if let data = try? await item.loadTransferable(type: Data.self) {
                    photos.append(data)
                } else {
                    store.showToast(PhotoCopy.refusedUnreadable, kind: .warning)
                }
            }
            PhotoOutbox.shared.sendAlbum(elderId, photos: photos, store: store)
        }
    }
}

extension View {
    func albumPicker(_ picker: AlbumPicker, elder: ElderProfile) -> some View {
        modifier(AlbumPickerModifier(picker: picker, elder: elder))
    }
}

// MARK: - Sheet «Su álbum de fotos»

struct AlbumSheet: View {
    @EnvironmentObject var store: FamilyStore
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var outbox = PhotoOutbox.shared
    let elder: ElderProfile

    @AppStorage("photoSenderName") private var senderName = ""
    @StateObject private var picker = AlbumPicker()
    @State private var removing: String?

    private let columns = [GridItem(.adaptive(minimum: 104), spacing: 10)]

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    signature
                    let summary = AlbumSummary(elderId: elder.id, outbox: outbox)
                    Text(PhotoCopy.counter(summary.rowCount))
                        .font(.subheadline.weight(.semibold))
                    if summary.isFull {
                        Text(PhotoCopy.albumFull).font(.footnote).foregroundStyle(.secondary)
                    }
                    LazyVGrid(columns: columns, spacing: 10) {
                        ForEach(pendingTiles) { job in
                            let stopped = job.state == .failed || job.state == .full
                            AlbumTile(elderId: elder.id, uuid: job.rowId, caption: caption(for: job))
                                .onTapGesture {
                                    if stopped { outbox.retry(job.jobId) } else { removing = job.rowId }
                                }
                                .contextMenu {
                                    if stopped {
                                        Button(PhotoCopy.retry) { outbox.retry(job.jobId) }
                                    }
                                    Button(PhotoCopy.remove, role: .destructive) { removing = job.rowId }
                                }
                                .accessibilityAddTraits(.isButton)
                                .accessibilityAction(named: PhotoCopy.remove) { removing = job.rowId }
                        }
                        ForEach(0..<(outbox.preparing[elder.id] ?? 0), id: \.self) { _ in
                            AlbumTile(elderId: elder.id, uuid: nil, caption: PhotoCopy.tilePreparing)
                        }
                        ForEach(outbox.albums[elder.id]?.rows ?? []) { row in
                            AlbumTile(elderId: elder.id, uuid: row.id,
                                      caption: PhotoRules.tileLabel(sender: row.sender, date: row.createdAt))
                                .onTapGesture { removing = row.id }
                                .accessibilityAddTraits(.isButton)
                                .accessibilityHint(PhotoCopy.remove)
                        }
                    }
                }
                .padding(16)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle(PhotoCopy.sheetTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Hecho") { dismiss() }
                }
            }
            .safeAreaInset(edge: .bottom) {
                PhotosPicker(selection: $picker.items, maxSelectionCount: PhotoRules.pickMax, matching: .images) {
                    Label(PhotoCopy.send, systemImage: "paperplane.fill")
                        .font(.headline)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 6)
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
                .tint(Brand.photosBlue)
                .padding(.bottom, 8)
                .disabled(store.isCloudConfigured == false)
            }
            .confirmationDialog(PhotoCopy.removeTitle, isPresented: Binding(
                get: { removing != nil }, set: { if !$0 { removing = nil } }), titleVisibility: .visible) {
                Button(PhotoCopy.remove, role: .destructive) {
                    if let uuid = removing { outbox.removeAlbum(elder.id, uuid: uuid, store: store) }
                    removing = nil
                }
                Button(PhotoCopy.cancel, role: .cancel) { removing = nil }
            } message: {
                Text(PhotoCopy.removeMessage)
            }
            .albumPicker(picker, elder: elder)
            .task(id: outbox.jobs.count) { await outbox.refreshAlbum(elder.id, store: store) }
        }
    }

    private var signature: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(PhotoCopy.signatureField).font(.subheadline.weight(.semibold))
            TextField(PhotoCopy.signaturePlaceholder, text: $senderName)
                .textContentType(.givenName)
                .textFieldStyle(.roundedBorder)
                .onChange(of: senderName) { _, v in
                    let typed = PhotoRules.typedSender(v)
                    if typed != v { senderName = typed }
                }
            Text(PhotoCopy.signatureHelp(PhotoRules.cleanSender(senderName)))
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }

    /// Photos on their way, newest first, above the ones already in her album.
    private var pendingTiles: [PhotoJob] {
        let listed = Set((outbox.albums[elder.id]?.rows ?? []).map(\.id))
        return outbox.albumJobs(elder.id).filter { !listed.contains($0.rowId) }.reversed()
    }

    private func caption(for job: PhotoJob) -> String {
        switch job.state {
        case .failed, .full: return PhotoCopy.tileFailed
        case .done: return PhotoCopy.tileSent
        default:
            return job.error == PhotoRules.StorageResult.offline.rawValue ? PhotoCopy.tileWaiting : PhotoCopy.tileSending
        }
    }
}

struct AlbumTile: View {
    @EnvironmentObject var store: FamilyStore
    let elderId: String
    let uuid: String?
    let caption: String
    @State private var image: UIImage?

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ZStack {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(Color(.tertiarySystemFill))
                if let image {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                } else {
                    ProgressView()
                }
            }
            .aspectRatio(1, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            Text(caption)
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(2)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
        .task(id: uuid) {
            guard let uuid else { return }
            image = await PhotoOutbox.shared.thumbnail(elderId: elderId, uuid: uuid, store: store)
        }
    }
}
