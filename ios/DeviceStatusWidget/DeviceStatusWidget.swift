import ActivityKit
import SwiftUI
import WidgetKit

@main
struct DeviceStatusWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: DeviceStatusAttributes.self) { context in
            HStack {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Android device").font(.headline)
                    Text(LocalizedStringKey(context.isStale ? "Status out of date" : "Connected"))
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                details(context.state, stale: context.isStale)
            }
            .padding()
            .widgetURL(URL(string: "tether://status"))
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    VStack(alignment: .leading) {
                        signal(context.state, stale: context.isStale)
                        Text(context.isStale ? String(localized: "Out of date") : (context.state.network ?? String(localized: "Network unknown")))
                            .font(.caption)
                    }
                }
                DynamicIslandExpandedRegion(.trailing) {
                    VStack(alignment: .trailing) {
                        battery(context.state, stale: context.isStale)
                        Text(context.isStale ? "" : String(localized: context.state.charging ? "Charging" : "Not charging"))
                            .font(.caption)
                    }
                }
                DynamicIslandExpandedRegion(.bottom) {
                    Text(LocalizedStringKey(context.isStale ? "Status out of date" : "Connected"))
                        .font(.caption).foregroundStyle(.secondary)
                }
            } compactLeading: {
                EmptyView()
            } compactTrailing: {
                signal(context.state, stale: context.isStale)
            } minimal: {
                signal(context.state, stale: context.isStale)
            }
            .widgetURL(URL(string: "tether://status"))
        }
    }

    @ViewBuilder private func signal(_ state: DeviceStatusAttributes.ContentState, stale: Bool) -> some View {
        if stale {
            Image(systemName: "exclamationmark.circle")
        } else if let level = state.signal, state.service == nil || state.service == "in" {
            HStack(alignment: .bottom, spacing: 2) {
                ForEach(0..<4) { bar in
                    RoundedRectangle(cornerRadius: 1).fill(bar < level ? Color.primary : Color.secondary.opacity(0.35))
                        .frame(width: 3, height: CGFloat(4 + bar * 3))
                }
            }.accessibilityLabel("Signal \(level) of 4 bars")
        } else {
            Image(systemName: "antenna.radiowaves.left.and.right.slash")
                .accessibilityLabel("Cellular signal unavailable")
        }
    }

    @ViewBuilder private func battery(_ state: DeviceStatusAttributes.ContentState, stale: Bool) -> some View {
        if stale {
            Text("—")
        } else {
            HStack(spacing: 2) {
                if state.charging { Image(systemName: "bolt.fill") }
                Text(state.battery.map { "\($0)%" } ?? "—").monospacedDigit()
            }.font(.caption.bold())
        }
    }

    private func details(_ state: DeviceStatusAttributes.ContentState, stale: Bool) -> some View {
        VStack(alignment: .trailing, spacing: 6) {
            HStack { signal(state, stale: stale); Text(stale ? "" : (state.network ?? "")) }
            HStack { battery(state, stale: stale); if !stale { Text(LocalizedStringKey(state.charging ? "Charging" : "Not charging")) } }
        }.font(.caption)
    }
}
