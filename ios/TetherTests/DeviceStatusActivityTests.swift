import XCTest
import TetherCore
@testable import Tether

@available(iOS 16.2, *)
@MainActor
final class DeviceStatusActivityTests: XCTestCase {
    func testDefaultSIMAndBatteryValidation() {
        let first = SimInfo(slot: 0, sub: 1, name: "One", carrier: "", signal: 1)
        let second = SimInfo(slot: 1, sub: 2, name: "Two", carrier: "", signal: 4, net: "5G")
        let status = StatusBody(device: "Phone", battery: 101, charging: true, sims: [first, second],
                                defaultSub: 2, dialer: true, helper: HelperInfo(state: "running"), wifi: true, adbWifi: false)
        let state = DeviceStatusActivity.state(from: status)
        XCTAssertEqual(state.signal, 4)
        XCTAssertEqual(state.network, "5G")
        XCTAssertNil(state.battery)
        XCTAssertTrue(state.charging)
    }

    func testFallbackAndNoSIM() {
        let sim = SimInfo(slot: 0, sub: 1, name: "One", carrier: "", signal: 2)
        var status = StatusBody(device: "Phone", battery: 42, charging: false, sims: [sim], defaultSub: 9,
                                dialer: true, helper: HelperInfo(state: "running"), wifi: true, adbWifi: false)
        XCTAssertEqual(DeviceStatusActivity.state(from: status).signal, 2)
        status.sims = []
        XCTAssertNil(DeviceStatusActivity.state(from: status).signal)
    }
}
