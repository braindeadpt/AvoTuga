import Foundation

// Pure rules of family photo sync: constants, object paths, the sender name, the outbox
// job model and the classification of storage and REST answers. Foundation only (no UIKit,
// no FamilyStore), so the same file also builds and runs on a Mac for the self-test.

enum PhotoKind: String, Codable, CaseIterable, Sendable {
    case contacts, reminders, album
}

enum PhotoRules {
    // MARK: Constants (shared with the phone and the Android family app)

    static let bucket = "family-photos"
    static let maxFileBytes = 1_048_576
    static let albumTargetBytes = 921_600
    static let faceSide = 512
    static let faceQuality = 0.85
    static let boxMaxSide = 1024
    static let boxQuality = 0.85
    static let albumMaxSide = 1600
    static let albumQualities: [Double] = [0.82, 0.72, 0.62]
    /// Quality of the one re-encode after a TOO_BIG answer.
    static let shrinkQuality = 0.62
    static let maxSide = 4096
    static let maxPixels = 16_000_000
    static let blankSamplePx = 48
    static let blankMeanMax = 12.0
    static let blankSdMax = 6.0
    static let capAlbumRows = 60
    static let senderMax = 10
    static let pickMax = 10
    static let thumbPx = 256
    /// OUTBOX_BACKOFF: 15 s, 1 min, 5 min, 30 min, then every 30 min.
    static let outboxBackoff: [TimeInterval] = [15, 60, 300, 1800]
    static let failAfter: TimeInterval = 14 * 86_400
    static let notReadyRetry: TimeInterval = 3600
    static let sweepEvery: TimeInterval = 86_400
    static let sweepGrace: TimeInterval = 86_400
    static let reuploadBeforeLink: TimeInterval = 12 * 3600
    static let readTimeout: TimeInterval = 60
    /// Most bytes read from a JSON answer (an S4 list of 1000 entries is about 400 KB).
    static let maxJsonBytes = 4 * 1_048_576

    // MARK: Paths

    private static let pathRegex = try! NSRegularExpression(
        pattern: "^[A-Za-z0-9_-]{1,64}/(contacts|reminders|album)/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.jpg$")
    private static let elderRegex = try! NSRegularExpression(pattern: "^[A-Za-z0-9_-]{1,64}$")
    private static let uuidRegex = try! NSRegularExpression(
        pattern: "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    private static func matches(_ rx: NSRegularExpression, _ s: String) -> Bool {
        rx.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil
    }

    /// A new lowercase uuid v4, created once per picked photo and reused by every retry.
    static func newUUID() -> String { UUID().uuidString.lowercased() }

    /// Elder ids must fit the path charset for photos to work.
    static func isValidElderId(_ id: String) -> Bool { matches(elderRegex, id) }

    static func isValidUUID(_ s: String) -> Bool { matches(uuidRegex, s) }

    static func objectPath(elderId: String, kind: PhotoKind, uuid: String) -> String? {
        let path = "\(elderId)/\(kind.rawValue)/\(uuid).jpg"
        return matches(pathRegex, path) ? path : nil
    }

    /// The path regex, plus the first segment equals this elder and the second this kind.
    static func isValidPath(_ value: String, elderId: String, kind: PhotoKind) -> Bool {
        guard matches(pathRegex, value) else { return false }
        let parts = value.split(separator: "/", omittingEmptySubsequences: false)
        return parts.count == 3 && parts[0] == elderId && parts[1] == kind.rawValue
    }

    static func uuidOf(_ path: String) -> String? {
        guard let last = path.split(separator: "/").last, last.hasSuffix(".jpg") else { return nil }
        let uuid = String(last.dropLast(4))
        return isValidUUID(uuid) ? uuid : nil
    }

    /// First 8 characters of the uuid: the only part of a path a log line may show.
    static func logId(_ path: String) -> String {
        String((uuidOf(path) ?? "--------").prefix(8))
    }

    /// A photo column as read from a REST row: JSON null, a missing value or a non-string is "".
    static func cloudValue(_ raw: Any?) -> String {
        guard let s = raw as? String else { return "" }
        return s.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // MARK: Sender name

    /// Characters 011 refuses even though they are letters or marks (fillers, joiners, invisible
    /// separators), so the database never answers 23514 for a name cleaned here.
    private static let refusedScalars: [ClosedRange<UInt32>] = [
        0x00AD...0x00AD, 0x034F...0x034F, 0x061C...0x061C, 0x115F...0x1160, 0x17B4...0x17B5,
        0x180E...0x180E, 0x200B...0x200F, 0x2028...0x202E, 0x2060...0x206F, 0x2800...0x2800,
        0x3164...0x3164, 0xFEFF...0xFEFF, 0xFFA0...0xFFA0, 0xFFF9...0xFFFB, 0xE0000...0xE007F
    ]

    private static func allowedInSender(_ u: Unicode.Scalar) -> Bool {
        if u == " " || u == "." || u == "'" || u == "-" { return true }
        if refusedScalars.contains(where: { $0.contains(u.value) }) { return false }
        switch u.properties.generalCategory {
        case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter,
             .nonspacingMark, .spacingMark, .enclosingMark:
            return true
        default:
            return false
        }
    }

    /// NFC, keep only letters, marks, space . ' -, collapse spaces, trim, cut to SENDER_MAX code
    /// points, trim again. Empty means no name.
    static func cleanSender(_ raw: String) -> String {
        let kept = typedSender(raw)
        return kept.trimmingCharacters(in: .whitespaces)
    }

    /// The same cleaning for a text field while typing: it keeps one trailing space so a
    /// second word can still be typed.
    static func typedSender(_ raw: String) -> String {
        let nfc = raw.precomposedStringWithCanonicalMapping
        var out = String.UnicodeScalarView()
        for u in nfc.unicodeScalars where allowedInSender(u) {
            if u == " " && (out.isEmpty || out.last == " ") { continue }
            out.append(u)
        }
        let cut = String(String.UnicodeScalarView(out.prefix(senderMax)))
        return cut
    }

    // MARK: Outbox timing

    static func backoff(attempts: Int) -> TimeInterval {
        let i = max(0, attempts - 1)
        return outboxBackoff[min(i, outboxBackoff.count - 1)]
    }

    /// After 14 days of trying a job becomes FAILED (shown with «Reintentar»).
    static func hasExpired(createdAt: Date, now: Date) -> Bool {
        now.timeIntervalSince(createdAt) > failAfter
    }

    /// REUPLOAD_BEFORE_LINK. With no upload date (the upload answered "already exists") the file's
    /// age is unknown, so it is always uploaded again; the device clock never decides this.
    static func needsReupload(uploadedAt: Date?, serverNow: Date) -> Bool {
        guard let uploadedAt else { return true }
        return serverNow.timeIntervalSince(uploadedAt) > reuploadBeforeLink
    }

    // MARK: Cloud reads against local changes

    /// A refresh takes a read token (the outbox's change counter) before its first GET. A row this
    /// device linked, cleared or picked a photo for after that token (`touched` is newer) is not
    /// judged by that refresh: its answer may predate the change and would undo it.
    static func isStaleCloudRead(touched: Int?, readToken: Int) -> Bool {
        (touched ?? 0) > readToken
    }

    // MARK: Sweep

    /// After a sweep that stopped on a failed read, the next try waits this long.
    static let sweepRetryAfterAbort: TimeInterval = 3600

    /// Due once SWEEP_EVERY has passed since `last` (seconds since 1970; 0 is never), or when the
    /// clock went backwards.
    static func sweepDue(last: TimeInterval, now: TimeInterval) -> Bool {
        last <= 0 || now - last >= sweepEvery || now < last
    }

    /// The stamp written when a sweep stops on a failed read: due again in sweepRetryAfterAbort.
    static func sweepStampAfterAbort(now: TimeInterval) -> TimeInterval {
        now - sweepEvery + sweepRetryAfterAbort
    }

    struct ListedObject: Equatable, Sendable {
        var path: String
        var createdAt: Date?
    }

    /// Files to delete: unreferenced, not used by any outbox job, and older than SWEEP_GRACE on
    /// the server clock. A file with no date is kept.
    static func sweepCandidates(listed: [ListedObject], referenced: Set<String>,
                                pending: Set<String>, serverNow: Date) -> [String] {
        listed.compactMap { o in
            guard !referenced.contains(o.path), !pending.contains(o.path),
                  let at = o.createdAt, serverNow.timeIntervalSince(at) > sweepGrace else { return nil }
            return o.path
        }
    }

    // MARK: Content checks

    static func isJpegMagic(_ data: Data) -> Bool {
        data.count >= 3 && data.prefix(3).elementsEqual([0xFF, 0xD8, 0xFF])
    }

    static func boundsOk(width: Int, height: Int) -> Bool {
        width > 0 && height > 0 && width <= maxSide && height <= maxSide && width * height <= maxPixels
    }

    /// A download is accepted only without a Content-Encoding (or with `identity`).
    static func acceptsContentEncoding(_ value: String?) -> Bool {
        guard let v = value?.trimmingCharacters(in: .whitespaces), !v.isEmpty else { return true }
        return v.lowercased() == "identity"
    }

    /// BLANK, as the phone's looksBlank: luma of a 48×48 sample, mean < 12 or std-dev < 6.
    /// `rgba` holds 4 bytes per pixel.
    static func isBlank(rgba: [UInt8]) -> Bool {
        let n = rgba.count / 4
        guard n > 0 else { return true }
        var sum = 0.0
        var sumSq = 0.0
        for i in 0..<n {
            let y = 0.299 * Double(rgba[i * 4]) + 0.587 * Double(rgba[i * 4 + 1]) + 0.114 * Double(rgba[i * 4 + 2])
            sum += y
            sumSq += y * y
        }
        let mean = sum / Double(n)
        let sd = (max(0, sumSq / Double(n) - mean * mean)).squareRoot()
        return mean < blankMeanMax || sd < blankSdMax
    }

    // MARK: HTTP helpers

    /// `Authorization: Bearer` goes only with keys that are JWTs.
    static func usesBearer(_ key: String) -> Bool { key.hasPrefix("eyJ") }

    /// https only; plain http only to this computer or the Android emulator host (local builds).
    static func isAllowedBase(_ url: URL) -> Bool {
        switch url.scheme?.lowercased() {
        case "https": return url.host != nil
        case "http": return ["127.0.0.1", "localhost", "10.0.2.2"].contains(url.host?.lowercased() ?? "")
        default: return false
        }
    }

    /// Total of a `Content-Range` header such as `0-0/12` or `*/0`.
    static func contentRangeTotal(_ header: String?) -> Int? {
        guard let header, let slash = header.lastIndex(of: "/") else { return nil }
        return Int(header[header.index(after: slash)...])
    }

    private static let httpDate: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "GMT")
        f.dateFormat = "EEE, dd MMM yyyy HH:mm:ss zzz"
        return f
    }()

    static func parseHttpDate(_ s: String?) -> Date? {
        guard let s else { return nil }
        return httpDate.date(from: s)
    }

    static func parseTimestamp(_ s: String?) -> Date? {
        guard let s else { return nil }
        let frac = ISO8601DateFormatter()
        frac.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = frac.date(from: s) { return d }
        let plain = ISO8601DateFormatter()
        plain.formatOptions = [.withInternetDateTime]
        if let d = plain.date(from: s) { return d }
        // PostgREST writes timestamptz as 2026-12-09T01:15:45.653123+00:00.
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        for format in ["yyyy-MM-dd'T'HH:mm:ss.SSSSSSXXXXX", "yyyy-MM-dd'T'HH:mm:ssXXXXX"] {
            f.dateFormat = format
            if let d = f.date(from: s) { return d }
        }
        return nil
    }

    // MARK: Answers

    enum StorageResult: String, Codable, Sendable {
        case ok, alreadyThere, refused, badKey, notReady, notFound, tooBig, badType, offline
    }

    /// The storage mapping of S1-S4, by `code` only, rows in order. `status` 0 is a network failure.
    static func classifyStorage(status: Int, body: Data?) -> StorageResult {
        if (200..<300).contains(status) { return .ok }
        if status == 0 || status >= 500 { return .offline }
        if status == 401 { return .badKey }
        guard let body, let obj = try? JSONSerialization.jsonObject(with: body) as? [String: Any],
              let code = obj["code"] as? String else { return .offline }
        let message = obj["message"] as? String ?? ""
        switch code {
        case "KeyAlreadyExists": return .alreadyThere
        case "AccessDenied":
            if message.hasPrefix("new row violates row-level security") || message == "Access denied" {
                return .refused
            }
            return .badKey
        case "NoSuchBucket": return .notReady
        case "NoSuchKey": return .notFound
        case "EntityTooLarge": return .tooBig
        case "InvalidMimeType": return .badType
        default: return .offline
        }
    }

    enum RestResult: String, Codable, Sendable {
        /// `refused` is an RLS or grant refusal (42501); `badValue` a CHECK failure (23514).
        case ok, rowMissing, refused, badValue, notReady, badKey, offline
    }

    /// REST calls R1-R6, by PostgREST `code`. `expectRows`: an empty 2xx array is ROW_MISSING (R1).
    static func classifyRest(status: Int, body: Data?, expectRows: Bool = false) -> RestResult {
        if (200..<300).contains(status) {
            if expectRows {
                let rows = (body.flatMap { try? JSONSerialization.jsonObject(with: $0) }) as? [Any]
                guard let rows else { return .offline }
                return rows.isEmpty ? .rowMissing : .ok
            }
            return .ok
        }
        if status == 0 || status >= 500 { return .offline }
        let obj = (body.flatMap { try? JSONSerialization.jsonObject(with: $0) }) as? [String: Any]
        let code = obj?["code"] as? String ?? ""
        switch code {
        case "42501": return .refused
        case "23514": return .badValue
        case "PGRST205", "42P01": return .notReady
        case _ where code.hasPrefix("PGRST3"): return .badKey
        default: return status == 401 ? .badKey : .offline
        }
    }

    // MARK: Album tiles

    private static let months = ["ene", "feb", "mar", "abr", "may", "jun",
                                 "jul", "ago", "sept", "oct", "nov", "dic"]

    /// «Pilar · 8 dic», or «8 dic» with no name.
    static func tileLabel(sender: String, date: Date?, calendar: Calendar = .current) -> String {
        let day: String
        if let date {
            let c = calendar.dateComponents([.day, .month], from: date)
            day = "\(c.day ?? 1) \(months[max(0, min(11, (c.month ?? 1) - 1))])"
        } else {
            day = ""
        }
        let name = cleanSender(sender)
        return [name, day].filter { !$0.isEmpty }.joined(separator: " · ")
    }
}

// MARK: - Outbox jobs

struct PhotoJob: Codable, Equatable, Identifiable, Sendable {
    enum Op: String, Codable, Sendable {
        case set, clear
        case albumAdd = "album_add"
        case albumRemove = "album_remove"
        case deleteObject = "delete_object"
    }

    enum State: String, Codable, Sendable {
        case queued, uploading
        case waitingRow = "waiting_row"
        case done, full, failed
    }

    var jobId: String = PhotoRules.newUUID()
    var op: Op
    var kind: PhotoKind
    /// Contact or reminder id; the photo uuid for album jobs.
    var rowId: String
    var elderId: String
    /// The object this job writes (set, album_add) or removes (clear: "", the rest: the path).
    var path: String
    /// set/clear: the path linked before, deleted once the new state is linked.
    var oldPath: String = ""
    var sender: String = ""
    var createdAt: Date
    /// Server `Date` of a 200 from S1 only.
    var uploadedAt: Date?
    var attempts: Int = 0
    var nextAt: Date
    var state: State = .queued
    /// The last answer category, never a message (no paths or ids).
    var error: String = ""
    /// True once the bytes were re-encoded after a TOO_BIG answer.
    var shrunk: Bool?

    var id: String { jobId }

    var isPending: Bool { state == .queued || state == .uploading || state == .waitingRow }

    /// Object paths this job still needs: the sweep never deletes them.
    var paths: [String] { [path, oldPath].filter { !$0.isEmpty } }

    var rowKey: String { "\(kind.rawValue)/\(rowId)" }
}

extension PhotoRules {
    /// A newer set or clear of the same (kind, rowId) replaces every older pending one. An older
    /// job that may have uploaded already leaves its file to a delete_object job.
    static func supersede(_ jobs: [PhotoJob], with new: PhotoJob, now: Date) -> [PhotoJob] {
        guard new.op == .set || new.op == .clear else { return jobs + [new] }
        var out: [PhotoJob] = []
        for job in jobs {
            let sameRow = (job.op == .set || job.op == .clear) && job.kind == new.kind && job.rowId == new.rowId
            guard sameRow, job.state != .done else { out.append(job); continue }
            let mayHaveUploaded = job.uploadedAt != nil || job.attempts > 0
                || job.state == .uploading || job.state == .waitingRow
            if job.op == .set, !job.path.isEmpty, mayHaveUploaded {
                out.append(PhotoJob(op: .deleteObject, kind: job.kind, rowId: job.rowId, elderId: job.elderId,
                                    path: job.path, createdAt: now, nextAt: now))
            }
        }
        return out + [new]
    }

    /// «Reintentar», and an album job set to full once her album has room again: a fresh start,
    /// back to the step it had reached.
    static func requeued(_ job: PhotoJob, now: Date) -> PhotoJob {
        var j = job
        j.state = j.uploadedAt == nil ? .queued : .waitingRow
        j.attempts = 0
        j.error = ""
        j.createdAt = now
        j.nextAt = now
        return j
    }

    /// The album is full only by her album rows (R4), never by this device's own jobs.
    static func albumIsFull(rowCount: Int) -> Bool { rowCount >= capAlbumRows }

    /// Album jobs of `elderId` left at full go back to the queue once R4 shows room.
    static func requeueFull(_ jobs: [PhotoJob], elderId: String, now: Date) -> [PhotoJob] {
        jobs.map { j in
            j.op == .albumAdd && j.elderId == elderId && j.state == .full ? requeued(j, now: now) : j
        }
    }

    /// An album job stopped because her album has CAP_ALBUM_ROWS rows (the R5 pre-check or the
    /// R2-check). A full set by an S1 refusal (`refused`) is not this: R4 may show room there.
    static func stoppedAtFullAlbum(_ job: PhotoJob) -> Bool {
        job.op == .albumAdd && job.state == .full && job.error == "full"
    }

    /// «Quitar» on an album job that has certainly left nothing in her album: never tried, or
    /// stopped at a full album (both of those checks found no row using this photo). Any other job
    /// may have written its row with the answer lost, so it is removed in the cloud (R3, then S3).
    static func albumJobLeftNothing(_ job: PhotoJob) -> Bool {
        guard job.op == .albumAdd, job.uploadedAt == nil else { return false }
        return stoppedAtFullAlbum(job) || (job.state == .queued && job.attempts == 0)
    }

    /// Order of work: oldest first.
    static func dueJobs(_ jobs: [PhotoJob], now: Date) -> [PhotoJob] {
        jobs.filter { $0.isPending && $0.nextAt <= now }.sorted { $0.createdAt < $1.createdAt }
    }
}

// MARK: - What the editors and the album show

enum PhotoNote: Equatable, Sendable {
    case none
    case pickedNotSaved
    case sending
    case offline
    case done(phoneNotSeenYet: Bool)
    case localOnly
    case noCloud
    case failed(reason: String)
}

extension PhotoRules {
    /// The reason shown after «No se pudo enviar la foto: %s.».
    static func failureReason(_ error: String) -> String {
        switch error {
        case StorageResult.refused.rawValue, StorageResult.alreadyThere.rawValue, "full":
            return "o espaço de fotos está cheio"
        case StorageResult.tooBig.rawValue: return "la foto es demasiado grande"
        case StorageResult.badKey.rawValue: return "la clave de la nube no es válida"
        case StorageResult.offline.rawValue: return "no hay conexión"
        default: return "a nuvem ainda não está preparada para fotos"
        }
    }

    static func note(picked: Bool, job: PhotoJob?, hasLocalPhoto: Bool, photoObject: String?,
                     cloudConfigured: Bool, linkedAt: Date?, phoneSeenAt: Date?) -> PhotoNote {
        if !cloudConfigured { return (picked || hasLocalPhoto) ? .noCloud : .none }
        if picked { return .pickedNotSaved }
        if let job, job.op == .set {
            switch job.state {
            case .failed, .full: return .failed(reason: failureReason(job.error))
            case .done: break
            default: return job.error == StorageResult.offline.rawValue ? .offline : .sending
            }
        }
        if let photoObject, !photoObject.isEmpty {
            let notSeen = linkedAt.map { at in (phoneSeenAt ?? .distantPast) < at } ?? false
            return .done(phoneNotSeenYet: notSeen)
        }
        return hasLocalPhoto ? .localOnly : .none
    }
}
