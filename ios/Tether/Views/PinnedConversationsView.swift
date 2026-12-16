import Contacts
import Perception
import SwiftUI
import TetherCore

/// Pins belong to this client. The normal conversation model remains the source of messages and unread state.
struct PinnedConversationsGrid: View {
    @Environment(\.appModel) private var model
    let conversations: [Conversation]
    let open: (Int64) -> Void
    let delete: (Conversation) -> Void
    let block: (String) -> Void
    @State private var dragged: Int64?
    @State private var draft: [Int64] = []
    @State private var cards: [String: PinnedContactCard] = [:]
    @ScaledMetric(relativeTo: .title) private var avatarSize: CGFloat = 88
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 8, alignment: .top), count: 3)

    private var ordered: [Conversation] {
        guard dragged != nil else { return conversations }
        let lookup = Dictionary(conversations.map { ($0.thread, $0) }, uniquingKeysWith: { first, _ in first })
        let found = draft.compactMap { lookup[$0] }
        let present = Set(found.map(\.thread))
        return found + conversations.filter { !present.contains($0.thread) }
    }

    var body: some View { WithPerceptionTracking {
        LazyVGrid(columns: columns, spacing: 22) {
            ForEach(ordered) { conversation in
                let local = cards[PhoneNumber.matchKey(conversation.address)]
                let name = local?.name.isEmpty == false ? local!.name : model.displayName(conversation.address)
                let photo = local?.photo ?? model.photo(for: conversation.address).flatMap { Data(base64Encoded: $0) }
                VStack(spacing: 6) {
                    ZStack(alignment: .topTrailing) {
                        PinnedAvatarInteraction(thread: conversation.thread, name: name, photo: photo,
                            muted: model.isMuted(conversation.thread), blocked: model.isBlocked(conversation.address),
                            open: { open(conversation.thread) }, unpin: { model.setPinned(conversation.thread, false) },
                            toggleMute: { model.setMuted(conversation.thread, !model.isMuted(conversation.thread)) },
                            toggleBlock: {
                                if model.isBlocked(conversation.address) { model.setBlocked(conversation.address, false) }
                                else { block(conversation.address) }
                            }, delete: { delete(conversation) },
                            begin: {
                                draft = conversations.map(\.thread)
                                dragged = conversation.thread
                                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                            },
                            entered: {
                                guard let id = dragged, id != conversation.thread,
                                      let from = draft.firstIndex(of: id), let to = draft.firstIndex(of: conversation.thread) else { return }
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    draft.move(fromOffsets: IndexSet(integer: from), toOffset: to > from ? to + 1 : to)
                                }
                                UISelectionFeedbackGenerator().selectionChanged()
                            },
                            dropped: {
                                guard dragged != nil else { return }
                                // An Unread filter may show only some pins: reorder those slots, retaining the others.
                                let subset = Set(draft)
                                var iterator = draft.makeIterator()
                                let all = model.pinnedConversations.map(\.thread).map { subset.contains($0) ? (iterator.next() ?? $0) : $0 }
                                model.setPinnedOrder(all)
                                dragged = nil
                            }, ended: { dragged = nil })
                            .frame(width: min(avatarSize, 105), height: min(avatarSize, 105))
                            .opacity(dragged == conversation.thread ? 0.5 : 1)
                        if conversation.unread > 0 {
                            Circle().fill(Color.blue).frame(width: 14, height: 14)
                                .overlay(Circle().stroke(Color(.systemBackground), lineWidth: 2))
                                .offset(x: 2, y: 1)
                                .accessibilityLabel(Text("Unread"))
                        }
                    }
                    .overlay(alignment: .top) {
                        if conversation.unread > 0, let unread = latestUnread(conversation.thread) {
                            Text(MessageText.plain(unread.body))
                                .font(.caption2).lineLimit(2)
                                .padding(.horizontal, 7).padding(.vertical, 4)
                                .background(Color(.secondarySystemBackground), in: Capsule())
                                .shadow(color: .black.opacity(0.12), radius: 3, y: 1)
                                .offset(y: -14)
                                .allowsHitTesting(false)
                                .accessibilityIdentifier("pinned.preview.\(conversation.thread)")
                        }
                    }
                    Text(name).font(.caption.weight(.medium)).lineLimit(2).multilineTextAlignment(.center)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .top)
                }
                .frame(maxWidth: .infinity, alignment: .top)
            }
        }
        .task(id: Set(conversations.map { PhoneNumber.matchKey($0.address) })) {
            #if DEBUG
            if AppModel.demoMode { return }
            #endif
            let store = CNContactStore()
            if CNContactStore.authorizationStatus(for: .contacts) == .notDetermined {
                _ = try? await store.requestAccess(for: .contacts)
            }
            let status = CNContactStore.authorizationStatus(for: .contacts)
            guard status == .authorized || ({ if #available(iOS 18, *) { return status == .limited }; return false }()) else { cards = [:]; return }
            let keys = Set(conversations.map { PhoneNumber.matchKey($0.address) })
            cards = (try? await Task.detached(priority: .userInitiated) { try PinnedContactCard.read(wanted: keys) }.value) ?? [:]
        }
        .onDisappear { dragged = nil }
    } }

    private func latestUnread(_ thread: Int64) -> Sms? {
        let seen = model.data.readUpTo[thread] ?? 0
        return model.messages(thread: thread).last { $0.incoming && !$0.read && $0.id > seen }
    }
}

/// Fetch full images only for unambiguous matches; retain the Android contact when access is denied or limited.
private struct PinnedContactCard: Sendable {
    let name: String
    let photo: Data?
    nonisolated static func read(wanted: Set<String>) throws -> [String: PinnedContactCard] {
        guard !wanted.isEmpty else { return [:] }
        let store = CNContactStore()
        let keys: [CNKeyDescriptor] = [CNContactPhoneNumbersKey as CNKeyDescriptor,
            CNContactNicknameKey as CNKeyDescriptor, CNContactOrganizationNameKey as CNKeyDescriptor,
            CNContactFormatter.descriptorForRequiredKeys(for: .fullName)]
        var owners: [String: String] = [:]
        var cards: [String: PinnedContactCard] = [:]
        var ambiguous = Set<String>()
        try store.enumerateContacts(with: CNContactFetchRequest(keysToFetch: keys)) { c, _ in
            let full = CNContactFormatter.string(from: c, style: .fullName) ?? ""
            let name = [c.nickname, full, c.organizationName].first { !$0.isEmpty } ?? ""
            for phone in c.phoneNumbers {
                let key = PhoneNumber.matchKey(phone.value.stringValue)
                guard !key.isEmpty, wanted.contains(key) else { continue }
                if let owner = owners[key], owner != c.identifier { ambiguous.insert(key); continue }
                owners[key] = c.identifier
                cards[key] = PinnedContactCard(name: name, photo: nil)
            }
        }
        for key in ambiguous { cards.removeValue(forKey: key) }
        for (key, card) in cards {
            guard let id = owners[key], let c = try? store.unifiedContact(withIdentifier: id, keysToFetch: [CNContactImageDataKey as CNKeyDescriptor]) else { continue }
            cards[key] = PinnedContactCard(name: card.name, photo: c.imageData)
        }
        return cards
    }
}

/// UIKit isolates the preview and drag interaction to one avatar inside the list's single grid row.
private struct PinnedAvatarInteraction: UIViewRepresentable {
    let thread: Int64
    let name: String
    let photo: Data?
    let muted: Bool
    let blocked: Bool
    let open: () -> Void
    let unpin: () -> Void
    let toggleMute: () -> Void
    let toggleBlock: () -> Void
    let delete: () -> Void
    let begin: () -> Void
    let entered: () -> Void
    let dropped: () -> Void
    let ended: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }
    func makeUIView(context: Context) -> AvatarView {
        let view = AvatarView()
        view.addGestureRecognizer(UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tap)))
        let drag = UIDragInteraction(delegate: context.coordinator); drag.isEnabled = true; view.addInteraction(drag)
        view.addInteraction(UIDropInteraction(delegate: context.coordinator))
        view.addInteraction(UIContextMenuInteraction(delegate: context.coordinator))
        return view
    }
    func updateUIView(_ view: AvatarView, context: Context) {
        context.coordinator.parent = self
        view.configure(name: name, photo: photo)
        view.isAccessibilityElement = true; view.accessibilityTraits = .button
        view.accessibilityLabel = name; view.accessibilityIdentifier = "pinned.\(thread)"
        view.activate = { open(); return true }
    }
    final class AvatarView: UIView {
        private let image = UIImageView()
        private let initials = UILabel()
        private let gradient = CAGradientLayer()
        var activate: (() -> Bool)?
        override init(frame: CGRect) {
            super.init(frame: frame)
            clipsToBounds = true
            gradient.colors = [UIColor.systemGray3.cgColor, UIColor.systemGray.cgColor]; layer.addSublayer(gradient)
            image.contentMode = .scaleAspectFill; image.clipsToBounds = true; addSubview(image)
            initials.textColor = .white; initials.textAlignment = .center; addSubview(initials)
        }
        required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }
        override func layoutSubviews() {
            super.layoutSubviews(); layer.cornerRadius = min(bounds.width, bounds.height) / 2
            gradient.frame = bounds; image.frame = bounds; initials.frame = bounds
            initials.font = .systemFont(ofSize: bounds.width * 0.36, weight: .medium)
        }
        func configure(name: String, photo: Data?) {
            image.image = photo.flatMap(UIImage.init(data:))
            initials.isHidden = image.image != nil
            initials.text = AvatarImage.initials(name) ?? "●"
        }
        override func accessibilityActivate() -> Bool { activate?() ?? false }
    }
    private final class DragToken: NSObject {}
    final class Coordinator: NSObject, UIDragInteractionDelegate, UIDropInteractionDelegate, UIContextMenuInteractionDelegate {
        var parent: PinnedAvatarInteraction
        private var isDragging = false
        private var suppressUntil = Date.distantPast
        init(_ parent: PinnedAvatarInteraction) { self.parent = parent }
        @objc func tap() { if !isDragging && Date() >= suppressUntil { parent.open() } }
        func dragInteraction(_ interaction: UIDragInteraction, itemsForBeginning session: UIDragSession) -> [UIDragItem] {
            isDragging = true; parent.begin(); session.localContext = DragToken()
            return [UIDragItem(itemProvider: NSItemProvider(object: String(parent.thread) as NSString))]
        }
        func dragInteraction(_ interaction: UIDragInteraction, session: UIDragSession, didEndWith operation: UIDropOperation) {
            isDragging = false; suppressUntil = Date().addingTimeInterval(0.4); parent.ended()
        }
        func dropInteraction(_ interaction: UIDropInteraction, canHandle session: UIDropSession) -> Bool { session.localDragSession?.localContext is DragToken }
        func dropInteraction(_ interaction: UIDropInteraction, sessionDidEnter session: UIDropSession) { parent.entered() }
        func dropInteraction(_ interaction: UIDropInteraction, sessionDidUpdate session: UIDropSession) -> UIDropProposal { UIDropProposal(operation: .move) }
        func dropInteraction(_ interaction: UIDropInteraction, performDrop session: UIDropSession) { parent.dropped() }
        func contextMenuInteraction(_ interaction: UIContextMenuInteraction, configurationForMenuAtLocation location: CGPoint) -> UIContextMenuConfiguration? {
            UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { _ in
                UIMenu(children: [
                    UIAction(title: String(localized: "Unpin"), image: UIImage(systemName: "pin.slash")) { _ in self.parent.unpin() },
                    UIAction(title: self.parent.muted ? String(localized: "Show Alerts") : String(localized: "Hide Alerts"), image: UIImage(systemName: self.parent.muted ? "bell" : "bell.slash")) { _ in self.parent.toggleMute() },
                    UIAction(title: self.parent.blocked ? String(localized: "Unblock") : String(localized: "Block"), image: UIImage(systemName: "hand.raised")) { _ in self.parent.toggleBlock() },
                    UIAction(title: String(localized: "Delete"), image: UIImage(systemName: "trash"), attributes: .destructive) { _ in self.parent.delete() },
                ])
            }
        }
    }
}
