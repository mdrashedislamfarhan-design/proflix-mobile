import UIKit
import WebKit
import Capacitor

class ProflixViewController: CAPBridgeViewController {
    private let ruleListIdentifier = "com.proflixultra.adblock.v1"

    override var preferredStatusBarStyle: UIStatusBarStyle {
        return .lightContent
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        let proflixBg = UIColor(red: 20/255.0, green: 20/255.0, blue: 20/255.0, alpha: 1.0)
        view.backgroundColor = proflixBg
        webView?.backgroundColor = proflixBg
        webView?.scrollView.backgroundColor = proflixBg
        webView?.isOpaque = false
        webView?.allowsBackForwardNavigationGestures = true

        injectRuntimeAndPopupGuard()
        installContentBlocker()
    }

    private func injectRuntimeAndPopupGuard() {
        guard let controller = webView?.configuration.userContentController else { return }

        // Marks native app runtime so the Entry Gateway page is automatically skipped
        // and blocks third-party ad popups while preserving Firebase/Google OAuth.
        let scriptSource = """
        (function() {
          try { localStorage.setItem('proflix_entry_seen', '1'); } catch (e) {}
          window.proflixMobile = { isMobile: true, platform: 'ios', version: '1.0.0', adBlockEnabled: true };
          window.proflixDesktop = { isDesktop: true, platform: 'ios', version: '1.0.0', adBlockEnabled: true };
          if (!window.__proflixPopupGuard) {
            window.__proflixPopupGuard = true;
            var origOpen = window.open;
            window.open = function(url) {
              try {
                var s = String(url || '');
                if (
                  s.indexOf('accounts.google.com') !== -1 ||
                  s.indexOf('proflixultra.firebaseapp.com') !== -1 ||
                  s.indexOf('proflixultra.vercel.app') !== -1
                ) {
                  return origOpen.apply(window, arguments);
                }
              } catch (e) {}
              return null;
            };
          }
        })();
        """

        let userScript = WKUserScript(
            source: scriptSource,
            injectionTime: .atDocumentStart,
            forMainFrameOnly: false
        )
        controller.addUserScript(userScript)
    }

    private func installContentBlocker() {
        guard let controller = webView?.configuration.userContentController else { return }
        guard let ruleUrl = Bundle.main.url(forResource: "adblock-rules", withExtension: "json", subdirectory: "public"),
              let rulesJson = try? String(contentsOf: ruleUrl, encoding: .utf8) else {
            return
        }

        WKContentRuleListStore.default().lookUpContentRuleList(forIdentifier: ruleListIdentifier) { [weak self] cachedList, _ in
            if let cachedList = cachedList {
                DispatchQueue.main.async {
                    controller.add(cachedList)
                }
                return
            }

            guard let self = self else { return }
            WKContentRuleListStore.default().compileContentRuleList(
                forIdentifier: self.ruleListIdentifier,
                encodedContentRuleList: rulesJson
            ) { compiledList, error in
                if let compiledList = compiledList, error == nil {
                    DispatchQueue.main.async {
                        controller.add(compiledList)
                        self.webView?.reload()
                    }
                }
            }
        }
    }
}

@UIApplicationMain
class AppDelegate: UIResponder, UIApplicationDelegate {

    var window: UIWindow?

    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        let win = UIWindow(frame: UIScreen.main.bounds)
        win.backgroundColor = UIColor(red: 20/255.0, green: 20/255.0, blue: 20/255.0, alpha: 1.0)
        win.rootViewController = ProflixViewController()
        win.makeKeyAndVisible()
        self.window = win
        return true
    }

    func applicationWillResignActive(_ application: UIApplication) {}
    func applicationDidEnterBackground(_ application: UIApplication) {}
    func applicationWillEnterForeground(_ application: UIApplication) {}
    func applicationDidBecomeActive(_ application: UIApplication) {}
    func applicationWillTerminate(_ application: UIApplication) {}

    func application(_ app: UIApplication, open url: URL, options: [UIApplication.OpenURLOptionsKey: Any] = [:]) -> Bool {
        return ApplicationDelegateProxy.shared.application(app, open: url, options: options)
    }

    func application(_ application: UIApplication, continue userActivity: NSUserActivity, restorationHandler: @escaping ([UIUserActivityRestoring]?) -> Void) -> Bool {
        return ApplicationDelegateProxy.shared.application(application, continue: userActivity, restorationHandler: restorationHandler)
    }
}
