import SwiftUI
import PhotosUI

struct ContactsTab: View {
    @EnvironmentObject var store: FamilyStore
    @State private var editing: ElderContact?
    @State private var editMode: EditMode = .inactive

    var body: some View {
        let elder = store.currentElder
        let list = store.contacts(for: elder.id)
        let pending = list.filter { !$0.isApproved }
        let approvedIds = list.filter(\.isApproved).map(\.id)

        List {
            if !pending.isEmpty {
                Section {
                    ForEach(pending) { c in
                        PendingContactRow(contact: c, image: store.contactImage(c) ?? AbueloArt.avatar(for: c.name))
                    }
                } header: {
                    Text("Dictados por voz")
                } footer: {
                    Text("Su móvil no los usa hasta que los apruebes.")
                }
            }

            Section {
                SpeedDialPreview(elder: elder, contacts: store.speedDial(for: elder.id))
                    .listRowInsets(EdgeInsets(top: 12, leading: 12, bottom: 12, trailing: 12))
            } header: {
                Text("Así salen arriba en su pantalla")
            } footer: {
                Text("Su móvil enseña los 3 primeros de la lista. Para cambiar el orden pulsa «Ordenar» y arrastra.")
            }

            Section("Todos sus contactos (\(list.count))") {
                if list.isEmpty {
                    ContentUnavailableView {
                        Label("Sin contactos", systemImage: "person.crop.circle.badge.plus")
                    } description: {
                        Text("Añade a las personas a las que más llama.")
                    } actions: {
                        Button("Añadir contacto") { editing = newContact(for: elder) }
                            .buttonStyle(.borderedProminent)
                    }
                }
                ForEach(Array(list.enumerated()), id: \.element.id) { index, c in
                    Button { editing = c } label: {
                        ContactRow(contact: c, position: approvedIds.firstIndex(of: c.id).flatMap { $0 < 3 ? $0 + 1 : nil },
                                   image: store.contactImage(c) ?? AbueloArt.avatar(for: c.name))
                    }
                    .buttonStyle(.plain)
                }
                .onDelete { offsets in
                    store.deleteContacts(offsets.map { list[$0].id })
                }
                .onMove { from, to in
                    store.moveContacts(elderId: elder.id, from: from, to: to)
                }
            }
        }
        .environment(\.editMode, $editMode)
        .onChange(of: store.selectedElderId) { editMode = .inactive }
        .onChange(of: list.count) { _, n in if n <= 1 { editMode = .inactive } }
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                if list.count > 1 || editMode.isEditing {
                    Button(editMode.isEditing ? "Hecho" : "Ordenar") {
                        withAnimation { editMode = editMode.isEditing ? .inactive : .active }
                    }
                }
            }
        }
        .safeAreaInset(edge: .bottom) {
            AddButton(title: "Añadir contacto") { editing = newContact(for: elder) }
        }
        .sheet(item: $editing) { c in
            ContactEditor(contact: c, isNew: !store.contacts.contains(where: { $0.id == c.id }))
        }
    }

    private func newContact(for elder: ElderProfile) -> ElderContact {
        ElderContact(elderId: elder.id, name: "", relation: "", phone: "", isSpeedDial: true, autoAnswer: false)
    }
}

/// A number she dictated by voice: the family approves it or deletes it.
struct PendingContactRow: View {
    @EnvironmentObject var store: FamilyStore
    let contact: ElderContact
    let image: UIImage?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ContactRow(contact: contact, position: nil, image: image)
            Text("Lo dictó por voz. Su móvil no lo usa hasta que lo apruebes.")
                .font(.footnote)
                .foregroundStyle(.orange)
            HStack(spacing: 10) {
                Button("Aprobar") { store.approveContact(contact) }
                    .buttonStyle(.borderedProminent)
                    .tint(Brand.callGreen)
                Button("Borrar", role: .destructive) { store.deleteContacts([contact.id]) }
                    .buttonStyle(.bordered)
            }
        }
        .padding(.vertical, 4)
    }
}

struct ContactRow: View {
    let contact: ElderContact
    let position: Int?
    let image: UIImage?

    var body: some View {
        HStack(spacing: 12) {
            Avatar(name: contact.name, tint: tint, image: image, size: 46)
            VStack(alignment: .leading, spacing: 3) {
                Text(FamilyLabels.forDisplay(contact.name)).font(.body.weight(.semibold))
                Text([contact.relation, contact.phone].filter { !$0.isEmpty }.joined(separator: " · "))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                if contact.autoAnswer {
                    Pill(text: "Descuelga solo", systemImage: "speaker.wave.2.fill", tint: Brand.callGreen)
                }
            }
            Spacer()
            if let position {
                Text("\(position)")
                    .font(.headline.monospacedDigit())
                    .foregroundStyle(.white)
                    .frame(width: 30, height: 30)
                    .background(Brand.speedDial[position - 1], in: Circle())
                    .accessibilityLabel("Tecla rápida \(position)")
            }
        }
        .contentShape(Rectangle())
    }

    private var tint: Color {
        guard let position else { return .gray }
        return Brand.speedDial[position - 1]
    }
}

/// Mirrors the three speed-dial faces on AvôTuga ("1 · Hijos", "2 · Nietos", "3 · Casa").
struct SpeedDialPreview: View {
    @EnvironmentObject var store: FamilyStore
    let elder: ElderProfile
    let contacts: [ElderContact]

    var body: some View {
        HStack(spacing: 8) {
            ForEach(0..<3, id: \.self) { i in
                let c = i < contacts.count ? contacts[i] : nil
                VStack(spacing: 6) {
                    if let c {
                        Avatar(name: c.name, tint: Brand.speedDial[i],
                               image: store.contactImage(c) ?? AbueloArt.avatar(for: c.name), size: 52)
                            .overlay(Circle().stroke(Brand.speedDial[i], lineWidth: 3))
                    } else {
                        Circle()
                            .strokeBorder(style: StrokeStyle(lineWidth: 2, dash: [5]))
                            .foregroundStyle(.secondary)
                            .frame(width: 52, height: 52)
                            .overlay(Image(systemName: "plus").foregroundStyle(.secondary))
                    }
                    Text(c.map { "\(i + 1) · \(FamilyLabels.forDisplay($0.name))" } ?? "\(i + 1) · Libre")
                        .font(.subheadline.weight(.bold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .foregroundStyle(c == nil ? .secondary : .primary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
                .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .strokeBorder(c == nil ? Color.secondary.opacity(0.3) : Brand.speedDial[i], lineWidth: 2.5)
                )
            }
        }
    }
}

struct ContactEditor: View {
    @EnvironmentObject var store: FamilyStore
    @Environment(\.dismiss) private var dismiss
    @State var contact: ElderContact
    let isNew: Bool

    @State private var confirmDelete = false
    @State private var pickedItem: PhotosPickerItem?
    @State private var pickedImage: UIImage?

    /// «Quitar foto»: removed in the store, and from this editor's copy so «Guardar» cannot bring it back.
    private func removePhoto() {
        if store.contacts.contains(where: { $0.id == contact.id }) { store.removePhoto(.contacts, rowId: contact.id) }
        pickedItem = nil
        pickedImage = nil
        contact.hasPhoto = false
        contact.photoObject = nil
    }

    private let relations = ["Hija", "Hijo", "Hijos", "Nieta", "Nieto", "Nietos", "Hermana", "Hermano", "Vecina", "Médico", "Casa"]

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        Spacer()
                        PhotosPicker(selection: $pickedItem, matching: .images) {
                            Avatar(name: contact.name.isEmpty ? "?" : contact.name, tint: Brand.night,
                                   image: pickedImage ?? store.contactImage(contact) ?? AbueloArt.avatar(for: contact.name), size: 104)
                                .overlay(alignment: .bottomTrailing) {
                                    Image(systemName: "camera.circle.fill")
                                        .font(.system(size: 32))
                                        .symbolRenderingMode(.palette)
                                        .foregroundStyle(Brand.onAccent, Brand.accent)
                                }
                        }
                        .accessibilityLabel("Elegir foto de la cara")
                        Spacer()
                    }
                    .listRowBackground(Color.clear)
                }

                Section {
                    TextField("Nombre que verá (p. ej. Carmen)", text: $contact.name)
                        .textContentType(.name)
                        // At most 10 characters, no emoji (spec §5.4): what fits on her screen.
                        .onChange(of: contact.name) { _, v in
                            let kept = FamilyLabels.filterInput(v)
                            if kept != v { contact.name = kept }
                        }
                    TextField("Teléfono", text: $contact.phone)
                        .keyboardType(.phonePad)
                        .textContentType(.telephoneNumber)
                    TextField("Parentesco", text: $contact.relation)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack {
                            ForEach(relations, id: \.self) { r in
                                Button(r) { contact.relation = r }
                                    .buttonStyle(.bordered)
                                    .tint(contact.relation == r ? Brand.accent : .gray)
                                    .font(.footnote)
                            }
                        }
                    }
                }

                Section {
                    Toggle(isOn: $contact.autoAnswer) {
                        Label("Descolgar solo", systemImage: "speaker.wave.2.fill")
                    }
                } footer: {
                    Text("Cuando llame esta persona, su móvil lo anuncia en voz alta y descuelga a los 4 segundos en manos libres. Ideal para hijos y nietos.")
                }

                let stored = store.contacts.first { $0.id == contact.id }
                if pickedImage != nil || contact.hasPhoto || stored?.hasPhoto == true || stored?.photoObject != nil {
                    Section {
                        PhotoStatusView(kind: .contacts, rowId: contact.id, elderId: contact.elderId,
                                        picked: pickedImage != nil,
                                        removeTitle: PhotoCopy.removeFaceTitle(contact.name),
                                        removeMessage: PhotoCopy.removeFaceMessage(
                                            hasDrawing: AbueloArt.avatarKey(for: contact.name) != nil),
                                        onRemove: removePhoto)
                    }
                }

                if !isNew {
                    Section {
                        Button("Quitar contacto", role: .destructive) { confirmDelete = true }
                    }
                }
            }
            .navigationTitle(isNew ? "Nuevo contacto" : "Editar contacto")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancelar") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Guardar") {
                        // Cleaned only when typed here: an old long name stays whole when only the number changes.
                        let stored = store.contacts.first { $0.id == contact.id }?.name
                        contact.name = FamilyLabels.nameToSave(contact.name, stored: stored)
                        // A new contact's initials colour is stored once (avatar_index, 012): the next colour
                        // of her list. An existing one without it keeps the colour of its place.
                        if isNew, contact.avatarIndex == nil,
                           store.elders.first(where: { $0.id == contact.elderId })?.homeV2 != nil {
                            contact.avatarIndex = store.contacts(for: contact.elderId).count % 5
                        }
                        store.saveContact(contact, photo: pickedImage)
                        dismiss()
                    }
                    .disabled(contact.name.trimmingCharacters(in: .whitespaces).isEmpty || contact.phone.isEmpty)
                }
            }
            .confirmationDialog("¿Quitar a \(contact.name)?", isPresented: $confirmDelete, titleVisibility: .visible) {
                Button("Quitar", role: .destructive) {
                    store.deleteContacts([contact.id])
                    dismiss()
                }
            } message: {
                Text("Dejará de salir en su móvil.")
            }
            .onChange(of: pickedItem) { _, item in
                Task {
                    if let data = try? await item?.loadTransferable(type: Data.self),
                       let img = UIImage(data: data) {
                        pickedImage = img
                    }
                }
            }
        }
    }
}
