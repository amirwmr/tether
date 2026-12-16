import ActivityKit
import Foundation

@available(iOS 16.2, *)
struct DeviceStatusAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        var signal: Int?
        var network: String?
        var service: String?
        var battery: Int?
        var charging: Bool
    }
}
