import Foundation
import Security

/// Pairing codes (the HMAC key of each grandparent's phone) live in the Keychain, one item
/// per elder, readable only on this iPhone after the first unlock. Never in UserDefaults or logs.
enum RemotePairing {
    /// Stored name: changing it would unpair the iPhones already in use.
    private static let service = "pt.avotuga.familia.pairing"

    static func code(for elderId: String) -> String? {
        var query = baseQuery(elderId)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess,
              let data = out as? Data, let text = String(data: data, encoding: .utf8) else { return nil }
        return RemoteSigner.normalizedCode(text)
    }

    /// Stores the normalized code. False when the code is invalid or the Keychain refused.
    @discardableResult
    static func save(_ raw: String, for elderId: String) -> Bool {
        guard let code = RemoteSigner.normalizedCode(raw) else { return false }
        SecItemDelete(baseQuery(elderId) as CFDictionary)
        var item = baseQuery(elderId)
        item[kSecValueData as String] = Data(code.utf8)
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
    }

    static func remove(for elderId: String) {
        SecItemDelete(baseQuery(elderId) as CFDictionary)
    }

    private static func baseQuery(_ elderId: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: elderId]
    }
}
