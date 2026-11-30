import XCTest

/// Messages: the list, opening a conversation, search, selection, the Unread filter, a bubble's menu, compose, send.
/// Demo data: thread 1 Sara Ahmadi (messages 1–6), 2 Daniel Brooks, 3 Nima (alerts hidden), 4 Bank (blocked, a
/// one-time code in message 15), 5 rich text, 6 an unknown number; 2, 3 and 4 have an unread message.
final class MessagesUITests: TetherUITestCase {

    func testListShowsConversations() {
        launch()
        openMessages()
        for t in [1, 2, 3, 4, 5, 6] { wait(conversation(t), "conversation \(t) missing from the list") }
        XCTAssertTrue(text("Sara Ahmadi").exists)
        XCTAssertTrue(text("Perfect, see you there").exists, "the last message is the row's preview")
    }

    /// 1.3.1 broke this: the list's selection binding was on outside Edit, so a tap selected the row instead of
    /// opening it (fixed in 7db73e9).
    func testTappingAConversationOpensItAndBackReturns() {
        launch()
        openMessages()
        tap(conversation(1))
        wait(bubble(1), "tapping a conversation did not open it")
        wait(element("thread.composer"))
        XCTAssertTrue(bubble(6).exists)
        goBack()
        wait(conversation(2), "Back did not return to the list")
        // And a second conversation opens too (not only the first tap after launch).
        tap(conversation(2))
        wait(bubble(7), "the second conversation did not open")
    }

    func testSearchShowsHitsAndOpeningOneWorks() {
        launch()
        openMessages()
        let field = app.searchFields.firstMatch
        if !field.exists { app.swipeDown() }   // the search field sits under the large title until pulled down
        tap(field)
        field.typeText("booked")
        wait(element("searchHit.5"), "no hit for a word in a message")
        XCTAssertFalse(element("searchHit.1").exists, "a message without the word is a hit")
        tap(element("searchHit.5"))
        wait(bubble(5), "a search hit did not open its conversation")
    }

    func testSearchWithoutHitsSaysNoResults() {
        launch()
        openMessages()
        let field = app.searchFields.firstMatch
        if !field.exists { app.swipeDown() }
        tap(field)
        field.typeText("zzqqxx")
        wait(text("No results"))
    }

    func testSelectTwoShowsBulkActionsAndDoneLeavesSelection() {
        launch()
        openMessages()
        tap(element("messages.edit"))
        tap(button("Select Messages"))
        wait(element("messages.done"))
        tap(conversation(2))
        tap(conversation(3))
        let count = wait(element("messages.selectedCount"))
        XCTAssertEqual(count.label, "2 Selected")
        XCTAssertTrue(waitHittable(element("messages.read")).isEnabled, "Read is off for two unread conversations")
        XCTAssertTrue(element("messages.delete").isEnabled, "Delete is off with two selected")
        XCTAssertTrue(element("messages.selectAll").exists)
        // Delete asks first (and the question can be cancelled without deleting).
        tap(element("messages.delete"))
        dismissDialog(button("Delete 2 Conversations"))
        tap(element("messages.done"))
        waitGone(element("messages.selectedCount"), "Done did not leave selection mode")
        wait(element("messages.edit"))
        // After selecting, a tap opens a conversation again.
        tap(conversation(1))
        wait(bubble(1), "after selection mode a tap no longer opens a conversation")
    }

    func testSelectAllSelectsEveryConversation() {
        launch()
        openMessages()
        tap(element("messages.edit"))
        tap(button("Select Messages"))
        tap(element("messages.selectAll"))
        XCTAssertEqual(wait(element("messages.selectedCount")).label, "6 Selected")
        XCTAssertTrue(button("Deselect All").exists)
        tap(button("Deselect All"))
        XCTAssertEqual(element("messages.selectedCount").label, "0 Selected")
        assertOff("messages.delete", "Delete is on with nothing selected",
                  opens: app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Delete ' AND label CONTAINS 'Conversation'")).firstMatch)
    }

    func testUnreadFilterShowsOnlyUnreadConversations() {
        launch()
        openMessages()
        tap(element("messages.edit"))
        tap(button("Unread"))
        wait(app.navigationBars["Unread"], "the title does not say Unread")
        wait(conversation(2))
        XCTAssertTrue(conversation(3).exists)
        XCTAssertTrue(conversation(4).exists)
        XCTAssertFalse(conversation(1).exists, "a read conversation is shown under Unread")
        tap(element("messages.edit"))
        tap(button("All Messages"))
        wait(conversation(1), "All Messages did not bring the read conversations back")
    }

    func testReadAllMarksEverythingRead() {
        launch()
        openMessages()
        tap(element("messages.edit"))
        tap(button("Read All"))
        tap(element("messages.edit"))
        tap(button("Unread"))
        wait(text("No Unread Messages"), "Read All left unread conversations")
    }

    func testConversationRowMenu() {
        launch()
        openMessages()
        hold(conversation(2))
        wait(button("Hide Alerts"))
        XCTAssertTrue(button("Block").exists)
        XCTAssertTrue(button("Delete").exists)
        tap(button("Hide Alerts"))
        wait(conversation(2).descendants(matching: .any)["Alerts hidden"].firstMatch, "Hide Alerts did not mark the row")
    }

    func testHoldingABubbleShowsItsMenu() {
        launch()
        openMessages()
        tap(conversation(1))
        hold(bubble(5))
        for item in ["Copy", "React", "Select Text", "Forward", "Select", "Delete"] {
            wait(button(item), "the bubble menu has no \(item)")
        }
        tap(button("Copy"))
        waitGone(button("Select Text"), "the menu did not close")
    }

    func testBubbleSelectText() {
        launch()
        openMessages()
        tap(conversation(1))
        hold(bubble(5))
        tap(button("Select Text"))
        wait(app.navigationBars["Select Text"], "Select Text did not open")
        wait(app.textViews.firstMatch)
        XCTAssertEqual(app.textViews.firstMatch.value as? String, "We booked the table for 7:30")
        tap(app.navigationBars["Select Text"].buttons["Done"])
        waitGone(app.navigationBars["Select Text"])
    }

    func testBubbleForwardOpensComposeWithTheText() {
        launch()
        openMessages()
        tap(conversation(1))
        hold(bubble(5))
        tap(button("Forward"))
        wait(app.navigationBars["New message"], "Forward did not open a new message")
        XCTAssertEqual(wait(element("compose.body")).value as? String, "We booked the table for 7:30")
        tap(app.navigationBars["New message"].buttons["Cancel"])
        waitGone(app.navigationBars["New message"])
    }

    func testBubbleReactAsksBeforeSending() {
        launch()
        openMessages()
        tap(conversation(1))
        hold(bubble(5))
        tap(button("React"))
        tap(button("❤️"))
        wait(text("Send as a text message?"), "a reaction did not ask before sending a text")
        dismissDialog(text("Send as a text message?"))
    }

    func testBubbleSelectThenCopyLeavesSelection() {
        launch()
        openMessages()
        tap(conversation(1))
        hold(bubble(5))
        tap(button("Select"))
        XCTAssertEqual(wait(element("thread.selectedCount")).label, "1 Selected")
        tap(element("pick.6"))
        XCTAssertEqual(element("thread.selectedCount").label, "2 Selected")
        XCTAssertTrue(element("thread.selection.delete").isEnabled)
        XCTAssertTrue(element("thread.selection.forward").isEnabled)
        tap(element("thread.selection.copy"))
        wait(text("Copied"))
        wait(element("thread.composer"), "Copy did not leave selection mode")
    }

    func testBubbleDeleteAsksFirst() {
        launch()
        openMessages()
        tap(conversation(1))
        hold(bubble(5))
        tap(button("Delete"))
        dismissDialog(button("Delete Message"))
        XCTAssertTrue(bubble(5).exists, "cancelling the question deleted the message")
    }

    func testOneTimeCodeCopyButton() {
        launch()
        openMessages()
        tap(conversation(4))
        tap(button("Copy code 482913"))
        wait(text("Code 482913 copied"))
    }

    func testThreadMenuAndCallButton() {
        launch()
        openMessages()
        tap(conversation(1))
        XCTAssertTrue(waitHittable(element("thread.call")).isEnabled)
        tap(element("thread.menu"))
        wait(button("Hide Alerts"))
        XCTAssertTrue(button("Block this Caller").exists)
        tap(button("Delete Conversation"))
        wait(text("This conversation will be deleted from your Android phone and all your devices."))
        dismissDialog(button("Delete Conversation"))
        XCTAssertTrue(bubble(1).exists)
    }

    func testSendingFromAConversationShowsTheBubble() {
        launch()
        openMessages()
        tap(conversation(1))
        let field = element("thread.composer")
        tap(field)
        field.typeText("UI test hello")
        tap(element("thread.send"))
        wait(text("UI test hello"), "the sent text did not show")
        wait(text("Sending…"), "the sent text is not marked as sending")
    }

    func testComposeSheetSuggestsContactsAndCancels() {
        launch()
        openMessages()
        tap(element("messages.compose"))
        wait(app.navigationBars["New message"], "the compose sheet did not open")
        let to = element("compose.to")
        tap(to)
        to.typeText("Dan")
        tap(element("compose.suggestion.+15550102"))
        XCTAssertEqual(wait(element("compose.chip")).value as? String, "+15550102", "a suggestion did not fill in the number")
        XCTAssertFalse(app.navigationBars["New message"].buttons["Send"].isEnabled, "Send is on without a message")
        tap(app.navigationBars["New message"].buttons["Cancel"])
        waitGone(app.navigationBars["New message"], "Cancel did not close the sheet")
    }

    func testComposeDisabledWhenNotLinked() {
        launch(linked: false)
        openTab("Messages")
        wait(conversation(1))
        assertOff("messages.compose", "compose is on without the Android phone", opens: app.navigationBars["New message"])
        tap(conversation(1))
        wait(bubble(1), "an unlinked app does not open conversations")
    }
}
