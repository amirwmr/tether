import UserNotifications
import XCTest
import TetherCore
@testable import Tether

/// Declining a call with a text (#71): the ready replies, the SIM the text takes (the call's, not the conversation's),
/// decline before send, the "Declined Call" notice for a call declined on CallKit's screen (none when it was declined
/// with a text from the call screen), and the buttons of the missed and declined calls' notifications.
@MainActor
final class DeclineWithTextTests: XCTestCase {
    var m: AppModel { AppModel.shared }
    private var sent: SentRecorder!
    private var declined: [CallInfo] = []

    override func setUp() async throws {
        await MainActor.run {
            AppModel.shared.resetForTests()
            let c = AppModel.shared.calls
            c.providerDidReset(c.provider)
            c.linkLost()
            sent = SentRecorder(AppModel.shared)
            declined = []
            AppModel.shared.declinedForTests = { [unowned self] in self.declined.append($0) }
            QuickReplies.saved = []
        }
    }

    override func tearDown() async throws {
        await MainActor.run {
            AppModel.shared.calls.linkLost()
            AppModel.shared.resetForTests()
            QuickReplies.saved = []
        }
    }

    private func ring(_ cid: String, sub: Int) -> (MessageHeader, Data) {
        wireJSON(MsgType.callState, #"{"cid":"\#(cid)","num":"+10000000001","state":"ringing","dir":"in","hold":true,"sub":\#(sub)}"#)
    }

    // MARK: the rules

    func testSavedRepliesReplaceTheirDefaultsOnly() {
        let d = ["Can't talk", "Driving", "Text me"]
        XCTAssertEqual(QuickReplies.resolve(saved: [], defaults: d), d)
        XCTAssertEqual(QuickReplies.resolve(saved: ["", " In class ", ""], defaults: d), ["Can't talk", "In class", "Text me"])
        XCTAssertEqual(QuickReplies.resolve(saved: ["  "], defaults: d), d, "an empty saved reply is the default")
        XCTAssertEqual(QuickReplies.toSave("Driving ", default: "Driving"), "", "the default stays in the app's language")
        XCTAssertEqual(QuickReplies.toSave(" In class", default: "Driving"), "In class")
        QuickReplies.saved = ["", "In class", ""]
        XCTAssertEqual(QuickReplies.current, [QuickReplies.defaults[0], "In class", QuickReplies.defaults[2]])
        QuickReplies.saved = ["", "", ""]
        XCTAssertNil(UserDefaults.standard.stringArray(forKey: QuickReplies.key), "all defaults: nothing stored")
    }

    func testTheTextGoesOutOnTheCallsSimAndAfterTheDecline() {
        var asked = false
        XCTAssertEqual(QuickReplies.sim(callSub: 3) { asked = true; return 2 }, 3)
        XCTAssertFalse(asked, "the conversation's SIM is not looked up when the call has one")
        XCTAssertEqual(QuickReplies.sim(callSub: nil) { 2 }, 2)
        var steps: [String] = []
        XCTAssertTrue(QuickReplies.declineWithText(" On my way ", decline: { steps.append("decline") }, send: { steps.append("send \($0)") }))
        XCTAssertEqual(steps, ["decline", "send On my way"])
        steps = []
        XCTAssertFalse(QuickReplies.declineWithText("  ", decline: { steps.append("decline") }, send: { _ in steps.append("send") }))
        XCTAssertEqual(steps, ["decline"], "an empty text only declines")
    }

    // MARK: the call screen and CallKit

    /// Message on the call screen: call.reject first, then sms.send on the SIM the call rang on (3, while the
    /// conversation with that number is on 2); no "Declined Call" notice offers a text again.
    func testDeclineWithTextRejectsThenTextsOnTheCallsSim() throws {
        linkUp(m)
        feed(m, wireJSON(MsgType.smsNew, #"{"item":{"id":5,"thread":9,"addr":"+10000000001","body":"hi","date":1763800000000,"box":1,"read":true,"sub":2}}"#))
        feed(m, ring("c1", sub: 3))
        let screen = try XCTUnwrap(m.callScreen)
        sent.clear()
        m.declineWithText(screen, text: "  Can't talk now ")
        let reject = try XCTUnwrap(sent.types.firstIndex(of: MsgType.callReject))
        let text = try XCTUnwrap(sent.types.firstIndex(of: MsgType.smsSend))
        XCTAssertLessThan(reject, text, "declined before the text")
        sent.last(MsgType.callReject)!.body(is: #"{"cid":"c1"}"#)
        sent.last(MsgType.smsSend)!.body(is: #"{"to":"+10000000001","body":"Can't talk now","sub":3}"#)
        XCTAssertNil(m.callScreen)
        XCTAssertTrue(declined.isEmpty, "declined with a text: no notification to answer it again")
    }

    /// Declined on CallKit's screen (its End action): the silent "Declined Call" notice, with the call's number and SIM.
    func testDeclinedOnCallKitPostsTheNotice() throws {
        feed(m, ring("c2", sub: 3))
        let uuid = try XCTUnwrap(m.callScreen?.uuid)
        m.calls.performEnd(uuid)
        XCTAssertEqual(declined.map(\.num), ["+10000000001"])
        XCTAssertEqual(declined.first?.sub, 3)
    }

    /// A call that rang out (missed) or was answered and then ended is not a declined one.
    func testOnlyARingingCallDeclinedHereIsDeclined() throws {
        feed(m, ring("c3", sub: 3))
        feed(m, wireJSON(MsgType.callState, #"{"cid":"c3","num":"+10000000001","state":"ended","dir":"in","hold":true,"cause":"missed"}"#))
        feed(m, ring("c4", sub: 3))
        let uuid = try XCTUnwrap(m.callScreen?.uuid)
        m.calls.performAnswer(uuid)
        feed(m, wireJSON(MsgType.callState, #"{"cid":"c4","num":"+10000000001","state":"active","dir":"in","hold":true,"since":1763800000000}"#))
        m.calls.performEnd(uuid)
        XCTAssertTrue(declined.isEmpty)
    }

    /// A reply from a missed or declined call's notification: on the call's SIM, else the conversation's.
    func testTextBackUsesTheCallsSim() {
        linkUp(m)
        m.textBack(to: "+10000000002", body: "Please text me.", sub: 3)
        sent.last(MsgType.smsSend)!.body(is: #"{"to":"+10000000002","body":"Please text me.","sub":3}"#)
    }

    // MARK: the notifications

    func testNotificationButtonsAreTheRepliesThenReply() {
        let actions = Notifications.callReplyActions(["A", "B", "C"])
        XCTAssertEqual(actions.map(\.title), ["A", "B", "C", "Reply"])
        XCTAssertEqual(actions.map(\.identifier), ["QUICK_REPLY_0", "QUICK_REPLY_1", "QUICK_REPLY_2", Notifications.callReplyAction])
        XCTAssertTrue(actions.last is UNTextInputNotificationAction)
    }

    func testANotificationButtonSendsItsReply() {
        let r = ["A", "B", "C"]
        XCTAssertEqual(Notifications.callReplyText(action: "QUICK_REPLY_1", userText: nil, replies: r), "B")
        XCTAssertEqual(Notifications.callReplyText(action: Notifications.callReplyAction, userText: "Later", replies: r), "Later")
        XCTAssertNil(Notifications.callReplyText(action: "QUICK_REPLY_7", userText: nil, replies: r))
        XCTAssertNil(Notifications.callReplyText(action: "COPY_CODE", userText: nil, replies: r))
    }
}
