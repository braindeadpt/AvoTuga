import Foundation

// Home screen settings of migration 012 (spec §6.1, §6.3, D15, D27, graft A5): the order of her
// home buttons, URGENCIA and who it calls, the demo profile flag, the family buttons on her home
// and the notices that already left her screens. Same rules as familia-android HomeOrder,
// FamilyLabels and HomeV2.

// MARK: - Order of her home buttons

enum HomeOrder {
    static let phone = "phone", whatsapp = "whatsapp", photos = "photos", ask = "ask", radio = "radio"
    static let camera = "camera", lupa = "lupa", bank = "bank", sos = "sos"
    /// The cell that opens page 2 («MÁS COSAS»). Never stored.
    static let more = "more"
    static let customPrefix = "custom:"

    /// Default order (spec D15): page 1 LLAMAR, WHATSAPP, FOTOS, PREGUNTAR, RADIO; page 2 the rest.
    static let defaultOrder = [phone, whatsapp, photos, ask, radio, camera, lupa, bank, sos]
    static let pageCells = 6
    /// Most buttons her phone shows, both pages together (MÁS COSAS not counted).
    static let maxTiles = 10
    /// Most keys the cloud accepts in tile_order.
    static let maxKeys = 24

    /// Same shape the cloud checks (012 tile_order_ok).
    static func isValidKey(_ key: String) -> Bool {
        key.range(of: #"^([a-z][a-z0-9_]{0,23}|custom:[A-Za-z0-9._:-]{1,160})$"#, options: .regularExpression) != nil
    }

    static func customKey(_ itemId: String) -> String? {
        let k = customPrefix + itemId
        return isValidKey(k) ? k : nil
    }

    static func available(radio: Bool, bank: Bool, whatsapp: Bool, sos: Bool, custom: [String]) -> [String] {
        var out = defaultOrder.filter { k in
            switch k {
            case Self.radio: return radio
            case Self.bank: return bank
            case Self.whatsapp: return whatsapp
            case Self.sos: return sos
            default: return true
            }
        }
        for k in custom where k.hasPrefix(customPrefix) && isValidKey(k) && !out.contains(k) { out.append(k) }
        return out
    }

    /// Saved keys she has, in saved order, then the rest in default order.
    static func resolve(saved: [String], available: [String]) -> [String] {
        var out: [String] = []
        for k in saved where available.contains(k) && !out.contains(k) { out.append(k) }
        for k in available where !out.contains(k) { out.append(k) }
        return out
    }

    static func firstPageCount(_ total: Int) -> Int {
        let shown = min(total, maxTiles)
        return shown <= pageCells ? shown : pageCells - 1
    }

    static func needsMore(_ total: Int) -> Bool { min(total, maxTiles) > pageCells }

    static func firstPage(_ order: [String]) -> [String] {
        var page = Array(order.prefix(firstPageCount(order.count)))
        if needsMore(order.count) { page.append(more) }
        return page
    }

    /// 1 = page 1, 2 = page 2 (MÁS COSAS), 0 = does not fit.
    static func pageOf(_ index: Int, total: Int) -> Int {
        if index >= maxTiles { return 0 }
        return index < firstPageCount(total) ? 1 : 2
    }

    static func moved(_ order: [String], from: Int, to: Int) -> [String] {
        var out = order
        guard out.indices.contains(from) else { return out }
        let k = out.remove(at: from)
        out.insert(k, at: max(0, min(out.count, to)))
        return out
    }

    /// The order to save after a move: order plus the saved keys it does not show, each right
    /// after the key it followed in saved (switched-off buttons, and family buttons while their
    /// list has not loaded). Once it has loaded (customKnown), a missing custom key is dropped.
    static func keepHidden(saved: [String], order: [String], customKnown: Bool) -> [String] {
        var out = order
        var previous: String?
        for k in saved {
            if out.contains(k) { previous = k; continue }
            if !isValidKey(k) || k == more || (k.hasPrefix(customPrefix) && customKnown) { continue }
            let at = previous.flatMap { out.firstIndex(of: $0).map { $0 + 1 } } ?? 0
            out.insert(k, at: at)
            previous = k
        }
        return out
    }

    /// Spanish emergency services, as on her phone (TelecomHelper): URGENCIA never dials them.
    static func isEmergencyNumber(_ phone: String) -> Bool {
        ["112", "061", "091"].contains(String(phone.filter(\.isNumber)))
    }

    static func toSave(_ order: [String]) -> [String] {
        var out: [String] = []
        for k in order where isValidKey(k) && k != more && !out.contains(k) { out.append(k) }
        return Array(out.prefix(maxKeys))
    }
}

// MARK: - Names and labels: 10 characters, no emoji

enum FamilyLabels {
    static let max = 10
    static let ellipsis = "…"

    static func isEmojiPart(_ s: Unicode.Scalar) -> Bool {
        let v = s.value
        if v == 0x200D || v == 0x20E3 || v == 0xFE0E || v == 0xFE0F { return true }
        if (0xE0020...0xE007F).contains(v) || (0x1F3FB...0x1F3FF).contains(v) { return true }
        if (0x1F000...0x1FAFF).contains(v) || (0x2600...0x27BF).contains(v) || (0x2B00...0x2BFF).contains(v) { return true }
        switch s.properties.generalCategory {
        case .otherSymbol, .privateUse, .unassigned, .control, .surrogate: return true
        default: return false
        }
    }

    /// Without emoji, spaces collapsed, trimmed. No length limit.
    static func stripEmoji(_ s: String) -> String {
        var scalars = String.UnicodeScalarView()
        for u in s.precomposedStringWithCanonicalMapping.unicodeScalars {
            if u.properties.isWhitespace { scalars.append(" ") } else if !isEmojiPart(u) { scalars.append(u) }
        }
        return String(scalars).replacingOccurrences(of: #" {2,}"#, with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespaces)
    }

    /// What is saved: no emoji, at most 10 characters.
    static func clean(_ s: String) -> String {
        String(stripEmoji(s).prefix(max)).trimmingCharacters(in: .whitespaces)
    }

    /// The name to save from an editor: cleaned when typed, kept whole (trimmed) when the field
    /// still holds the stored name, so saving a new number never cuts «Mari Carmen».
    static func nameToSave(_ typed: String, stored: String?) -> String {
        if let stored, typed == stored { return typed.trimmingCharacters(in: .whitespaces) }
        return clean(typed)
    }

    /// While typing: emoji dropped, at most 10 characters, spaces kept.
    static func filterInput(_ s: String) -> String {
        var scalars = String.UnicodeScalarView()
        for u in s.unicodeScalars where !isEmojiPart(u) { scalars.append(u) }
        return String(String(scalars).prefix(max))
    }

    /// How a name or label is shown: no emoji, longer than 10 cut to 9 plus «…».
    static func forDisplay(_ s: String) -> String {
        let clean = stripEmoji(s)
        if clean.count <= max { return clean }
        return String(clean.prefix(max - 1)).trimmingCharacters(in: .whitespaces) + ellipsis
    }
}

// MARK: - Data

/// The elders columns of 012 for one grandparent.
struct HomeV2Settings: Codable, Equatable {
    var tileOrder: [String] = []
    var showSosTile: Bool = false
    var urgentContactId: String? = nil
    var isDemo: Bool = false
}

/// A button the family put on her home: tile key (custom:<item_id>) and its label.
struct HomeButton: Identifiable, Equatable {
    var id: String { key }
    let key: String
    let label: String
}

/// A missed call or message that left her screens (elder_expired_notices). Who and when only:
/// the cloud never keeps the text of a message (migration 012).
struct ExpiredNotice: Identifiable, Equatable {
    /// Never the body column: the family apps show who and when, not the text of a message.
    static let columns = "elder_id,id,kind,sender,phone,known,call_count,happened_at,seen_at,expired_at"

    var id: String
    var isCall: Bool
    var sender: String
    var phone: String
    var known: Bool
    var count: Int
    var happenedAt: Date?
    var seenAt: Date?
    var expiredAt: Date?

    static let unknownSender = "número desconocido"

    /// A contact's name as her phone shows it (its number if it has none); anyone not in her
    /// contacts is only «número desconocido», even on an older row that still has a number.
    var who: String {
        guard known else { return Self.unknownSender }
        if !sender.trimmingCharacters(in: .whitespaces).isEmpty { return sender }
        return phone.isEmpty ? Self.unknownSender : phone
    }

    var title: String {
        isCall ? "Chamada perdida de \(who)" + (count > 1 ? " (\(count) vezes)" : "") : "Mensagem de \(who)"
    }

    /// «Mensagem da Maria · ontem 10:32», «Chamada perdida do Manuel · hoje 9:05».
    func line(now: Date = Date(), calendar: Calendar = .current) -> String {
        guard let at = happenedAt else { return title }
        return title + " · " + Self.when(at, now: now, calendar: calendar)
    }

    /// «hoy 9:05», «ayer 10:32», «lunes 7 dic, 18:40».
    static func when(_ date: Date, now: Date, calendar: Calendar) -> String {
        let time = formatter("H:mm", calendar).string(from: date)
        let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: date),
                                           to: calendar.startOfDay(for: now)).day ?? 99
        if days == 0 { return "hoje \(time)" }
        if days == 1 { return "ontem \(time)" }
        let day = formatter("EEEE d MMM", calendar).string(from: date).replacingOccurrences(of: ".", with: "")
        return "\(day), \(time)"
    }

    private static func formatter(_ format: String, _ calendar: Calendar) -> DateFormatter {
        let f = DateFormatter()
        f.locale = Locale(identifier: "pt_PT")
        f.calendar = calendar
        f.timeZone = calendar.timeZone
        f.dateFormat = format
        return f
    }

    /// One row of elder_expired_notices; any text column the row may still carry is ignored.
    static func parse(_ row: [String: Any]) -> (elderId: String, notice: ExpiredNotice)? {
        guard let eid = row["elder_id"] as? String, let nid = row["id"] as? String else { return nil }
        return (eid, ExpiredNotice(
            id: nid, isCall: (row["kind"] as? String ?? "call") == "call",
            sender: row["sender"] as? String ?? "", phone: row["phone"] as? String ?? "",
            known: row["known"] as? Bool ?? false, count: max(1, row["call_count"] as? Int ?? 1),
            happenedAt: RemoteRules.parseDate(row["happened_at"] as? String ?? ""),
            seenAt: RemoteRules.parseDate(row["seen_at"] as? String ?? ""),
            expiredAt: RemoteRules.parseDate(row["expired_at"] as? String ?? "")))
    }

    /// The number to call back: a contact's only, never a stranger's.
    var dialable: String? {
        guard known else { return nil }
        var d = ""
        for ch in phone where ch.isNumber || (ch == "+" && d.isEmpty) { d.append(ch) }
        return d.count >= 3 ? d : nil
    }
}

// MARK: - Store

extension FamilyStore {
    /// The 012 settings of a grandparent; without a cloud the sample family gets local defaults.
    func homeSettings(_ elder: ElderProfile) -> HomeV2Settings? {
        elder.homeV2 ?? (isCloudConfigured ? nil : HomeV2Settings())
    }

    /// The order her phone uses now.
    func homeOrder(_ elder: ElderProfile) -> [String] {
        let s = homeSettings(elder) ?? HomeV2Settings()
        let custom = (homeButtons[elder.id] ?? []).map(\.key)
        return HomeOrder.resolve(saved: s.tileOrder, available: HomeOrder.available(
            radio: elder.showRadioTile, bank: elder.showBankTile, whatsapp: elder.showWhatsappTile,
            sos: s.showSosTile, custom: custom))
    }

    func homeButtonLabel(_ elderId: String, key: String) -> String {
        homeButtons[elderId]?.first { $0.key == key }?.label ?? ""
    }

    /// Takes the 012 columns from an elders row (refresh), except the ones waiting to be sent.
    func applyHomeV2(_ row: [String: Any], at i: Int, pending: [String: Any]) {
        guard row["tile_order"] != nil else { return }
        var s = elders[i].homeV2 ?? HomeV2Settings()
        if pending["tile_order"] == nil { s.tileOrder = (row["tile_order"] as? [String] ?? []).filter(HomeOrder.isValidKey) }
        if pending["show_sos_tile"] == nil { s.showSosTile = row["show_sos_tile"] as? Bool ?? false }
        if pending["urgent_contact_id"] == nil { s.urgentContactId = row["urgent_contact_id"] as? String }
        if pending["is_demo"] == nil { s.isDemo = row["is_demo"] as? Bool ?? false }
        if elders[i].homeV2 != s { elders[i].homeV2 = s }
    }

    private func updateHome(_ change: (inout HomeV2Settings) -> Void, column: String, value: Any) {
        let i = currentElderIndex
        guard var s = homeSettings(elders[i]) else { return }
        change(&s)
        elders[i].homeV2 = s
        queueElderField(elders[i].id, column: column, value: value)
    }

    /// Saves a new order; [] goes back to the phone's default. Keys the list does not show keep
    /// their place (HomeOrder.keepHidden).
    func setTileOrder(_ order: [String]) {
        let elder = elders[currentElderIndex]
        let full = order.isEmpty ? [] : HomeOrder.keepHidden(
            saved: homeSettings(elder)?.tileOrder ?? [], order: order, customKnown: homeButtons[elder.id] != nil)
        let saved = HomeOrder.toSave(full)
        updateHome({ $0.tileOrder = saved }, column: "tile_order", value: saved)
    }

    func setSosTile(_ on: Bool) {
        updateHome({ $0.showSosTile = on }, column: "show_sos_tile", value: on)
    }

    /// nil = face 1.
    func setUrgentContact(_ id: String?) {
        updateHome({ $0.urgentContactId = id }, column: "urgent_contact_id", value: id ?? NSNull())
    }

    func setDemoProfile(_ on: Bool) {
        updateHome({ $0.isDemo = on }, column: "is_demo", value: on)
    }

    /// Family buttons and expired notices of every grandparent (end of refresh). A cloud without
    /// 012 answers an error for the notices: the list then stays hidden.
    func refreshHomeV2(ids: String) async {
        let (appData, appStatus, appError) = await rawRequest(
            "GET", "elder_apps?elder_id=in.(\(ids))&on_home=eq.true&select=elder_id,item_id,label,button_label&order=item_id.asc",
            body: nil)
        if appError == nil, (200..<300).contains(appStatus) {
            // Every grandparent gets an entry, so homeButtons[id] != nil means «read».
            var map: [String: [HomeButton]] = [:]
            for e in elders { map[e.id] = [] }
            for row in Self.rows(appData) {
                guard let eid = row["elder_id"] as? String,
                      let key = HomeOrder.customKey(row["item_id"] as? String ?? "") else { continue }
                var label = row["button_label"] as? String ?? ""
                if label.trimmingCharacters(in: .whitespaces).isEmpty { label = row["label"] as? String ?? "" }
                map[eid, default: []].append(HomeButton(key: key, label: FamilyLabels.forDisplay(label).uppercased()))
            }
            if homeButtons != map { homeButtons = map }
        }
        // No row limit: the cloud keeps at most 60 per grandparent, and a shared limit would cut
        // the notices of some grandparents when there are several.
        let (data, status, error) = await rawRequest(
            "GET", "elder_expired_notices?elder_id=in.(\(ids))&select=\(ExpiredNotice.columns)&order=expired_at.desc", body: nil)
        guard error == nil, (200..<300).contains(status) else { return }
        var map: [String: [ExpiredNotice]] = [:]
        for eid in elders.map(\.id) where elders.first(where: { $0.id == eid })?.homeV2 != nil { map[eid] = [] }
        for row in Self.rows(data) {
            guard let (eid, notice) = ExpiredNotice.parse(row) else { continue }
            map[eid, default: []].append(notice)
        }
        if expiredNotices != map { expiredNotices = map }
    }

    /// Removes one notice from the cloud list every family device reads (her phone is not affected).
    func deleteExpiredNotice(_ notice: ExpiredNotice, elderId: String) {
        expiredNotices[elderId]?.removeAll { $0.id == notice.id }
        let path = "elder_expired_notices?elder_id=eq.\(elderId)&id=eq.\(notice.id.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? notice.id)"
        Task {
            let (_, status, error) = await rawRequest("DELETE", path, body: nil)
            if error != nil || !(200..<300).contains(status) {
                showToast("Não foi possível tirar o aviso.", kind: .warning)
            }
        }
    }
}
