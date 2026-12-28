import XCTest
import TetherCore
@testable import Tether

@MainActor
final class DisplayTests: XCTestCase {
    #if DEBUG
    func testAutomatedCallActionsOnlyAcceptTestNumbers() {
        for digit in 1...9 { XCTAssertTrue(AppModel.isDebugTestNumber("+1000000000\(digit)")) }
        for other in ["", "+10000000000", "10000000001", "+100000000011", "+10000000001 ", "+15550101"] {
            XCTAssertFalse(AppModel.isDebugTestNumber(other))
        }
    }
    func testReceiptRequiresAnIsolatedTestThread() {
        let token = UUID()
        let marker = "Receipt-" + token.uuidString
        let test = sms(1, thread: 7, body: marker)
        XCTAssertEqual(AppModel.testReceiptThread([test], token: token), 7)
        XCTAssertNil(AppModel.testReceiptThread([test], token: UUID()))
        XCTAssertNil(AppModel.testReceiptThread([test, sms(2, thread: 7)], token: token))
        XCTAssertNil(AppModel.testReceiptThread([sms(1, thread: 7, addr: "other", body: marker)], token: token))
    }
    #endif

    func testProfileRenewal() throws {
        let now = Date(timeIntervalSince1970: 100000)
        for days in [3, 7] {
            let expiry = now.addingTimeInterval(Double(days * 86400))
            let plist = try PropertyListSerialization.data(fromPropertyList: ["ExpirationDate": expiry], format: .xml, options: 0)
            XCTAssertEqual(Signing.expiration(in: Data([1]) + plist + Data([2])), expiry)
            XCTAssertEqual(Signing.reminderDelay(expiry: expiry, now: now), Double((days - 1) * 86400))
        }
        XCTAssertNil(Signing.expiration(in: Data()))
        XCTAssertNil(Signing.reminderDelay(expiry: now, now: now))
    }

    func testBatteryStepsAndRecharge() {
        XCTAssertEqual(BatteryAlert.choices, [0, 10, 15, 20, 25, 30, 40, 50])
        for (level, expected) in [(21, nil), (20, 20), (16, 20), (15, 15), (12, 15), (0, 0), (-1, nil)] {
            XCTAssertEqual(BatteryAlert.step(level: level, charging: false, threshold: 20), expected)
            XCTAssertNil(BatteryAlert.step(level: level, charging: true, threshold: 20))
            XCTAssertNil(BatteryAlert.step(level: level, charging: false, threshold: 0))
        }
        XCTAssertTrue(BatteryAlert.shouldAlert(step: 20, last: nil))
        XCTAssertFalse(BatteryAlert.shouldAlert(step: 20, last: 20))
        XCTAssertFalse(BatteryAlert.shouldAlert(step: 20, last: 15))
        XCTAssertTrue(BatteryAlert.shouldAlert(step: 15, last: 20))
    }

    var m: AppModel { AppModel.shared }
    override func setUp() async throws { await MainActor.run { AppModel.shared.resetForTests() } }

    /// An unknown number is wrapped in a left-to-right isolate so "+…" keeps its plus sign in Persian layout.
    func testUnknownNumberInIsolate() {
        let s = m.displayName("+10000000001")
        XCTAssertTrue(s.hasPrefix("\u{2066}") && s.hasSuffix("\u{2069}"))
        XCTAssertTrue(s.filter(\.isNumber).hasSuffix("10000000001"))
    }

    /// A contact's name is shown as is (no isolate), matched in any notation.
    func testContactName() {
        var s = Snapshot(); s.contacts = [Contact(id: 1, name: "Test Person", phones: [Phone(n: "+1 (000) 000-0001")])]
        m.resetForTests(s)
        XCTAssertEqual(m.displayName("+10000000001"), "Test Person")
    }

    /// A Recents row shows the contact's name even when the call log's name is blank or stale, else the number.
    func testRecentTitle() throws {
        var s = Snapshot(); s.contacts = [Contact(id: 1, name: "Test Person", phones: [Phone(n: "+10000000001")])]
        m.resetForTests(s)
        let blank = try JSONDecoder().decode(CallEntry.self, from: Data(#"{"id":1,"num":"+10000000001","name":"","date":1,"dur":0,"type":2}"#.utf8))
        XCTAssertEqual(m.title(blank), "Test Person")
        XCTAssertEqual(m.title(CallEntry(id: 2, num: "+10000000001", name: "Old Name", date: 1, dur: 0, type: 2)), "Test Person")
        let stranger = CallEntry(id: 3, num: "+10000000002", name: "", date: 1, dur: 0, type: 2)
        XCTAssertTrue(m.title(stranger).filter(\.isNumber).hasSuffix("10000000002"))
        XCTAssertEqual(m.title(CallEntry(id: 4, num: "+10000000002", name: "Cached", date: 1, dur: 0, type: 2)), "Cached")
    }

    func testEmptyNumberIsUnknown() {
        XCTAssertFalse(m.displayName("").contains("\u{2066}"))
        XCTAssertFalse(m.displayName("").isEmpty)
    }

    /// National numbers are grouped by the default SIM's country, not the iPhone's region.
    func testRegionFromDefaultSim() {
        feed(m, wire(MsgType.status, status(sims: [SimInfo(slot: 0, sub: 3, name: "A", carrier: "C", country: "ir"),
                                                   SimInfo(slot: 1, sub: 2, name: "B", carrier: "D", country: "us")], defaultSub: 2)))
        XCTAssertEqual(m.numberRegion, "us")
        XCTAssertEqual(m.formatted("2025550123"), PhoneFormat.format("2025550123", region: "us"))
        feed(m, wire(MsgType.status, status(sims: [SimInfo(slot: 0, sub: 3, name: "A", carrier: "C", country: "ir")], defaultSub: 2)))
        XCTAssertEqual(m.numberRegion, "ir", "default SIM without a country: the first SIM that has one")
    }

    /// Short codes and USSD codes are shown unchanged.
    func testShortCodesUnchanged() {
        XCTAssertEqual(m.formatted("*140#"), "*140#")
        XCTAssertEqual(m.formatted("7000"), "7000")
    }
}
