import ActivityKit
import Foundation
import TetherCore
import UIKit

/// Local activities only: never start a connection or a background task to keep this display alive.
@available(iOS 16.2, *)
@MainActor
final class DeviceStatusActivity {
    static let shared = DeviceStatusActivity()
    static let preferenceKey = "deviceStatusLiveActivity"
    private var lastRefresh = Date.distantPast
    private var lastState: DeviceStatusAttributes.ContentState?
    private var operation: Task<Void, Never>?

    var enabled: Bool {
        get { UserDefaults.standard.bool(forKey: Self.preferenceKey) }
        set { UserDefaults.standard.set(newValue, forKey: Self.preferenceKey) }
    }

    static func state(from status: StatusBody) -> DeviceStatusAttributes.ContentState {
        let sim = status.sims.first(where: { $0.sub == status.defaultSub }) ?? status.sims.first
        return .init(signal: sim.map { min(4, max(0, $0.signal)) }, network: sim?.net,
                     service: sim?.service, battery: (0...100).contains(status.battery) ? status.battery : nil,
                     charging: status.charging)
    }

    func sync(status: StatusBody?, connected: Bool, foreground: Bool, heartbeat: Bool = false) {
        guard enabled, connected else {
            lastState = nil
            lastRefresh = .distantPast
            enqueue { for activity in Activity<DeviceStatusAttributes>.activities { await activity.end(nil, dismissalPolicy: .immediate) } }
            return
        }
        guard let status else { return } // A restored snapshot is not a fresh status.
        let state = Self.state(from: status)
        let now = Date()
        if heartbeat && state == lastState && now.timeIntervalSince(lastRefresh) < 60 { return }
        if !foreground && !heartbeat && state == lastState && now.timeIntervalSince(lastRefresh) < 60 { return }
        lastState = state
        lastRefresh = now
        enqueue {
            let activities = Activity<DeviceStatusAttributes>.activities
            let content = ActivityContent(state: state, staleDate: now.addingTimeInterval(120))
            if let activity = activities.first {
                await activity.update(content)
                for duplicate in activities.dropFirst() { await duplicate.end(nil, dismissalPolicy: .immediate) }
            } else if foreground && UIApplication.shared.applicationState == .active && ActivityAuthorizationInfo().areActivitiesEnabled {
                _ = try? Activity.request(attributes: DeviceStatusAttributes(), content: content, pushType: nil)
            }
        }
    }

    private func enqueue(_ work: @escaping @MainActor () async -> Void) {
        let previous = operation
        operation = Task { await previous?.value; await work() }
    }
}
