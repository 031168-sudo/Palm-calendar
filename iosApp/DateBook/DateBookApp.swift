import SwiftUI
import Shared
import WidgetKit

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }
    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

struct RootView: View {
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        ComposeView()
            .ignoresSafeArea(.keyboard)
            .onOpenURL { url in
                IosWidgetBridge.shared.handleUrl(url: url.absoluteString)
            }
            .onChange(of: scenePhase) { phase in
                if phase == .active || phase == .background {
                    IosWidgetBridge.shared.updateSnapshot()
                }
            }
    }
}

@main
struct DateBookApp: App {
    init() {
        NotificationCenter.default.addObserver(
            forName: Notification.Name("DateBookWidgetNeedsReload"),
            object: nil,
            queue: .main
        ) { _ in
            WidgetCenter.shared.reloadAllTimelines()
        }
    }

    var body: some Scene {
        WindowGroup {
            RootView()
        }
    }
}
