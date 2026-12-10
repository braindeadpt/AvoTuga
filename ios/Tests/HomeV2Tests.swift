import XCTest
@testable import AvoTugaFamilia

/// Her home buttons and the family's labels: same cases as familia-android tools/HomeV2SelfTest.
final class HomeV2Tests: XCTestCase {
    func testDefaultOrderPutsMoreThingsInTheSixthCell() {
        let all = HomeOrder.available(radio: true, bank: true, whatsapp: true, sos: true, custom: [])
        XCTAssertEqual(all, ["phone", "whatsapp", "photos", "ask", "radio", "camera", "lupa", "bank", "sos"])
        let order = HomeOrder.resolve(saved: [], available: all)
        XCTAssertEqual(HomeOrder.firstPage(order), ["phone", "whatsapp", "photos", "ask", "radio", "more"])
        XCTAssertEqual(HomeOrder.pageOf(order.firstIndex(of: "camera")!, total: order.count), 2)
    }

    func testWithoutWhatsappTheCameraMovesUp() {
        let order = HomeOrder.resolve(saved: [], available: HomeOrder.available(radio: true, bank: true, whatsapp: false, sos: false, custom: []))
        XCTAssertEqual(HomeOrder.firstPage(order), ["phone", "photos", "ask", "radio", "camera", "more"])
    }

    func testSixButtonsOrFewerHaveNoMoreThings() {
        let order = HomeOrder.resolve(saved: [], available: HomeOrder.available(radio: false, bank: false, whatsapp: true, sos: false, custom: []))
        XCTAssertEqual(HomeOrder.firstPage(order), ["phone", "whatsapp", "photos", "ask", "camera", "lupa"])
    }

    func testSavedOrderWinsAndUnknownKeysAreSkipped() {
        let avail = HomeOrder.available(radio: true, bank: false, whatsapp: true, sos: false, custom: ["custom:web:1", "custom:com.x"])
        XCTAssertEqual(HomeOrder.resolve(saved: ["radio", "genie", "bank", "ask", "custom:web:1"], available: avail),
                       ["radio", "ask", "custom:web:1", "phone", "whatsapp", "photos", "camera", "lupa", "custom:com.x"])
    }

    func testOnlyTenButtonsFit() {
        let order = HomeOrder.resolve(saved: [], available: HomeOrder.available(radio: true, bank: true, whatsapp: true, sos: true,
                                                                               custom: ["custom:a", "custom:b", "custom:c"]))
        XCTAssertEqual(order.count, 12)
        XCTAssertEqual(HomeOrder.pageOf(9, total: order.count), 2)
        XCTAssertEqual(HomeOrder.pageOf(10, total: order.count), 0)
    }

    func testMovesAndWhatIsSaved() {
        XCTAssertEqual(HomeOrder.moved(["a", "b", "c"], from: 1, to: 0), ["b", "a", "c"])
        XCTAssertEqual(HomeOrder.moved(["a", "b", "c"], from: 0, to: 9), ["b", "c", "a"])
        XCTAssertEqual(HomeOrder.toSave(["phone", "more", "Bad Key", "ask", "phone"]), ["phone", "ask"])
        XCTAssertTrue(HomeOrder.isValidKey("custom:web:0a1b-2c3d"))
        XCTAssertNil(HomeOrder.customKey("with space"))
    }

    func testHiddenKeysKeepTheirPlaceWhenAButtonMoves() {
        // The review's probe: a family button saved first, its list not read yet, one move.
        let saved = ["custom:web:1", "phone", "whatsapp", "photos", "ask"]
        let shown = HomeOrder.resolve(saved: saved, available: HomeOrder.available(radio: false, bank: false, whatsapp: true, sos: false, custom: []))
        let i = shown.firstIndex(of: "whatsapp")!
        let moved = HomeOrder.moved(shown, from: i, to: i - 1)
        XCTAssertEqual(HomeOrder.toSave(HomeOrder.keepHidden(saved: saved, order: moved, customKnown: false)),
                       ["custom:web:1", "whatsapp", "phone", "photos", "ask", "camera", "lupa"])
        XCTAssertEqual(HomeOrder.toSave(HomeOrder.keepHidden(saved: saved, order: moved, customKnown: true)),
                       ["whatsapp", "phone", "photos", "ask", "camera", "lupa"])
        XCTAssertEqual(HomeOrder.keepHidden(saved: ["phone", "radio", "whatsapp", "ask", "photos"],
                                            order: ["phone", "ask", "whatsapp", "photos"], customKnown: true),
                       ["phone", "radio", "ask", "whatsapp", "photos"])
        XCTAssertEqual(HomeOrder.keepHidden(saved: [], order: ["whatsapp", "phone"], customKnown: false), ["whatsapp", "phone"])
    }

    func testUrgenciaNeverOffersEmergencyNumbers() {
        XCTAssertTrue(HomeOrder.isEmergencyNumber(" 112 "))
        XCTAssertTrue(HomeOrder.isEmergencyNumber("091"))
        XCTAssertFalse(HomeOrder.isEmergencyNumber("+34 600 000 001"))
    }

    func testAnUneditedNameIsNotCut() {
        XCTAssertEqual(FamilyLabels.nameToSave("Mari Carmen", stored: "Mari Carmen"), "Mari Carmen")
        XCTAssertEqual(FamilyLabels.nameToSave("Mari Carmen😀", stored: "Mari Carmen"), "Mari Carme")
        XCTAssertEqual(FamilyLabels.nameToSave("Paco 👍", stored: nil), "Paco")
    }

    func testQuickPicksSuggestWholeWords() {
        XCTAssertEqual(RemoteRules.suggestedLabel(package: "com.google.android.apps.photos", name: "Google Fotos"), "GALERÍA")
        XCTAssertEqual(RemoteRules.suggestedLabel(package: "com.example.radio", name: "Radio 📻"), "RADIO")
        for pick in RemoteRules.quickPicks {
            XCTAssertLessThanOrEqual(pick.label.count, FamilyLabels.max, pick.name)
            XCTAssertEqual(RemoteRules.buttonLabel(pick.label), pick.label, pick.name)
        }
    }

    func testLabelsDropEmojiAndKeepTenCharacters() {
        XCTAssertEqual(FamilyLabels.clean("Paco 👨‍👩‍👧"), "Paco")
        XCTAssertEqual(FamilyLabels.clean("🇪🇸 Pilar"), "Pilar")
        XCTAssertEqual(FamilyLabels.clean("Abuelita María"), "Abuelita M")
        XCTAssertEqual(FamilyLabels.clean("Águeda"), "Águeda")
        XCTAssertEqual(FamilyLabels.forDisplay("Manolo"), "Manolo")
        XCTAssertEqual(FamilyLabels.forDisplay("Abuelita María"), "Abuelita…")
        XCTAssertEqual(FamilyLabels.filterInput("0123456789AB"), "0123456789")
        XCTAssertEqual(RemoteRules.buttonLabel("radio 📻 nacional"), "RADIO NACI")
    }

    // «Avisos que ya no ve»: who, what and when, never the text of a message (same cases as
    // familia-android tools/HomeV2SelfTest noticeLines).
    private var madrid: Calendar {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "Europe/Madrid")!
        return c
    }

    private func at(_ d: Int, _ h: Int, _ m: Int) -> Date {
        madrid.date(from: DateComponents(year: 2026, month: 12, day: d, hour: h, minute: m))!
    }

    private func notice(call: Bool, sender: String, phone: String = "", known: Bool = true, count: Int = 1,
                        at date: Date?) -> ExpiredNotice {
        ExpiredNotice(id: "n1", isCall: call, sender: sender, phone: phone, known: known, count: count,
                      happenedAt: date, seenAt: nil, expiredAt: date)
    }

    func testNoticeLineSaysWhoWhatAndWhen() {
        let now = at(9, 12, 0)
        XCTAssertEqual(notice(call: false, sender: "Pilar", at: at(8, 10, 32)).line(now: now, calendar: madrid),
                       "Mensaje de Pilar · ayer 10:32")
        XCTAssertEqual(notice(call: true, sender: "Manolo", at: at(9, 9, 5)).line(now: now, calendar: madrid),
                       "Llamada perdida de Manolo · hoy 9:05")
        XCTAssertEqual(notice(call: true, sender: "Paco", count: 3, at: at(9, 11, 59)).line(now: now, calendar: madrid),
                       "Llamada perdida de Paco (3 veces) · hoy 11:59")
        XCTAssertEqual(notice(call: false, sender: "número desconocido", known: false, at: at(7, 18, 40))
                        .line(now: now, calendar: madrid),
                       "Mensaje de número desconocido · lunes 7 dic, 18:40")
        XCTAssertEqual(ExpiredNotice.when(at(8, 23, 59), now: at(9, 0, 1), calendar: madrid), "ayer 23:59")
        XCTAssertEqual(notice(call: false, sender: " ", phone: "+34600000002", at: nil).line(now: now, calendar: madrid),
                       "Mensaje de +34600000002")
        XCTAssertEqual(notice(call: false, sender: "600 000 009", phone: "+34600000009", known: false, at: nil)
                        .line(now: now, calendar: madrid),
                       "Mensaje de número desconocido")
        XCTAssertEqual(notice(call: false, sender: "BANCO", known: false, at: nil).line(now: now, calendar: madrid),
                       "Mensaje de número desconocido")
        XCTAssertEqual(notice(call: true, sender: "", known: false, at: nil).line(now: now, calendar: madrid),
                       "Llamada perdida de número desconocido")
    }

    func testOnlyContactsCanBeCalledBack() {
        XCTAssertEqual(notice(call: true, sender: "Pilar", phone: "+34 600 000 002", at: nil).dialable, "+34600000002")
        XCTAssertNil(notice(call: true, sender: "600 000 009", phone: "+34600000009", known: false, at: nil).dialable)
        XCTAssertNil(notice(call: true, sender: "Pilar", phone: "", at: nil).dialable)
    }

    func testNoticeParseIgnoresAnyMessageText() throws {
        let row: [String: Any] = ["elder_id": "carmen_demo", "id": "sms-1", "kind": "sms", "sender": "Pilar",
                                  "phone": "+34600000002", "body": "Cita el martes a las 9:00", "body_hidden": false,
                                  "known": true, "call_count": 1, "happened_at": "2026-12-08T09:32:00+00:00",
                                  "expired_at": "2026-12-09T09:32:00+00:00"]
        let parsed = try XCTUnwrap(ExpiredNotice.parse(row))
        XCTAssertEqual(parsed.elderId, "carmen_demo")
        XCTAssertEqual(parsed.notice.sender, "Pilar")
        XCTAssertFalse(parsed.notice.isCall)
        XCTAssertFalse(String(describing: parsed.notice).contains("Cita"))
        XCTAssertFalse(ExpiredNotice.columns.contains("body"))
    }
}
