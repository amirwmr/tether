import Foundation
import Intents
import TetherCore
import UIKit
import UserNotifications

/// Same thresholds and five-point steps as the Android client's BatteryAlert.
enum BatteryAlert {
    static let key = "phoneBatteryAlert"
    static let choices = [0, 10, 15, 20, 25, 30, 40, 50]
    static let initial = 20
    static func step(level: Int, charging: Bool, threshold: Int) -> Int? {
        guard threshold > 0, !charging, level >= 0, level <= threshold else { return nil }
        return threshold - (threshold - level) / 5 * 5
    }

    static func shouldAlert(step: Int, last: Int?) -> Bool {
        last.map { step < $0 } ?? true
    }
}

/// Local notifications for new SMS: OTP codes get a Copy button, every message gets an inline Reply. Missed and
/// declined calls get the ready replies and a Reply (#71).
final class Notifications: NSObject, UNUserNotificationCenterDelegate {
    static let shared = Notifications()
    private let center = UNUserNotificationCenter.current()

    static let smsCategory = "SMS"
    static let otpCategory = "SMS_OTP"
    static let copyAction = "COPY_CODE"
    static let replyAction = "REPLY"
    static let missedCategory = "CALL_MISSED"
    static let declinedCategory = "CALL_DECLINED"
    /// One action per ready reply ("QUICK_REPLY_0" …), and a text field for one written in the notification.
    static let quickReplyPrefix = "QUICK_REPLY_"
    static let callReplyAction = "CALL_REPLY"
    /// True in the build variant signed with com.apple.developer.usernotifications.communication
    /// (tools/reinstall-ios.sh tries that first): iOS then shows the sender's picture large on the left with the
    /// app's icon as a small badge, like Messages. Without it iOS always puts the app icon on the left.
    static let communicationEntitled: Bool = {
        let v = Bundle.main.object(forInfoDictionaryKey: "TetherCommunicationNotifications")
        return (v as? Bool) ?? ((v as? String)?.uppercased() == "YES")
    }()

    func setUp() {
        center.delegate = self
        registerCategories()
        // Simulator screenshots (-TetherDemoQuiet) must not be covered by the permission alert.
        if ProcessInfo.processInfo.arguments.contains("-TetherDemoQuiet") || AppModel.runningTests { return }
        center.requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in }
    }

    /// The notifications' buttons. Called again when the ready replies are edited: their buttons show their text.
    func registerCategories() {
        let reply = UNTextInputNotificationAction(identifier: Self.replyAction, title: String(localized: "Reply"),
                                                  options: [], textInputButtonTitle: String(localized: "Send"),
                                                  textInputPlaceholder: String(localized: "Message"))
        let copy = UNNotificationAction(identifier: Self.copyAction, title: String(localized: "Copy code"), options: [])
        center.setNotificationCategories([
            UNNotificationCategory(identifier: Self.smsCategory, actions: [reply], intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.otpCategory, actions: [copy, reply], intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.missedCategory, actions: Self.callReplyActions(), intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.declinedCategory, actions: Self.callReplyActions(), intentIdentifiers: []),
        ])
    }

    /// The ready replies, each a button that sends it, then Reply with a text field.
    static func callReplyActions(_ replies: [String] = QuickReplies.current) -> [UNNotificationAction] {
        replies.enumerated().map { i, r in UNNotificationAction(identifier: quickReplyPrefix + String(i), title: r, options: []) }
            + [UNTextInputNotificationAction(identifier: callReplyAction, title: String(localized: "Reply"), options: [],
                                             textInputButtonTitle: String(localized: "Send"),
                                             textInputPlaceholder: String(localized: "Message"))]
    }

    /// The text an action of a missed or declined call's notification sends: a ready reply, or the one written.
    static func callReplyText(action: String, userText: String?, replies: [String] = QuickReplies.current) -> String? {
        if action == callReplyAction { return userText }
        guard action.hasPrefix(quickReplyPrefix), let i = Int(action.dropFirst(quickReplyPrefix.count)), replies.indices.contains(i)
        else { return nil }
        return replies[i]
    }

    /// Shown as a communication notification, the way Messages does it: the sender's photo (or monogram)
    /// on the left, their name as the title, grouped per conversation.
    func showSms(_ m: Sms, from name: String, photo: String? = nil, sim: String? = nil) {
        let content = UNMutableNotificationContent()
        content.title = name
        if let sim { content.subtitle = sim }   // which SIM it came in on (two SIMs only)
        content.sound = .default
        content.threadIdentifier = "sms-\(m.thread)"
        content.userInfo = ["thread": m.thread, "addr": m.addr, "sub": m.sub ?? -1]
        if let code = OTPExtractor.extract(m.body) {
            content.categoryIdentifier = Self.otpCategory
            content.userInfo["code"] = code
            content.interruptionLevel = .timeSensitive
        } else {
            content.categoryIdentifier = Self.smsCategory
        }
        let plain = MessageText.plain(m.body)
        content.body = plain

        let image = INImage(imageData: AvatarImage.png(name: name, photo: photo))
        let sender = INPerson(personHandle: INPersonHandle(value: m.addr, type: .phoneNumber), nameComponents: nil,
                              displayName: name, image: image, contactIdentifier: nil, customIdentifier: m.addr)
        let intent = INSendMessageIntent(recipients: nil, outgoingMessageType: .outgoingMessageText, content: plain,
                                         speakableGroupName: nil, conversationIdentifier: "sms-\(m.thread)",
                                         serviceName: nil, sender: sender, attachments: nil)
        intent.setImage(image, forParameterNamed: \.sender)
        let interaction = INInteraction(intent: intent, response: nil)
        interaction.direction = .incoming
        interaction.donate(completion: nil)
        // Entitled build: a communication notification (sender's picture on the left, app icon as badge).
        // Otherwise iOS keeps the app icon on the left; then a real contact photo, clean, is shown as the
        // thumbnail on the right, and nothing when the sender has no photo.
        var final: UNNotificationContent = content
        if Self.communicationEntitled, let c = try? content.updating(from: intent) {
            final = c
        } else if let photo, let attachment = Self.photoAttachment(photo, key: "sms-\(m.id)") {
            content.attachments = [attachment]
        }
        center.add(UNNotificationRequest(identifier: "sms-\(m.id)", content: final, trigger: nil))
    }

    /// The sender's own photo as a notification thumbnail file (iOS moves the file into its store).
    static func photoAttachment(_ photo: String, key: String) -> UNNotificationAttachment? {
        guard let data = Data(base64Encoded: photo), UIImage(data: data) != nil else { return nil }
        let png = AvatarImage.png(name: "", photo: photo, side: 180)
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("notif", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let url = dir.appendingPathComponent("\(key)-\(UUID().uuidString).png")
        guard (try? png.write(to: url)) != nil else { return nil }
        return try? UNNotificationAttachment(identifier: "photo", url: url,
                                             options: [UNNotificationAttachmentOptionsTypeHintKey: "public.png"])
    }

    private static let batteryID = "phone-battery"

    func refreshRenewalReminder() {
        let id = "profile-renewal"
        center.removePendingNotificationRequests(withIdentifiers: [id])
        guard let expiry = Signing.expiry, let delay = Signing.reminderDelay(expiry: expiry, now: Date()) else { return }
        let content = UNMutableNotificationContent()
        content.title = String(localized: "Renewal")
        content.body = String(localized: "Refresh Cellular in your installation app before the signature expires tomorrow.")
        center.add(UNNotificationRequest(identifier: id, content: content,
            trigger: UNTimeIntervalNotificationTrigger(timeInterval: delay, repeats: false)))
    }

    func clearBattery() {
        UserDefaults.standard.removeObject(forKey: Self.batteryID)
        center.removePendingNotificationRequests(withIdentifiers: [Self.batteryID])
        center.removeDeliveredNotifications(withIdentifiers: [Self.batteryID])
    }

    func updateBattery(_ status: StatusBody) {
        let prefs = UserDefaults.standard
        let threshold = prefs.object(forKey: BatteryAlert.key) as? Int ?? BatteryAlert.initial
        let last = prefs.object(forKey: Self.batteryID) as? Int
        guard let step = BatteryAlert.step(level: status.battery, charging: status.charging, threshold: threshold) else {
            if last != nil { clearBattery() }
            return
        }
        guard BatteryAlert.shouldAlert(step: step, last: last) else { return }
        let content = UNMutableNotificationContent()
        content.title = String(format: String(localized: "%@ battery at %d%%"), status.device, status.battery)
        content.sound = .default
        content.threadIdentifier = Self.batteryID
        prefs.set(step, forKey: Self.batteryID)
        center.add(UNNotificationRequest(identifier: Self.batteryID, content: content, trigger: nil))
    }

    /// "Missed Call" from a name or number, with the SIM (two SIMs only), as Phone shows it.
    func showMissedCall(_ c: CallEntry, from name: String, sim: String?) {
        let content = UNMutableNotificationContent()
        content.title = String(localized: "Missed Call")
        content.body = [name, sim].compactMap { $0 }.joined(separator: " · ")
        content.sound = .default
        content.threadIdentifier = "missed-calls"
        content.categoryIdentifier = Self.missedCategory
        content.userInfo = ["addr": c.num, "sub": c.sub ?? -1]
        center.add(UNNotificationRequest(identifier: "missed-\(c.id)", content: content, trigger: nil))
    }

    /// A call declined on this iPhone: silent (it was declined on purpose), with the ready replies and Reply (#71).
    func showDeclinedCall(number: String, name: String, sub: Int?, sim: String?) {
        let content = UNMutableNotificationContent()
        content.title = String(localized: "Declined Call")
        content.body = [name, sim].compactMap { $0 }.joined(separator: " · ")
        content.sound = nil
        content.interruptionLevel = .passive
        content.threadIdentifier = "declined-calls"
        content.categoryIdentifier = Self.declinedCategory
        content.userInfo = ["addr": number, "sub": sub ?? -1]
        center.add(UNNotificationRequest(identifier: "declined-\(UUID().uuidString)", content: content, trigger: nil))
    }

    /// Removes delivered notifications of a conversation (it was read on another device).
    func clearSms(thread: Int64) {
        center.getDeliveredNotifications { [center] list in
            let ids = list.filter { $0.request.content.threadIdentifier == "sms-\(thread)" }.map { $0.request.identifier }
            if !ids.isEmpty { center.removeDeliveredNotifications(withIdentifiers: ids) }
        }
    }

    /// Removes delivered notifications of deleted messages.
    func clearSms(ids: [Int64]) {
        center.removeDeliveredNotifications(withIdentifiers: ids.map { "sms-\($0)" })
    }

    func updateBadge(_ n: Int) {
        center.setBadgeCount(n)
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .sound, .list])
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                withCompletionHandler completionHandler: @escaping () -> Void) {
        let info = response.notification.request.content.userInfo
        switch response.actionIdentifier {
        case Self.copyAction:
            UIPasteboard.general.string = info["code"] as? String
        case Self.replyAction:
            if let text = (response as? UNTextInputNotificationResponse)?.userText, let addr = info["addr"] as? String {
                let sub = (info["sub"] as? Int).flatMap { $0 >= 0 ? $0 : nil }
                Task { @MainActor in
                    AppModel.shared.sendSms(to: addr, body: text, sub: sub)
                    // Replying means it was read (as in Messages).
                    if let thread = info["thread"] as? Int64 { AppModel.shared.markRead(thread: thread) }
                    // On disk before iOS may suspend us: the outbox survives even if the app is then killed.
                    AppModel.shared.persistNow()
                    completionHandler()
                }
                return
            }
        case let action where action == Self.callReplyAction || action.hasPrefix(Self.quickReplyPrefix):
            // A text to the caller of a missed or declined call, on the SIM the call came in on (#71).
            if let text = Self.callReplyText(action: action, userText: (response as? UNTextInputNotificationResponse)?.userText),
               let addr = info["addr"] as? String {
                let sub = (info["sub"] as? Int).flatMap { $0 >= 0 ? $0 : nil }
                let id = response.notification.request.identifier
                Task { @MainActor in
                    AppModel.shared.textBack(to: addr, body: text, sub: sub)
                    AppModel.shared.persistNow()
                    UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [id])
                    completionHandler()
                }
                return
            }
        case UNNotificationDefaultActionIdentifier:
            if response.notification.request.identifier == Self.batteryID {
                Task { @MainActor in Router.shared.tab = .link }
            } else if let thread = info["thread"] as? Int64 {
                Task { @MainActor in Router.shared.open(thread: thread) }
            }
        default:
            break
        }
        completionHandler()
    }
}

/// Contact photo or an iOS-style grey monogram, as PNG data for notifications.
enum AvatarImage {
    static func initials(_ name: String) -> String? {
        let letters = name.split(separator: " ").prefix(2).compactMap { $0.first }.filter { $0.isLetter }
        return letters.isEmpty ? nil : String(letters).uppercased()
    }

    static func png(name: String, photo: String?, side: CGFloat = 120) -> Data {
        let size = CGSize(width: side, height: side)
        let image = UIGraphicsImageRenderer(size: size).image { ctx in
            let rect = CGRect(origin: .zero, size: size)
            UIBezierPath(ovalIn: rect).addClip()
            if let photo, let data = Data(base64Encoded: photo), let img = UIImage(data: data) {
                let scale = max(side / img.size.width, side / img.size.height)
                let w = img.size.width * scale, h = img.size.height * scale
                img.draw(in: CGRect(x: (side - w) / 2, y: (side - h) / 2, width: w, height: h))
                return
            }
            let colors = [UIColor(red: 0.65, green: 0.67, blue: 0.72, alpha: 1).cgColor,   // theme: ok, Apple's contact-avatar grey
                          UIColor(red: 0.52, green: 0.54, blue: 0.58, alpha: 1).cgColor] as CFArray   // theme: ok, Apple's contact-avatar grey
            if let g = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors, locations: [0, 1]) {
                ctx.cgContext.drawLinearGradient(g, start: .zero, end: CGPoint(x: 0, y: side), options: [])
            }
            if let text = initials(name) {
                let attrs: [NSAttributedString.Key: Any] = [
                    .font: UIFont.systemFont(ofSize: side * 0.42, weight: .medium), .foregroundColor: UIColor.white]
                let t = text as NSString
                let ts = t.size(withAttributes: attrs)
                t.draw(at: CGPoint(x: (side - ts.width) / 2, y: (side - ts.height) / 2), withAttributes: attrs)
            } else if let symbol = UIImage(systemName: "person.fill")?.withTintColor(.white, renderingMode: .alwaysOriginal) {
                let d = side * 0.56
                symbol.draw(in: CGRect(x: (side - d) / 2, y: (side - d) / 2, width: d, height: d))
            }
        }
        return image.pngData() ?? Data()
    }
}
