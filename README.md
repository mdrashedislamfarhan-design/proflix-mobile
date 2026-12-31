# PROFLIX Mobile App (Android & iOS)

Built with **Capacitor 7**, wrapping the live web app at `https://proflixultra.vercel.app` so all features stay up to date automatically.

## Included Features
- **Built-in Ad, Tracker & Popup Blocker** (3,500+ domains, streaming popunders & redirect networks blocked):
  - **Android**: `shouldInterceptRequest` native WebView blocker (`adblock_domains.txt`)
  - **iOS**: Native Apple `WKContentRuleList` content blocker (`adblock-rules.json`)
- **Entry Gateway auto-skip** inside both apps (`window.proflixMobile` + `proflix_entry_seen`)
- **True fullscreen landscape video** & dark `#141414` theme
- **Google/Firebase Sign-In popup support** (spam popups blocked)
- **Offline fallback screen** (`www/offline.html`)

## Cloud Builds (GitHub Actions)
- **Android**: `PROFLIX.apk` built on `ubuntu-latest` (signed release APK)
- **iOS**: `PROFLIX.ipa` built on `macos-latest` (unsigned IPA for AltStore / SideStore / Sideloadly)
