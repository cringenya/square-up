import ComposeApp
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
        return MainViewControllerKt.MainViewController(serverAddress: address)
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
