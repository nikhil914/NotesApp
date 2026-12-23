import Shared
import SwiftUI

@main
struct iOSApp: App {
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            NotepadView()
                .ignoresSafeArea()
                .onOpenURL { IosApp.shared.open(url: $0) }
        }
        .onChange(of: scenePhase) { phase in
            if phase == .background { saveSession() }
        }
    }

    /// Asks for a little extra time, because the system may stop the app right after this.
    private func saveSession() {
        var task = UIBackgroundTaskIdentifier.invalid
        let finish = {
            if task != .invalid {
                UIApplication.shared.endBackgroundTask(task)
                task = .invalid
            }
        }
        task = UIApplication.shared.beginBackgroundTask(expirationHandler: finish)
        IosApp.shared.saveSession(onDone: finish)
    }
}

struct NotepadView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        IosApp.shared.viewController()
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
