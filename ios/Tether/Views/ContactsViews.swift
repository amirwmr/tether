import Contacts
import Perception
import SwiftUI
import TetherCore

struct ContactsView: View {
    @Environment(\.appModel) private var model
    @State private var search = ""
    @State private var adding = false
    @State private var importing = false

    var body: some View { WithPerceptionTracking { bodyContent } }

    @ViewBuilder private var bodyContent: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(filtered) { c in
                        NavigationLink {
                            ContactDetailView(contact: c)
                        } label: {
                            HStack(spacing: 12) {
                                Avatar(name: c.name, photo: c.photo, size: 36)
                                Text(c.name)
                                    .alignmentGuide(.listRowSeparatorLeading) { $0[.leading] }
                                if c.starred { Image(systemName: "star.fill").font(.caption2).foregroundStyle(.yellow) }
                            }
                        }
                        .accessibilityIdentifier("contact.\(c.id)")
                    }
                }
            }
            .listStyle(.plain)
            .accessibilityIdentifier("contacts.list")
            .overlay {
                if model.data.contacts.isEmpty { EmptyStateView("No contacts", systemImage: "person.crop.circle") }
            }
            .searchable(text: $search, placement: .navigationBarDrawer(displayMode: .automatic), prompt: Text("Search contacts"))
            .scrollDismissesKeyboard(.immediately)
            .refreshable { model.requestSync() }
            .modifier(PrimaryNavigationTitle(title: "Contacts"))
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Menu {
                        Button { hideKeyboard(); adding = true } label: { Label("New contact", systemImage: "person.badge.plus") }
                        Button { hideKeyboard(); importing = true } label: { Label("Import from iPhone", systemImage: "square.and.arrow.down") }
                    } label: { Image(systemName: "plus").accessibilityLabel(Text("Add")) }
                    .disabled(!model.linkState.isConnected)
                    .accessibilityIdentifier("contacts.add")
                    .tint(.primary)
                }
            }
            .sheet(isPresented: $adding) { AddContactView().environment(\.appModel, AppModel.shared).environment(\.router, Router.shared) }
            .sheet(isPresented: $importing) { ContactImportView().environment(\.appModel, AppModel.shared).environment(\.router, Router.shared) }
            #if DEBUG
            .onAppear { if ProcessInfo.processInfo.arguments.contains("-TetherDemoImport") { importing = true } }   // screenshots
            #endif
        }
    }

    private var filtered: [Contact] {
        guard !search.isEmpty else { return model.data.contacts }
        return model.data.contacts.filter { c in
            SearchText.matches(search, names: [c.name] + c.emails, numbers: c.phones.map(\.n))
        }
    }
}

/// Shared by Contacts and Recents; order belongs to the local snapshot, not the Android protocol.
struct FavouritesGrid: View {
    @Environment(\.appModel) private var model
    @State private var detail: Contact?
    @State private var expanded = false
    @State private var draggedID: Int64?
    @State private var draftOrder: [Int64] = []
    @State private var phoneCards: [String: PhoneContactCard] = [:]
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 10, alignment: .top), count: 4)

    private var ordered: [Contact] {
        let contacts = model.favourites
        guard draggedID != nil else { return contacts }
        let lookup = Dictionary(contacts.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let draft = draftOrder.compactMap { lookup[$0] }
        let included = Set(draft.map(\.id))
        return draft + contacts.filter { !included.contains($0.id) }
    }

    var body: some View { WithPerceptionTracking {
        let contacts = ordered
        let collapsed = !expanded && contacts.count > 8
        VStack(alignment: .leading, spacing: 10) {
            LazyVGrid(columns: columns, alignment: .leading, spacing: 18) {
                ForEach(collapsed ? Array(contacts.prefix(7)) : contacts) { contact in
                    favourite(contact)

                }
                if collapsed {
                    Button { withAnimation(.easeInOut(duration: 0.25)) { expanded = true } } label: {
                        VStack(alignment: .center, spacing: 6) {
                            FavouriteStack(contacts: contacts.dropFirst(7).map(displayContact))
                            Text("Show All").font(.caption.weight(.medium)).lineLimit(2)
                                .frame(maxWidth: .infinity, alignment: .center)
                        }
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("favourites.showAll")
                }
            }
            if expanded && contacts.count > 8 && draggedID == nil {
                Button("Show Less") { withAnimation(.easeInOut(duration: 0.25)) { expanded = false } }
                    .font(.caption).foregroundStyle(.secondary)
                    .accessibilityIdentifier("favourites.showLess")
            }
        }
        .task(id: Set(model.favourites.compactMap { $0.phones.first.map { PhoneNumber.matchKey($0.n) } })) {
            #if DEBUG
            if AppModel.demoMode { return }
            #endif
            let store = CNContactStore()
            if CNContactStore.authorizationStatus(for: .contacts) == .notDetermined {
                _ = try? await store.requestAccess(for: .contacts)
            }
            let status = CNContactStore.authorizationStatus(for: .contacts)
            guard status == .authorized || (
                { if #available(iOS 18, *) { return status == .limited }; return false }()) else { phoneCards = [:]; return }
            let wanted = Set(model.favourites.compactMap { $0.phones.first.map { PhoneNumber.matchKey($0.n) } })
            phoneCards = (try? await Task.detached(priority: .userInitiated) { try PhoneContactCard.read(wanted: wanted) }.value) ?? [:]
        }
        .onDisappear { draggedID = nil }
        .sheet(item: $detail) { contact in
            NavigationStack { ContactDetailView(contact: contact) }
                .environment(\.appModel, model).environment(\.router, Router.shared)
        }
    } }

    private func displayContact(_ contact: Contact) -> Contact {
        var displayed = contact
        if let local = contact.phones.first.flatMap({ phoneCards[PhoneNumber.matchKey($0.n)] }) {
            if !local.name.isEmpty { displayed.name = local.name }
            if let photo = local.photo { displayed.photo = photo.base64EncodedString() }
        }
        return displayed
    }

    private func favourite(_ contact: Contact) -> some View {
        let displayed = displayContact(contact)
        return VStack(alignment: .center, spacing: 6) {
            FavouriteCardInteraction(contact: displayed, canCall: !contact.phones.isEmpty,
                canRemove: model.linkState.isConnected,
                call: { if let number = contact.phones.first?.n { model.call(number, rememberedFor: number) } },
                details: { detail = contact },
                message: {
                    guard let number = contact.phones.first?.n else { return }
                    if let thread = model.thread(for: number) { Router.shared.open(thread: thread) }
                    else { Router.shared.compose(to: number) }
                },
                remove: { model.setStarred(contact.id, false) },
                begin: {
                    draftOrder = model.favourites.map(\.id)
                    draggedID = contact.id
                    withAnimation(.easeInOut(duration: 0.25)) { expanded = true }
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                },
                entered: {
                    guard let id = draggedID, id != contact.id,
                          let from = draftOrder.firstIndex(of: id), let to = draftOrder.firstIndex(of: contact.id) else { return }
                    withAnimation(.easeInOut(duration: 0.2)) {
                        draftOrder.move(fromOffsets: IndexSet(integer: from), toOffset: to > from ? to + 1 : to)
                    }
                    UISelectionFeedbackGenerator().selectionChanged()
                },
                dropped: { if draggedID != nil { model.setFavouriteOrder(draftOrder); draggedID = nil } },
                ended: { draggedID = nil })
                .aspectRatio(2 / 3, contentMode: .fit)
                .opacity(draggedID == contact.id ? 0.5 : 1)
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Image(systemName: "phone.fill").font(.caption2).foregroundStyle(.secondary)
                Text(displayed.name).font(.caption.weight(.medium)).lineLimit(2).multilineTextAlignment(.center).foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .center)
        }
    }
}

/// The Android favourite and its number remain authoritative. Ambiguous iPhone matches are ignored.
private struct PhoneContactCard: Sendable {
    let name: String
    let photo: Data?

    nonisolated static func read(wanted: Set<String>) throws -> [String: PhoneContactCard] {
        guard !wanted.isEmpty else { return [:] }
        let store = CNContactStore()
        let keys: [CNKeyDescriptor] = [CNContactPhoneNumbersKey as CNKeyDescriptor,
            CNContactNicknameKey as CNKeyDescriptor,
            CNContactOrganizationNameKey as CNKeyDescriptor, CNContactFormatter.descriptorForRequiredKeys(for: .fullName)]
        let request = CNContactFetchRequest(keysToFetch: keys)
        var cards: [String: PhoneContactCard] = [:]
        var owners: [String: String] = [:]
        var ambiguous = Set<String>()
        try store.enumerateContacts(with: request) { contact, _ in
            let full = CNContactFormatter.string(from: contact, style: .fullName) ?? ""
            let name = [contact.nickname, full, contact.organizationName].first { !$0.isEmpty } ?? ""
            for number in contact.phoneNumbers {
                let key = PhoneNumber.matchKey(number.value.stringValue)
                guard wanted.contains(key), !key.isEmpty else { continue }
                if let owner = owners[key], owner != contact.identifier { ambiguous.insert(key); continue }
                owners[key] = contact.identifier
                cards[key] = PhoneContactCard(name: name, photo: nil)
            }
        }
        for key in ambiguous { cards.removeValue(forKey: key) }
        for (key, card) in cards {
            guard let identifier = owners[key],
                  let contact = try? store.unifiedContact(withIdentifier: identifier, keysToFetch: [CNContactImageDataKey as CNKeyDescriptor]) else { continue }
            cards[key] = PhoneContactCard(name: card.name, photo: contact.imageData)
        }
        return cards
    }
}

/// A separate UIKit interaction surface per portrait prevents List from previewing the entire grid row.
private struct FavouriteCardInteraction: UIViewRepresentable {
    let contact: Contact
    let canCall: Bool
    let canRemove: Bool
    let call: () -> Void
    let details: () -> Void
    let message: () -> Void
    let remove: () -> Void
    let begin: () -> Void
    let entered: () -> Void
    let dropped: () -> Void
    let ended: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }
    func makeUIView(context: Context) -> CardView {
        let view = CardView()
        view.addGestureRecognizer(UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tap)))
        let drag = UIDragInteraction(delegate: context.coordinator)
        drag.isEnabled = true
        view.addInteraction(drag)
        view.addInteraction(UIDropInteraction(delegate: context.coordinator))
        view.addInteraction(UIContextMenuInteraction(delegate: context.coordinator))
        return view
    }
    func updateUIView(_ view: CardView, context: Context) {
        context.coordinator.parent = self
        view.configure(contact)
        view.isAccessibilityElement = true
        view.accessibilityLabel = contact.name
        view.accessibilityIdentifier = "favourite.call.\(contact.id)"
        view.accessibilityTraits = canCall ? .button : .staticText
        view.activate = { if canCall { call(); return true }; return false }
    }

    final class CardView: UIView {
        private let image = UIImageView()
        private let initials = UILabel()
        private let gradient = CAGradientLayer()
        override init(frame: CGRect) {
            super.init(frame: frame)
            layer.cornerRadius = 24; layer.cornerCurve = .continuous; clipsToBounds = true
            gradient.colors = [UIColor.systemGray3.cgColor, UIColor.systemGray.cgColor]
            layer.addSublayer(gradient)
            image.contentMode = .scaleAspectFill; image.clipsToBounds = true; addSubview(image)
            initials.textColor = .white; initials.textAlignment = .center; addSubview(initials)
        }
        required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }
        override func layoutSubviews() {
            super.layoutSubviews()
            gradient.frame = bounds; image.frame = bounds; initials.frame = bounds
            initials.font = .systemFont(ofSize: min(bounds.width * 0.36, 36), weight: .medium)
        }
        func configure(_ contact: Contact) {
            image.image = contact.photo.flatMap { Data(base64Encoded: $0) }.flatMap(UIImage.init(data:))
            initials.isHidden = image.image != nil
            initials.text = AvatarImage.initials(contact.name) ?? "●"
        }
        var activate: (() -> Bool)?
        override func accessibilityActivate() -> Bool { activate?() ?? false }
    }
    final class Coordinator: NSObject, UIDragInteractionDelegate, UIDropInteractionDelegate, UIContextMenuInteractionDelegate {
        var parent: FavouriteCardInteraction
        init(_ parent: FavouriteCardInteraction) { self.parent = parent }
        @objc func tap() { if parent.canCall { parent.call() } }
        func dragInteraction(_ interaction: UIDragInteraction, itemsForBeginning session: UIDragSession) -> [UIDragItem] {
            parent.begin()
            session.localContext = parent.contact.id
            return [UIDragItem(itemProvider: NSItemProvider(object: String(parent.contact.id) as NSString))]
        }
        func dragInteraction(_ interaction: UIDragInteraction, session: UIDragSession, didEndWith operation: UIDropOperation) { parent.ended() }
        func dropInteraction(_ interaction: UIDropInteraction, canHandle session: UIDropSession) -> Bool { session.localDragSession?.localContext is Int64 }
        func dropInteraction(_ interaction: UIDropInteraction, sessionDidEnter session: UIDropSession) { parent.entered() }
        func dropInteraction(_ interaction: UIDropInteraction, sessionDidUpdate session: UIDropSession) -> UIDropProposal { UIDropProposal(operation: .move) }
        func dropInteraction(_ interaction: UIDropInteraction, performDrop session: UIDropSession) { parent.dropped() }
        func contextMenuInteraction(_ interaction: UIContextMenuInteraction, configurationForMenuAtLocation location: CGPoint) -> UIContextMenuConfiguration? {
            UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { _ in
                var actions: [UIMenuElement] = [UIAction(title: String(localized: "Contact details"), image: UIImage(systemName: "info.circle")) { _ in self.parent.details() }]
                if self.parent.canCall { actions.append(UIAction(title: String(localized: "Message"), image: UIImage(systemName: "message")) { _ in self.parent.message() }) }
                actions.append(UIAction(title: String(localized: "Remove from Favourites"), image: UIImage(systemName: "star.slash"), attributes: self.parent.canRemove ? .destructive : [.destructive, .disabled]) { _ in self.parent.remove() })
                return UIMenu(children: actions)
            }
        }
    }
}

private struct FavouritePortrait: View {
    let contact: Contact
    var body: some View {
        GeometryReader { geometry in
            ZStack {
                if let photo = contact.photo, let data = Data(base64Encoded: photo), let image = UIImage(data: data) {
                    Image(uiImage: image).resizable().scaledToFill()
                } else {
                    LinearGradient(colors: [Color(.systemGray3), Color(.systemGray)], startPoint: .top, endPoint: .bottom)
                    if let initials = AvatarImage.initials(contact.name) {
                        Text(initials).font(.system(size: min(geometry.size.width * 0.36, 36), weight: .medium)).foregroundStyle(.white)
                    } else {
                        Image(systemName: "person.fill").font(.title).foregroundStyle(.white)
                    }
                }
            }
            .frame(width: geometry.size.width, height: geometry.size.height).clipped()
        }
        .aspectRatio(2 / 3, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
    }
}

private struct FavouriteStack: View {
    let contacts: [Contact]
    var body: some View {
        GeometryReader { geometry in
            ZStack {
                Color(.secondarySystemFill)
                let size = (geometry.size.width - 18) / 2
                LazyVGrid(columns: [GridItem(.fixed(size), spacing: 4), GridItem(.fixed(size), spacing: 4)], spacing: 4) {
                    ForEach(Array(contacts.prefix(4))) { contact in
                        FavouritePortrait(contact: contact).frame(width: size, height: size * 1.5)
                    }
                }
            }
            .frame(width: geometry.size.width, height: geometry.size.height).clipped()
        }
        .aspectRatio(2 / 3, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
    }
}

struct ContactDetailView: View {
    @Environment(\.appModel) private var model
    /// The contact as it was when the row was tapped; the live copy follows edits and re-syncs.
    let original: Contact
    @State private var editing = false
    @State private var confirmBlock = false

    init(contact: Contact) { original = contact }
    private var contact: Contact { model.data.contacts.first { $0.id == original.id } ?? original }

    var body: some View { WithPerceptionTracking { bodyContent } }

    @ViewBuilder private var bodyContent: some View {
        List {
            Section {
                VStack(spacing: 10) {
                    Avatar(name: contact.name, photo: contact.photo, size: 96)
                    Text(contact.name).font(.title2.weight(.semibold))
                }
                .frame(maxWidth: .infinity)
                .listRowBackground(Color.clear)
            }
            Section {
                ForEach(contact.phones, id: \.self) { p in
                    HStack {
                        VStack(alignment: .leading) {
                            Group {
                                if let label = p.label, !label.trimmingCharacters(in: .whitespaces).isEmpty { Text(verbatim: label) }
                                else { Text(LocalizedStringKey(p.type.capitalized)) }
                            }
                            .font(.caption).foregroundStyle(.secondary)
                            Text(model.formatted(p.n)).environment(\.layoutDirection, .leftToRight)
                        }
                        Spacer()
                        Button { openThread(p.n) } label: { Image(systemName: "message.fill").accessibilityLabel(Text("Message")) }.buttonStyle(.borderless)
                        Button { model.call(p.n, rememberedFor: p.n) } label: { Image(systemName: "phone.fill").accessibilityLabel(Text("Call")) }
                            .buttonStyle(.borderless).padding(.leading, 12)
                    }
                }
                ForEach(contact.emails, id: \.self) { e in
                    VStack(alignment: .leading) {
                        Text("Email").font(.caption).foregroundStyle(.secondary)
                        Text(e)
                    }
                }
            }
            if !contact.phones.isEmpty {
                Section {
                    // Like Contacts: one row for the whole contact (all of its numbers).
                    let blocked = contact.phones.contains { model.isBlocked($0.n) }
                    Button(role: blocked ? nil : .destructive) {
                        if blocked { for p in contact.phones where model.isBlocked(p.n) { model.setBlocked(p.n, false) } }
                        else { confirmBlock = true }
                    } label: {
                        Text(blocked ? "Unblock this Caller" : "Block this Caller").foregroundStyle(blocked ? Color.accentColor : .red)
                    }
                    .disabled(!model.linkState.isConnected)
                    .accessibilityIdentifier("contact.block")
                }
            }
        }
        .accessibilityIdentifier("contact.detail")
        .confirmationDialog(contact.name, isPresented: $confirmBlock, titleVisibility: .visible) {
            Button("Block Contact", role: .destructive) { for p in contact.phones { model.setBlocked(p.n, true) } }
        } message: {
            Text("You will not receive phone calls or messages from people on the block list.")
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                Button { model.setStarred(contact.id, !contact.starred) } label: {
                    Image(systemName: contact.starred ? "star.fill" : "star").foregroundStyle(contact.starred ? .yellow : .accentColor)
                }
                .accessibilityLabel(Text(contact.starred ? "Remove from Favourites" : "Add to Favourites"))
                .disabled(!model.linkState.isConnected)
                .accessibilityIdentifier("contact.star")
            }
            ToolbarItem(placement: .navigationBarTrailing) {
                Button("Edit") { editing = true }.disabled(!model.linkState.isConnected)
                    .accessibilityIdentifier("contact.edit")
            }
        }
        .sheet(isPresented: $editing) {
            EditContactView(contact: contact).environment(\.appModel, AppModel.shared).environment(\.router, Router.shared)
        }
    }

    private func openThread(_ number: String) {
        if let t = model.thread(for: number) {
            Router.shared.open(thread: t)
        } else {
            Router.shared.compose(to: number)   // no conversation yet: a new message to this number
        }
    }
}

struct AddContactView: View {
    @Environment(\.appModel) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var phone = ""
    @State private var type = "mobile"
    @State private var email = ""

    var body: some View { WithPerceptionTracking { bodyContent } }

    @ViewBuilder private var bodyContent: some View {
        NavigationStack {
            Form {
                Section { TextField("Name", text: $name) }
                Section {
                    TextField("Phone", text: $phone).keyboardType(.phonePad)
                    Picker("Type", selection: $type) {
                        Text("Mobile").tag("mobile"); Text("Home").tag("home"); Text("Work").tag("work"); Text("Other").tag("other")
                    }
                    TextField("Email", text: $email).keyboardType(.emailAddress).textInputAutocapitalization(.never)
                }
                Section { Text("The contact is saved on your Android phone.").font(.footnote).foregroundStyle(.secondary) }
            }
            .scrollDismissesKeyboard(.interactively)
            .keyboardDoneButton()
            .navigationTitle("New contact")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        model.addContact(name: name, phones: phone.isEmpty ? [] : [Phone(n: phone, type: type)],
                                         emails: email.isEmpty ? [] : [email])
                        dismiss()
                    }
                    .disabled(name.isEmpty || (phone.isEmpty && email.isEmpty))
                }
            }
        }
    }
}

/// Edit an existing contact, laid out like the iOS Contacts editor: name, then phone and e-mail rows that
/// can be added, retyped and removed. Saving rewrites the contact on the Android phone.
struct EditContactView: View {
    @Environment(\.appModel) private var model
    @Environment(\.dismiss) private var dismiss
    let contact: Contact

    /// `label`: the number's custom kind from the Android phone ("Satellite"); kept unless another kind is picked.
    struct PhoneRow: Identifiable { let id = UUID(); var number: String; var type: String; var label: String? = nil }
    private struct EmailRow: Identifiable { let id = UUID(); var address: String }
    @State private var name = ""
    @State private var phones: [PhoneRow] = []
    @State private var emails: [EmailRow] = []
    private let types = ["mobile", "home", "work", "main", "other"]

    /// Picker tag for "keep the custom kind" (never sent: it goes out as type "other" with the label).
    static let custom = "custom"

    /// What the Android phone stores: a kept custom kind is sent with its label; picking a standard kind for a
    /// custom one sends an empty label (clears it); otherwise no label (protocol §5 contact.update).
    static func phone(from row: PhoneRow) -> Phone {
        let n = row.number.trimmingCharacters(in: .whitespaces)
        if row.type == custom, let label = row.label { return Phone(n: n, type: "other", label: label) }
        return Phone(n: n, type: row.type, label: row.label != nil ? "" : nil)
    }

    var body: some View { WithPerceptionTracking { bodyContent } }

    @ViewBuilder private var bodyContent: some View {
        NavigationStack {
            Form {
                Section {
                    HStack { Spacer(); Avatar(name: name.isEmpty ? contact.name : name, photo: contact.photo, size: 80); Spacer() }
                        .listRowBackground(Color.clear)
                    TextField("Name", text: $name)
                }
                Section {
                    ForEach($phones) { $p in
                        HStack {
                            Picker("", selection: $p.type) {
                                if let label = p.label { Text(verbatim: label).tag(Self.custom) }
                                ForEach(types, id: \.self) { Text(LocalizedStringKey($0.capitalized)).tag($0) }
                            }
                            .labelsHidden().fixedSize()
                            TextField("Phone", text: $p.number).keyboardType(.phonePad)
                                .environment(\.layoutDirection, .leftToRight)
                        }
                    }
                    .onDelete { phones.remove(atOffsets: $0) }
                    Button { phones.append(PhoneRow(number: "", type: "mobile")) } label: {
                        Label("Add phone", systemImage: "plus.circle.fill")
                    }
                }
                Section {
                    ForEach($emails) { $e in
                        TextField("Email", text: $e.address).keyboardType(.emailAddress).textInputAutocapitalization(.never)
                    }
                    .onDelete { emails.remove(atOffsets: $0) }
                    Button { emails.append(EmailRow(address: "")) } label: {
                        Label("Add email", systemImage: "plus.circle.fill")
                    }
                }
                Section { Text("Changes are saved on your Android phone.").font(.footnote).foregroundStyle(.secondary) }
            }
            .scrollDismissesKeyboard(.interactively)
            .keyboardDoneButton()
            .navigationTitle("Edit contact")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") {
                        let ps = phones.map { Self.phone(from: $0) }.filter { !$0.n.isEmpty }
                        let es = emails.map { $0.address.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                        model.updateContact(id: contact.id, name: name.trimmingCharacters(in: .whitespaces), phones: ps, emails: es)
                        dismiss()
                    }
                    .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || !model.linkState.isConnected)
                }
            }
            .onAppear {
                name = contact.name
                phones = contact.phones.map { p in
                    let label = p.label.flatMap { $0.trimmingCharacters(in: .whitespaces).isEmpty ? nil : $0 }
                    return PhoneRow(number: p.n, type: label != nil ? Self.custom : (types.contains(p.type) ? p.type : "other"), label: label)
                }
                emails = contact.emails.map { EmailRow(address: $0) }
            }
        }
    }
}
