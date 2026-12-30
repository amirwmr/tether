import Foundation
import TetherCore

/// Declining a call with a text (#71): three ready replies, each editable in Link › Ready replies and kept on this iPhone
/// only. A reply left empty, or set back to its default, is stored as "" and follows the app's language.
enum QuickReplies {
    static let key = "quickReplies"
    static let count = 3

    static var defaults: [String] {
        [String(localized: "Can't talk right now. I'll call you back soon."),
         String(localized: "I'm driving. I'll call you later."),
         String(localized: "Please text me.")]
    }

    /// The replies to offer: the saved one where there is one, else the default in the app's language.
    static func resolve(saved: [String], defaults: [String]) -> [String] {
        defaults.indices.map { i in
            let s = i < saved.count ? saved[i].trimmingCharacters(in: .whitespacesAndNewlines) : ""
            return s.isEmpty ? defaults[i] : s
        }
    }

    /// What to keep for an edited reply: "" (the default) when it is empty or the default itself.
    static func toSave(_ edited: String, default d: String) -> String {
        let t = edited.trimmingCharacters(in: .whitespacesAndNewlines)
        return t == d.trimmingCharacters(in: .whitespacesAndNewlines) ? "" : t
    }

    static var saved: [String] {
        get { UserDefaults.standard.stringArray(forKey: key) ?? [] }
        set {
            if newValue.allSatisfy(\.isEmpty) { UserDefaults.standard.removeObject(forKey: key) }
            else { UserDefaults.standard.set(newValue, forKey: key) }
        }
    }

    /// The replies offered now: on the call screen and on the declined and missed-call notifications.
    static var current: [String] { resolve(saved: saved, defaults: defaults) }

    /// The SIM the text goes out on: the one the call came in on, so the caller gets it from the number they called;
    /// [conversation] (the SIM a text to that number takes) only when the call has none.
    static func sim(callSub: Int?, conversation: () -> Int?) -> Int? { callSub ?? conversation() }

    /// Decline first, then the text: the call stops ringing at once, and the text waits in the outbox like any other
    /// when the link is down. An empty text only declines. Returns whether a text was sent.
    @discardableResult
    static func declineWithText(_ text: String, decline: () -> Void, send: (String) -> Void) -> Bool {
        decline()
        let body = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !body.isEmpty else { return false }
        send(body)
        return true
    }
}

extension AppModel {
    /// Texts the caller of a call declined or missed here, on the SIM the call came in on (#71). A draft to them stays.
    func textBack(to number: String, body: String, sub: Int?) {
        sendSms(to: number, body: body, sub: QuickReplies.sim(callSub: sub) { self.preferredSim(for: number) },
                keepDraft: true)
    }

    /// The ringing call on the call screen: declined (with no "Declined Call" notification: it is answered already),
    /// then the text sent. Only while this very call still rings: answered (here or on the Android phone) or over while
    /// the reply was picked or written, it is left alone, nothing is sent, and a notice says so.
    func declineWithText(_ call: CallScreen, text: String) {
        guard calls.isRinging(call.uuid) else {
            LinkJournal.shared.add("call: no longer ringing, the text was not sent")
            flash(String(localized: "The call is no longer ringing. Your message was not sent."))
            return
        }
        QuickReplies.declineWithText(text, decline: { self.calls.end(call.uuid, texted: true) }, send: { body in
            self.textBack(to: call.number, body: body, sub: call.sub)
            LinkJournal.shared.add("call: declined with a text")
        })
    }

    /// A call declined on this iPhone (CallKit's screen or ours): a silent notification with the ready replies, since
    /// CallKit's screen takes no buttons of its own.
    func declinedHere(_ c: CallInfo) {
        declinedForTests?(c)
        guard !AppModel.runningTests else { return }
        Notifications.shared.showDeclinedCall(number: c.num, name: name(for: c.num) ?? c.name ?? displayName(c.num),
                                              sub: c.sub, sim: simName(c.sub))
    }
}
