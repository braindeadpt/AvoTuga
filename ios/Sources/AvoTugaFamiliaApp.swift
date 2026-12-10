import SwiftUI

@main
struct AvoTugaFamiliaApp: App {
    @StateObject private var store = FamilyStore()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(store)
        }
    }
}
