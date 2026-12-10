import XCTest
@testable import AvoTugaFamilia

/// Remote orders as the phone checks them (docs/REMOTE_ORDERS.md): the args text is signed
/// byte for byte, so its exact form matters, and the signatures must match the shared vectors.
final class RemoteSigningTests: XCTestCase {
    private let code = "ABCD-EFGH-JKLM-NPQR"
    private let issuedAt: Int64 = 1_765_200_000_000

    func testArgsTextIsCompactSortedAndKeepsSlashesAndEmoji() {
        XCTAssertEqual(RemoteRules.argsJSON([:]), "{}")
        XCTAssertEqual(RemoteRules.argsJSON(["emoji": "📻"]), "{\"emoji\":\"📻\"}")
        XCTAssertEqual(RemoteRules.argsJSON(["add_button": true]), "{\"add_button\":true}")
        XCTAssertEqual(RemoteRules.argsJSON(["url": "https://x.es/a", "emoji": "📻"]),
                       "{\"emoji\":\"📻\",\"url\":\"https://x.es/a\"}")
    }

    func testPairingCodeIsNormalized() {
        XCTAssertEqual(RemoteSigner.normalizedCode(" abcd-efgh jklm-npqr "), "ABCDEFGHJKLMNPQR")
        XCTAssertNil(RemoteSigner.normalizedCode("ABCD-EFGH-JKLM-NPQ0"), "0 is not in the alphabet")
        XCTAssertNil(RemoteSigner.normalizedCode("ABCD-EFGH-JKLM"))
        XCTAssertEqual(RemoteSigner.formatted("ABCDEFGHJKLMNPQR"), "ABCD-EFGH-JKLM-NPQR")
    }

    /// Vector 1: open_app, empty label and args.
    func testVectorOpenApp() throws {
        let key = try XCTUnwrap(RemoteSigner.normalizedCode(code))
        let sig = RemoteSigner.sign(key: key, id: "3f2b8c1e-5d6a-4b7c-9e8f-0a1b2c3d4e5f", elderId: "demo",
                                    kind: RemoteKind.openApp.rawValue, target: "com.google.android.youtube",
                                    label: "", args: "{}", issuedAt: issuedAt)
        XCTAssertEqual(sig, "oxCsDrJwBaMuhI6K35nyYlPWWMcVPuKwtBUYRSP1SGE=")
    }

    /// Vector 2: add_button with a web link (label as in docs/REMOTE_ORDERS.md; the family apps
    /// now cut new labels to 10 characters, the phone still accepts this older one).
    func testVectorWebButton() throws {
        let key = try XCTUnwrap(RemoteSigner.normalizedCode(code))
        let sig = RemoteSigner.sign(key: key, id: "9a8b7c6d-1111-2222-3333-444455556666", elderId: "demo",
                                    kind: RemoteKind.addButton.rawValue, target: "https://www.rtve.es/play/radio/",
                                    label: "RADIO NACIONAL",
                                    args: RemoteRules.argsJSON(["emoji": "📻"]), issuedAt: issuedAt)
        XCTAssertEqual(sig, "5nyvQizqQy54zEgYYU5UlOwuxwWd7TJVPy4uiCv4qnI=")
    }

    func testSignedRowFields() {
        let now = Date(timeIntervalSince1970: 1_765_200_000.123)
        let row = RemoteStore.signedRow(code: "ABCDEFGHJKLMNPQR", elderId: "demo", kind: .openApp,
                                        target: "com.whatsapp", label: "", args: "{}", now: now)
        let id = row["id"] as? String ?? ""
        XCTAssertEqual(id, id.lowercased())
        XCTAssertNotNil(UUID(uuidString: id))
        XCTAssertEqual(row["kind"] as? String, "open_app")
        XCTAssertEqual(row["issued_at"] as? Int64, 1_765_200_000_123)
        XCTAssertEqual(row["created_by"] as? String, RemoteRules.createdBy)
        XCTAssertEqual(row["sig"] as? String,
                       RemoteSigner.sign(key: "ABCDEFGHJKLMNPQR", id: id, elderId: "demo", kind: "open_app",
                                         target: "com.whatsapp", label: "", args: "{}", issuedAt: 1_765_200_000_123))
    }

    func testRulesMirrorThePhone() {
        XCTAssertTrue(RemoteRules.isProtected("com.android.vending"))
        XCTAssertTrue(RemoteRules.isProtected("com.android.providers.contacts"))
        XCTAssertFalse(RemoteRules.isProtected("com.whatsapp"))
        XCTAssertTrue(RemoteRules.isHTTPS("https://www.rtve.es/play/radio/"))
        XCTAssertFalse(RemoteRules.isHTTPS("http://rtve.es"))
        // Her home pill fits 10 characters, no emoji (spec §5.4).
        XCTAssertEqual(RemoteRules.buttonLabel("radio nacional de españa 1"), "RADIO NACI")
        // Typing keeps the space before the next word; sending trims it.
        XCTAssertEqual(RemoteRules.typedButtonLabel("radio "), "RADIO ")
        XCTAssertEqual(RemoteRules.buttonLabel(RemoteRules.typedButtonLabel("radio ")), "RADIO")
        XCTAssertEqual(RemoteRules.quickPickName("com.google.android.youtube"), "YouTube")
        XCTAssertEqual(RemoteKind.removeButton.title, "Quitar botón")
        XCTAssertEqual(RemoteKind(rawValue: "refresh_apps"), .refreshApps)
    }
}
