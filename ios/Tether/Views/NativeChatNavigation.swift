import SwiftUI
import UIKit

/// A real UIKit navigation stack around the entire tab screen, so both bars travel with the previous screen.
struct NativeChatNavigation: UIViewControllerRepresentable {
    @Binding var path: [Int64]

    func makeCoordinator() -> Coordinator { Coordinator(path: $path) }

    func makeUIViewController(context: Context) -> UINavigationController {
        let root = UIHostingController(rootView: RootView(messagePath: $path)
            .environment(\.appModel, AppModel.shared).environment(\.router, Router.shared))
        let navigation = ChatContainerNavigationController(rootViewController: root)
        navigation.setNavigationBarHidden(true, animated: false)
        navigation.delegate = context.coordinator
        navigation.interactivePopGestureRecognizer?.isEnabled = false
        let pan = UIPanGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.pan(_:)))
        pan.delegate = context.coordinator
        navigation.view.addGestureRecognizer(pan)
        context.coordinator.navigation = navigation
        return navigation
    }

    func updateUIViewController(_ navigation: UINavigationController, context: Context) {
        context.coordinator.path = $path
        context.coordinator.show(path.last)
    }

    final class Coordinator: NSObject, UINavigationControllerDelegate, UIGestureRecognizerDelegate {
        var path: Binding<[Int64]>
        weak var navigation: UINavigationController?
        var currentThread: Int64?
        var selecting = false
        var interaction: UIPercentDrivenInteractiveTransition?

        init(path: Binding<[Int64]>) { self.path = path }

        func show(_ thread: Int64?) {
            guard let navigation, navigation.transitionCoordinator == nil, thread != currentThread else { return }
            if let thread {
                let chat = UIHostingController(rootView: AnyView(NavigationStack {
                    ThreadView(thread: thread, onBack: { [weak self] in
                        self?.navigation?.popViewController(animated: true)
                    }, onSelectionChange: { [weak self] in self?.selecting = $0 })
                }.background(Color(.systemBackground).ignoresSafeArea())
                    .environment(\.appModel, AppModel.shared).environment(\.router, Router.shared)))
                chat.view.backgroundColor = .systemBackground
                chat.view.isOpaque = true
                // SwiftUI's own navigation stack supplies the chat toolbar and back button. Suppress the
                // outer UIKit stack's back item as well, even if its navigation bar becomes visible.
                chat.navigationItem.hidesBackButton = true
                selecting = false
                currentThread = thread
                if navigation.viewControllers.count > 1 {
                    navigation.setViewControllers([navigation.viewControllers[0], chat], animated: false)
                } else {
                    navigation.pushViewController(chat, animated: true)
                }
            } else if navigation.viewControllers.count > 1 {
                navigation.popToRootViewController(animated: true)
            }
        }

        func navigationController(_ navigationController: UINavigationController, willShow viewController: UIViewController, animated: Bool) {
            navigationController.setNavigationBarHidden(true, animated: false)
        }

        func navigationController(_ navigationController: UINavigationController, didShow viewController: UIViewController, animated: Bool) {
            if viewController === navigationController.viewControllers.first {
                currentThread = nil
                selecting = false
                if !path.wrappedValue.isEmpty { path.wrappedValue = [] }
            } else if path.wrappedValue.last != currentThread {
                show(path.wrappedValue.last)
            }
        }

        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard let navigation, navigation.viewControllers.count > 1, navigation.transitionCoordinator == nil,
                  !selecting, let pan = gestureRecognizer as? UIPanGestureRecognizer else { return false }
            let velocity = pan.velocity(in: navigation.view)
            return velocity.x > 0 && velocity.x > abs(velocity.y) * 1.2
        }

        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }

        @objc func pan(_ gesture: UIPanGestureRecognizer) {
            guard let navigation else { return }
            let width = max(navigation.view.bounds.width, 1)
            let progress = min(max(gesture.translation(in: navigation.view).x / width, 0), 1)
            switch gesture.state {
            case .began:
                interaction = UIPercentDrivenInteractiveTransition()
                navigation.popViewController(animated: true)
            case .changed:
                interaction?.update(progress)
            case .ended:
                if progress > 0.33 || gesture.velocity(in: navigation.view).x > 500 { interaction?.finish() }
                else { interaction?.cancel() }
                interaction = nil
            case .cancelled, .failed:
                interaction?.cancel()
                interaction = nil
            default: break
            }
        }

        func navigationController(_ navigationController: UINavigationController, animationControllerFor operation: UINavigationController.Operation,
                                  from fromVC: UIViewController, to toVC: UIViewController) -> UIViewControllerAnimatedTransitioning? {
            operation == .pop ? PopAnimator() : nil
        }

        func navigationController(_ navigationController: UINavigationController,
                                  interactionControllerFor animationController: UIViewControllerAnimatedTransitioning) -> UIViewControllerInteractiveTransitioning? {
            interaction
        }
    }
}

/// SwiftUI's nested navigation can request the outer bar to reappear during a push or cancelled pop.
/// The outer controller only owns transitions; each hosted screen draws its own navigation bar.
private final class ChatContainerNavigationController: UINavigationController {
    override func setNavigationBarHidden(_ hidden: Bool, animated: Bool) {
        super.setNavigationBarHidden(true, animated: animated)
    }
}

private final class PopAnimator: NSObject, UIViewControllerAnimatedTransitioning {
    func transitionDuration(using transitionContext: UIViewControllerContextTransitioning?) -> TimeInterval { 0.28 }

    func animateTransition(using context: UIViewControllerContextTransitioning) {
        guard let from = context.view(forKey: .from), let to = context.view(forKey: .to),
              let destination = context.viewController(forKey: .to) else { context.completeTransition(false); return }
        let container = context.containerView
        let width = container.bounds.width
        to.frame = context.finalFrame(for: destination)
        to.transform = CGAffineTransform(translationX: -width * 0.25, y: 0)
        container.insertSubview(to, belowSubview: from)
        UIView.animate(withDuration: transitionDuration(using: context), delay: 0, options: .curveEaseOut) {
            from.transform = CGAffineTransform(translationX: width, y: 0)
            to.transform = .identity
        } completion: { _ in
            let cancelled = context.transitionWasCancelled
            from.transform = .identity
            to.transform = .identity
            if cancelled { to.removeFromSuperview() }
            context.completeTransition(!cancelled)
        }
    }
}
