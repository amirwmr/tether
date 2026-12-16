import Perception
import SwiftUI
import TetherCore

struct RecentsView: View {
    @Environment(\.appModel) private var model
    @State private var missedOnly = false
    @State private var search = ""
    @State private var blocking: String?
    @State private var clearing = false
    @State private var selectedGroup: RecentGroup?

    /// Calls back on the SIM the call used (as Phone does); an entry without one goes by Link › SIM for calls.
    private func callBack(_ e: CallEntry) {
        if let sub = e.sub { model.dial(e.num, sub: sub) } else { model.call(e.num) }
    }

    private func message(_ num: String) {
        Router.shared.tab = .messages
        if let t = model.thread(for: num) { Router.shared.openThread = t } else { Router.shared.compose(to: num) }
    }

    var body: some View { WithPerceptionTracking { bodyContent } }

    @ViewBuilder private var bodyContent: some View {
        NavigationStack {
            List {
                if search.isEmpty && !model.favourites.isEmpty {
                    FavouritesGrid()
                        .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 12, trailing: 16))
                        .listRowSeparator(.hidden)
                }
                Section("Recents") {
                    ForEach(groups) { group in
                        let e = group.entries[0]
                        HStack(spacing: 12) {
                            Avatar(name: e.name ?? model.displayName(e.num), photo: model.photo(for: e.num), size: 44)
                            VStack(alignment: .leading, spacing: 3) {
                                HStack(spacing: 4) {
                                    Text(e.name ?? model.displayName(e.num)).lineLimit(1)
                                    if group.entries.count > 1 { Text("(\(group.entries.count))").foregroundStyle(.secondary) }
                                }
                                .foregroundStyle(e.type == 3 || e.type == 5 ? Color.red : Color.primary)
                                HStack(spacing: 5) {
                                    Image(systemName: icon(e.type))
                                    Text(callType(e.type))
                                    if let sim = model.simName(e.sub) { Text("· \(sim)") }
                                }.font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer(minLength: 4)
                            Text(shortTime(e.date)).font(.caption).foregroundStyle(.secondary)
                            Button { callBack(e) } label: {
                                Image(systemName: "phone.fill").font(.body)
                                    .frame(width: 40, height: 40)
                                    .background(Color(.tertiarySystemFill), in: Circle())
                            }
                            .buttonStyle(.borderless)
                            .accessibilityLabel(Text("Call back"))
                        }
                        .contentShape(Rectangle())
                        .accessibilityIdentifier("recent.\(e.id)")
                        .onTapGesture { selectedGroup = group }
                        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                            Button(role: .destructive) { model.deleteRecents(group.entries.map(\.id)) } label: { Label("Delete", systemImage: "trash") }
                            Button { message(e.num) } label: { Label("Message", systemImage: "message") }.tint(.teal)
                        }
                        .contextMenu {
                            Button { callBack(e) } label: { Label("Call", systemImage: "phone") }
                            Button { message(e.num) } label: { Label("Message", systemImage: "message") }
                            Button { UIPasteboard.general.string = e.num } label: { Label("Copy", systemImage: "doc.on.doc") }
                            if model.isBlocked(e.num) {
                                Button { model.setBlocked(e.num, false) } label: { Label("Unblock this Caller", systemImage: "hand.raised.slash") }
                            } else {
                                Button(role: .destructive) { blocking = e.num } label: { Label("Block this Caller", systemImage: "hand.raised") }
                            }
                            Button(role: .destructive) { model.deleteRecents(group.entries.map(\.id)) } label: { Label("Delete from Recents", systemImage: "trash") }
                        }
                    }
                }
            }
            .listStyle(.plain)
            .accessibilityIdentifier("recents.list")
            .scrollDismissesKeyboard(.immediately)
            .refreshable { model.requestSync() }
            .onAppear { model.markRecentsSeen() }
            // Seen only while the user can see it: a call missed in the background keeps its badge.
            .onChangeCompat(of: model.data.recents.first?.id) { _ in if Router.shared.tab == .recents && model.appActive { model.markRecentsSeen() } }
            .onChangeCompat(of: model.appActive) { on in if on && Router.shared.tab == .recents { model.markRecentsSeen() } }
            .searchable(text: $search, placement: .navigationBarDrawer(displayMode: .automatic), prompt: Text("Search name or number"))
            .overlay {
                if !search.isEmpty && entries.isEmpty { EmptyStateView(searchText: search) }
            }
            .overlay {
                if model.data.recents.isEmpty && model.favourites.isEmpty { EmptyStateView("No recent calls", systemImage: "clock") }
            }
            .modifier(PrimaryNavigationTitle(title: "Calls"))
            .sheet(item: $selectedGroup) { group in
                NavigationStack {
                    List(group.entries) { e in
                        VStack(alignment: .leading, spacing: 4) {
                            Text(e.name ?? model.displayName(e.num))
                            Text("\(callType(e.type)) · \(Date(millis: e.date).formatted(date: .abbreviated, time: .shortened))").font(.caption).foregroundStyle(.secondary)
                            if e.dur > 0 { Text(Duration.seconds(e.dur).formatted(.time(pattern: .minuteSecond))).font(.caption).foregroundStyle(.secondary) }
                        }
                    }.navigationTitle("Call Details").navigationBarTitleDisplayMode(.inline)
                }
            }
            .confirmationDialog(blocking.map { model.displayName($0) } ?? "",
                                isPresented: Binding(get: { blocking != nil }, set: { if !$0 { blocking = nil } }), titleVisibility: .visible) {
                if let n = blocking { Button("Block Contact", role: .destructive) { model.setBlocked(n, true) } }
            } message: {
                Text("You will not receive phone calls or messages from people on the block list.")
            }
            .confirmationDialog("Clear All Recents", isPresented: $clearing, titleVisibility: .hidden) {
                Button("Clear All Recents", role: .destructive) { model.clearRecents() }
            } message: {
                Text("The call history will be deleted from your Android phone and all your devices.")
            }
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Menu("Edit") {
                        Button("Clear All Recents", role: .destructive) { clearing = true }
                            .disabled(model.data.recents.isEmpty || !model.linkState.isConnected)
                            .accessibilityIdentifier("recents.clear")
                    }
                    .tint(.primary)
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Menu {
                        Picker("Calls", selection: $missedOnly) {
                            Text("All").tag(false)
                            Text("Missed").tag(true)
                        }
                    } label: { Image(systemName: "line.3.horizontal.decrease.circle") }
                    .accessibilityLabel(Text("Filter calls"))
                    .accessibilityIdentifier("recents.filter")
                    .tint(.primary)
                }
            }
        }
    }

    private var entries: [CallEntry] {
        var list = model.data.recents
        if missedOnly { list = list.filter { $0.type == 3 || $0.type == 5 } }
        if !search.isEmpty {
            list = list.filter { e in SearchText.matches(search, names: [e.name ?? "", model.name(for: e.num) ?? ""], numbers: [e.num]) }
        }
        return Array(list.prefix(500))
    }

    private var groups: [RecentGroup] {
        var result: [RecentGroup] = []
        let positions = Dictionary(model.data.recents.enumerated().map { ($0.element.id, $0.offset) }, uniquingKeysWith: { first, _ in first })
        for entry in entries {
            if let last = result.indices.last, let previous = result[last].entries.last,
               PhoneNumber.matchKey(previous.num) == PhoneNumber.matchKey(entry.num),
               positions[previous.id].map({ $0 + 1 }) == positions[entry.id],
               previous.type == entry.type, previous.sub == entry.sub,
               Calendar.current.isDate(Date(millis: previous.date), inSameDayAs: Date(millis: entry.date)) {
                result[last].entries.append(entry)
            } else { result.append(RecentGroup(entries: [entry])) }
        }
        return result
    }

    private func callType(_ type: Int) -> String {
        switch type {
        case 1: String(localized: "Incoming")
        case 2: String(localized: "Outgoing")
        case 3, 5: String(localized: "Missed")
        case 6: String(localized: "Blocked")
        default: String(localized: "Call")
        }
    }

    private func icon(_ type: Int) -> String {
        switch type {
        case 1: "phone.arrow.down.left"
        case 2: "phone.arrow.up.right"
        case 3, 5: "phone.down"
        case 6: "nosign"
        default: "phone"
        }
    }
}

private struct RecentGroup: Identifiable {
    var entries: [CallEntry]
    var id: Int64 { entries[0].id }
}

struct KeypadView: View {
    @Environment(\.appModel) private var model
    @Environment(\.router) private var router
    @State private var number = ""
    @State private var longPressedZero = false
    @State private var sub: Int?

    private let keys: [[(String, String)]] = [
        [("1", ""), ("2", "ABC"), ("3", "DEF")],
        [("4", "GHI"), ("5", "JKL"), ("6", "MNO")],
        [("7", "PQRS"), ("8", "TUV"), ("9", "WXYZ")],
        [("*", ""), ("0", "+"), ("#", "")],
    ]

    var body: some View { WithPerceptionTracking { bodyContent } }

    @ViewBuilder private var bodyContent: some View {
        VStack(spacing: 18) {
            Spacer()
            Text(number.isEmpty ? " " : model.formatted(number))
                .font(.system(size: 36, weight: .regular, design: .rounded))
                .lineLimit(1).minimumScaleFactor(0.5)
                .environment(\.layoutDirection, .leftToRight)
                .accessibilityIdentifier("keypad.number")
                .contextMenu {
                    Button { if let s = UIPasteboard.general.string { number = PhoneNumber.digits(s) } } label: {
                        Label("Paste", systemImage: "doc.on.clipboard")
                    }
                }
            if let name = model.name(for: number), !number.isEmpty {
                Text(name).font(.subheadline).foregroundStyle(.secondary)
            } else {
                Button { if let s = UIPasteboard.general.string { number = PhoneNumber.digits(s) } } label: {
                    Label("Paste", systemImage: "doc.on.clipboard").font(.caption)
                }
            }
            SimPicker(sub: $sub)
            VStack(spacing: 14) {
                ForEach(keys.indices, id: \.self) { r in
                    HStack(spacing: 26) {
                        ForEach(keys[r], id: \.0) { k in
                            Button { UIImpactFeedbackGenerator(style: .light).impactOccurred(); if k.0 == "0" && longPressedZero { longPressedZero = false } else { longPressedZero = false; number.append(k.0) } } label: {
                                VStack(spacing: 0) {
                                    Text(k.0).font(.system(size: 32, weight: .regular, design: .rounded))
                                    Text(k.1).font(.system(size: 9, weight: .semibold)).foregroundStyle(.secondary)
                                }
                                .frame(width: 78, height: 78)
                                .modifier(KeypadGlass())
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("key.\(k.0)")
                            // Hold 0 for "+" (the tap that ends the hold must not add a 0 as well).
                            .simultaneousGesture(LongPressGesture().onEnded { _ in if k.0 == "0" { number.append("+"); longPressedZero = true } })
                        }
                    }
                }
            }
            .environment(\.layoutDirection, .leftToRight)
            HStack(spacing: 26) {
                Color.clear.frame(width: 78, height: 78)
                // A carrier code (*100#, *140*1#…) is a USSD request, answered in the USSD sheet, not a call: dialed as a
                // call it ran on the Android phone's own screen and nothing came back here (owner, 2026-12-01).
                Button { if UssdCode.isValid(number) { model.startUssd(number, sub: sub) } else { model.dial(number, sub: sub) } } label: {
                    Image(systemName: "phone.fill").font(.system(size: 30)).foregroundStyle(.white).accessibilityLabel(Text("Call"))
                        .frame(width: 78, height: 78).modifier(KeypadGlass(tint: .green))
                }
                .disabled(number.isEmpty || !model.linkState.isConnected)
                .accessibilityIdentifier("keypad.call")
                Button { UIImpactFeedbackGenerator(style: .light).impactOccurred(); if !number.isEmpty { number.removeLast() } } label: {
                    Image(systemName: "delete.left").font(.system(size: 24)).frame(width: 78, height: 78).modifier(KeypadGlass()).accessibilityLabel(Text("Delete"))
                }
                // Held: clears the whole number, as in Tether Client and the Phone app (#101).
                .simultaneousGesture(LongPressGesture(minimumDuration: 0.6).onEnded { _ in number = "" })
                .accessibilityIdentifier("keypad.delete")
                .accessibilityAction(named: Text("Clear")) { number = "" }
                .opacity(number.isEmpty ? 0 : 1)
            }
            .environment(\.layoutDirection, .leftToRight)
            Spacer()
        }
        .onAppear {
            if sub == nil { sub = model.keypadSim }
            #if DEBUG
            // -TetherDemoKeypad <digits>: a typed number, to check the as-you-type grouping.
            let args = ProcessInfo.processInfo.arguments
            if number.isEmpty, let i = args.firstIndex(of: "-TetherDemoKeypad"), i + 1 < args.count { number = args[i + 1] }
            #endif
            takeRouted()
        }
        .onChangeCompat(of: router.keypadNumber) { _ in takeRouted() }
    }

    /// A number from a link the owner did not call yet (cancelled, or the Android phone was not connected).
    private func takeRouted() {
        guard let n = router.keypadNumber else { return }
        number = n
        router.keypadNumber = nil
    }
}

private struct KeypadGlass: ViewModifier {
    var tint: Color? = nil
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    @ViewBuilder func body(content: Content) -> some View {
        if #available(iOS 26.0, *), !reduceTransparency {
            if let tint { content.glassEffect(.regular.tint(tint).interactive(), in: Circle()) }
            else { content.glassEffect(.regular.interactive(), in: Circle()) }
        } else {
            content.background(tint ?? Color(.secondarySystemBackground), in: Circle())
        }
    }
}
