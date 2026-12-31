/**
 * Applies PROFLIX native customizations (ad blocker, fullscreen video, dark theme,
 * app icons, and Android release signing) right after `npx cap add <platform>`.
 */
const fs = require('fs');
const path = require('path');

const ROOT = path.join(__dirname, '..');
const target = process.argv[2];

function copyDirRecursive(src, dest) {
  fs.mkdirSync(dest, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    const srcPath = path.join(src, entry.name);
    const destPath = path.join(dest, entry.name);
    if (entry.isDirectory()) {
      copyDirRecursive(srcPath, destPath);
    } else {
      fs.copyFileSync(srcPath, destPath);
    }
  }
}

function applyAndroid() {
  const androidDir = path.join(ROOT, 'android');
  if (!fs.existsSync(androidDir)) {
    throw new Error('android/ directory not found. Run `npx cap add android` first.');
  }

  // 1. Copy custom MainActivity.java (ad blocker, fullscreen video, popup guard, offline page)
  const mainActivityDest = path.join(
    androidDir,
    'app',
    'src',
    'main',
    'java',
    'com',
    'proflixultra',
    'mobile',
    'MainActivity.java'
  );
  fs.mkdirSync(path.dirname(mainActivityDest), { recursive: true });
  fs.copyFileSync(path.join(ROOT, 'native', 'android', 'MainActivity.java'), mainActivityDest);
  console.log('Copied MainActivity.java');

  // 2. Copy pre-generated PROFLIX launcher icons
  const resSrc = path.join(ROOT, 'assets', 'android-res');
  const resDest = path.join(androidDir, 'app', 'src', 'main', 'res');
  if (fs.existsSync(resSrc)) {
    copyDirRecursive(resSrc, resDest);
    console.log('Copied Android mipmap icons');
  }

  // 3. Ensure adaptive icon background is solid #141414
  const bgColorFile = path.join(resDest, 'values', 'ic_launcher_background.xml');
  fs.mkdirSync(path.dirname(bgColorFile), { recursive: true });
  fs.writeFileSync(
    bgColorFile,
    `<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background">#141414</color>\n</resources>\n`,
    'utf8'
  );

  // 4. Dark theme window background + status bar
  const stylesFile = path.join(resDest, 'values', 'styles.xml');
  if (fs.existsSync(stylesFile)) {
    let xml = fs.readFileSync(stylesFile, 'utf8');
    if (!xml.includes('android:windowBackground')) {
      xml = xml.replace(
        /<style name="AppTheme\.NoActionBar"[^>]*>/,
        (m) =>
          `${m}\n        <item name="android:windowBackground">#141414</item>\n        <item name="android:statusBarColor">#141414</item>\n        <item name="android:navigationBarColor">#141414</item>`
      );
      fs.writeFileSync(stylesFile, xml, 'utf8');
      console.log('Updated styles.xml with dark theme');
    }
  }

  // 5. Ensure AndroidManifest.xml supports hardware acceleration & orientation changes for video fullscreen
  const manifestFile = path.join(androidDir, 'app', 'src', 'main', 'AndroidManifest.xml');
  if (fs.existsSync(manifestFile)) {
    let manifest = fs.readFileSync(manifestFile, 'utf8');
    if (!manifest.includes('android:hardwareAccelerated="true"')) {
      manifest = manifest.replace('<application', '<application\n        android:hardwareAccelerated="true"');
    }
    if (!manifest.includes('android:usesCleartextTraffic')) {
      manifest = manifest.replace('<application', '<application\n        android:usesCleartextTraffic="true"');
    }
    if (!manifest.includes('REQUEST_INSTALL_PACKAGES')) {
      manifest = manifest.replace(
        '</manifest>',
        '    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />\n</manifest>'
      );
    }
    fs.writeFileSync(manifestFile, manifest, 'utf8');
    console.log('Updated AndroidManifest.xml');
  }

  // 5b. Sync versionName / versionCode from package.json and ensure cacheDir is exposed in file_paths.xml
  const pkg = JSON.parse(fs.readFileSync(path.join(ROOT, 'package.json'), 'utf8'));
  const verName = pkg.version || '1.0.0';
  const parts = verName.split('.').map((n) => parseInt(n, 10) || 0);
  const verCode = Math.max(1, (parts[0] || 0) * 10000 + (parts[1] || 0) * 100 + (parts[2] || 0));
  const filePathsXml = path.join(resDest, 'xml', 'file_paths.xml');
  if (fs.existsSync(filePathsXml)) {
    let fp = fs.readFileSync(filePathsXml, 'utf8');
    if (!fp.includes('cache-path')) {
      fp = fp.replace('</paths>', '    <cache-path name="updates" path="updates/" />\n</paths>');
      fs.writeFileSync(filePathsXml, fp, 'utf8');
      console.log('Added cache-path for APK auto-updater to file_paths.xml');
    }
  }

  // 6. Sync app version & wire release signing in android/app/build.gradle when CI provides a keystore
  const gradleFile = path.join(androidDir, 'app', 'build.gradle');
  if (fs.existsSync(gradleFile)) {
    let gradle = fs.readFileSync(gradleFile, 'utf8');
    gradle = gradle.replace(/versionCode\s+\d+/, `versionCode ${verCode}`);
    gradle = gradle.replace(/versionName\s+"[^"]*"/, `versionName "${verName}"`);
    if (!gradle.includes('PROFLIX_KEYSTORE_PATH')) {
      const signingBlock = `
    signingConfigs {
        release {
            if (System.getenv("PROFLIX_KEYSTORE_PATH")) {
                storeFile file(System.getenv("PROFLIX_KEYSTORE_PATH"))
                storePassword System.getenv("PROFLIX_KEYSTORE_PASSWORD")
                keyAlias System.getenv("PROFLIX_KEY_ALIAS")
                keyPassword System.getenv("PROFLIX_KEY_PASSWORD")
            }
        }
    }
    buildTypes {`;
      gradle = gradle.replace(/\s*buildTypes\s*\{/, signingBlock);
      gradle = gradle.replace(
        /(release\s*\{[\s\S]*?minifyEnabled\s+false)/,
        `$1\n            if (System.getenv("PROFLIX_KEYSTORE_PATH")) {\n                signingConfig signingConfigs.release\n            }`
      );
      fs.writeFileSync(gradleFile, gradle, 'utf8');
      console.log('Updated android/app/build.gradle with CI release signing hook');
    }
  }
}

function applyIos() {
  const iosDir = path.join(ROOT, 'ios');
  if (!fs.existsSync(iosDir)) {
    throw new Error('ios/ directory not found. Run `npx cap add ios` first.');
  }

  // 1. Overwrite AppDelegate.swift with ProflixViewController (ad blocker + popup guard + dark UI)
  const appDelegateDest = path.join(iosDir, 'App', 'App', 'AppDelegate.swift');
  fs.copyFileSync(path.join(ROOT, 'native', 'ios', 'AppDelegate.swift'), appDelegateDest);
  console.log('Copied AppDelegate.swift with WKContentRuleList ad blocker');

  // 2. Replace AppIcon with 1024x1024 opaque PROFLIX icon (no alpha channel)
  const iconSrc = path.join(ROOT, 'assets', 'icon-ios-1024.png');
  const iconDest = path.join(
    iosDir,
    'App',
    'App',
    'Assets.xcassets',
    'AppIcon.appiconset',
    'AppIcon-512@2x.png'
  );
  if (fs.existsSync(iconSrc) && fs.existsSync(path.dirname(iconDest))) {
    fs.copyFileSync(iconSrc, iconDest);
    console.log('Replaced iOS AppIcon-512@2x.png');
  }

  // 3. Configure Info.plist for streaming video, dark status bar, and ATS flexibility for live IPTV/streams
  const plistFile = path.join(iosDir, 'App', 'App', 'Info.plist');
  if (fs.existsSync(plistFile)) {
    let plist = fs.readFileSync(plistFile, 'utf8');
    if (!plist.includes('UIStatusBarStyle')) {
      plist = plist.replace(
        '</dict>\n</plist>',
        `    <key>UIStatusBarStyle</key>\n    <string>UIStatusBarStyleLightContent</string>\n    <key>UIViewControllerBasedStatusBarAppearance</key>\n    <true/>\n    <key>NSAppTransportSecurity</key>\n    <dict>\n        <key>NSAllowsArbitraryLoads</key>\n        <true/>\n    </dict>\n</dict>\n</plist>`
      );
      fs.writeFileSync(plistFile, plist, 'utf8');
      console.log('Updated Info.plist');
    }
  }
}

if (target === 'android') {
  applyAndroid();
} else if (target === 'ios') {
  applyIos();
} else {
  console.error('Usage: node scripts/apply-native-config.js <android|ios>');
  process.exit(1);
}
