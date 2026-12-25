import ComposeApp
import Security
import SwiftUI

@main
struct SquareUpApp: App {
    var body: some Scene {
        WindowGroup {
            SquareUpView()
                .ignoresSafeArea()
        }
    }
}

private struct SquareUpView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        let address = Bundle.main.object(forInfoDictionaryKey: "SquareUpApiURL") as? String ?? "http://localhost:8080"
        return MainViewControllerKt.MainViewController(
            serverAddress: address,
            readSavedSession: SessionKeychain.read,
            writeSavedSession: SessionKeychain.write
        )
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}

private enum SessionKeychain {
    private static func query(_ address: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "squareup.session",
            kSecAttrAccount as String: address
        ]
    }

    static func read(_ address: String) -> String? {
        var request = query(address)
        request[kSecReturnData as String] = true
        request[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(request as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func write(_ address: String, _ session: String?) {
        var request = query(address)
        guard let session else {
            SecItemDelete(request as CFDictionary)
            return
        }
        let data = Data(session.utf8)
        let status = SecItemUpdate(request as CFDictionary, [kSecValueData as String: data] as CFDictionary)
        if status == errSecItemNotFound {
            request[kSecValueData as String] = data
            request[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
            SecItemAdd(request as CFDictionary, nil)
        }
    }
}
