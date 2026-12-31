/**
 * Generates compact, high-efficacy ad & tracker blocklists for BOTH:
 *   1. Android WebView (www/adblock_domains.txt -> O(1) HashSet lookup in MainActivity.java)
 *   2. iOS WKWebView   (www/adblock-rules.json  -> Apple native WKContentRuleList)
 *
 * Uses Peter Lowe's Ad Server list + curated streaming-embed popunder, redirect,
 * tracker, and betting networks — while strictly allowlisting PROFLIX, Firebase,
 * Google Auth, TMDB, AniList, TVMaze, IMDb, and YouTube Music so playback never breaks.
 */
const fs = require('fs');
const path = require('path');

const ALLOWLIST_DOMAINS = [
  'proflixultra.vercel.app',
  'vercel.app',
  'proflixultra.firebaseapp.com',
  'firebaseapp.com',
  'firebaseio.com',
  'googleapis.com',
  'identitytoolkit.googleapis.com',
  'securetoken.googleapis.com',
  'firestore.googleapis.com',
  'accounts.google.com',
  'apis.google.com',
  'gstatic.com',
  'googleusercontent.com',
  'fonts.googleapis.com',
  'fonts.gstatic.com',
  'api.themoviedb.org',
  'image.tmdb.org',
  'themoviedb.org',
  'graphql.anilist.co',
  'anilist.co',
  's4.anilist.co',
  'youtube.com',
  'www.youtube.com',
  'm.youtube.com',
  'youtube-nocookie.com',
  'youtu.be',
  'googlevideo.com',
  'ytimg.com',
  'i.ytimg.com',
  'static.tvmaze.com',
  'api.tvmaze.com',
  'media-imdb.com',
  'v3.sg.media-imdb.com',
  'github.com',
  'githubusercontent.com',
  'upload.wikimedia.org',
];

const EXTRA_AD_DOMAINS = [
  // Common streaming-embed popunder / click-hijack / ad networks
  'popads.net',
  'popcash.net',
  'popunder.net',
  'propellerads.com',
  'monetag.com',
  'alwingulla.com',
  'otieu.com',
  'highrevenuegate.com',
  'effectivegatecpm.com',
  'profitablegatecpm.com',
  'adsterra.com',
  'highperformanceformat.com',
  'exoclick.com',
  'magsrv.com',
  'tsyndicate.com',
  'clickadu.com',
  'hilltopads.net',
  'ad-maven.com',
  'admaven.com',
  'onclickalgo.com',
  'acscdn.com',
  'a-ads.com',
  'juicyads.com',
  'trafficjunky.com',
  'histats.com',
  'doubleclick.net',
  'googlesyndication.com',
  'googleadservices.com',
  'adservice.google.com',
  'pagead2.googlesyndication.com',
  'google-analytics.com',
  'googletagmanager.com',
  'adnxs.com',
  'outbrain.com',
  'taboola.com',
  'zedo.com',
  'adcolony.com',
  'shorte.st',
  'ouo.io',
  'adfly.com',
  'adf.ly',
  'linkvertise.com',
  '1xbet.com',
  'melbet.com',
  'betwinner.com',
  'mostbet.com',
  'parimatch.com',
  'betway.com',
  'bet365.com',
  'realsrv.com',
  'exosrv.com',
  'yllix.com',
  'bidvertiser.com',
  'revenuehits.com',
  'infolinks.com',
  'media.net',
  'criteo.com',
  'criteo.net',
  'pubmatic.com',
  'rubiconproject.com',
  'openx.net',
  'casalemedia.com',
  'sharethrough.com',
  'moatads.com',
  'scorecardresearch.com',
  'quantserve.com',
  'hotjar.com',
  'clarity.ms',
  'pushwelcome.com',
  'pushub.net',
  'izooto.com',
  'onesignal.com',
  'notix.io',
  'zpush.net',
  'dolohen.com',
  'groleegni.net',
  'ptauxof.com',
  'whoursie.com',
  'onmarshtompor.com',
  'tzegilo.com',
  'al5sm.com',
  'voe-unblock.com',
  'aagol.com',
  // Caught live from VidZee, VidNest, CinemaOS & AutoEmbed
  'umommy.cyou',
  'cupfulsrubasse.com',
  'stonieddaroga.com',
  'vinnyvower.cfd',
  'afgodscarpe.com',
  'potencetoph.cfd',
  'ixoraarsheen.rest',
  'nsoutnameeeler.cfd',
  'arabeskchteau.rest',
  'chiripaethenes.com',
  'dtscout.com',
  'dtscdn.com',
  'dtsedge.com',
  'mrktmtrcs.net',
  'rqtrk.eu',
  'z43w74g5e1riewlf.cfd',
];

const LIST_URLS = [
  'https://pgl.yoyo.org/adservers/serverlist.php?hostformat=plain&showintro=0&mimetype=plaintext',
];

function isAllowlisted(domain) {
  return ALLOWLIST_DOMAINS.some((allow) => domain === allow || domain.endsWith('.' + allow));
}

function isValidDomain(str) {
  if (!str || str.length < 4 || str.length > 253) return false;
  if (!/^[a-z0-9.-]+$/.test(str)) return false;
  if (!str.includes('.')) return false;
  if (str.startsWith('.') || str.endsWith('.') || str.includes('..')) return false;
  return true;
}

function escapeRegex(s) {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

async function fetchText(url) {
  const res = await fetch(url, { headers: { 'User-Agent': 'PROFLIX-Blocklist-Builder/1.0' } });
  if (!res.ok) throw new Error(`HTTP ${res.status} fetching ${url}`);
  return res.text();
}

(async () => {
  const domainSet = new Set();

  for (const d of EXTRA_AD_DOMAINS) {
    const clean = d.trim().toLowerCase();
    if (isValidDomain(clean) && !isAllowlisted(clean)) domainSet.add(clean);
  }

  for (const url of LIST_URLS) {
    try {
      const text = await fetchText(url);
      let count = 0;
      for (const rawLine of text.split(/\r?\n/)) {
        const line = rawLine.trim().toLowerCase();
        if (!line || line.startsWith('#')) continue;
        // Support plain domain list or hosts format ("0.0.0.0 domain.com")
        const parts = line.split(/\s+/);
        const domain = parts.length >= 2 && /^(0\.0\.0\.0|127\.0\.0\.1)$/.test(parts[0]) ? parts[1] : parts[0];
        if (isValidDomain(domain) && !isAllowlisted(domain)) {
          domainSet.add(domain);
          count++;
        }
      }
      console.log(`Loaded ${count} domains from ${url}`);
    } catch (err) {
      console.warn(`Warning: failed to fetch ${url}: ${err.message}`);
    }
  }

  // Sort deterministically & prune redundant subdomains if parent is already blocked
  const sortedAll = Array.from(domainSet).sort();
  const pruned = [];
  for (const d of sortedAll) {
    const labels = d.split('.');
    let covered = false;
    for (let i = 1; i < labels.length - 1; i++) {
      const parent = labels.slice(i).join('.');
      if (domainSet.has(parent)) {
        covered = true;
        break;
      }
    }
    if (!covered) pruned.push(d);
  }

  const wwwDir = path.join(__dirname, '..', 'www');
  fs.mkdirSync(wwwDir, { recursive: true });

  // 1. Android blocklist (plain text, 1 domain per line — inside www/ so Capacitor bundles it)
  const androidFile = path.join(wwwDir, 'adblock_domains.txt');
  fs.writeFileSync(androidFile, pruned.join('\n') + '\n', 'utf8');

  // 2. iOS WKContentRuleList JSON (simple per-domain rules — WebKit's strict compiler
  // handles up to 150,000 simple rules reliably and compiles them in milliseconds).
  const iosRules = pruned.map((domain) => ({
    trigger: {
      'url-filter': `^https?://+([^:/]+\\.)?${escapeRegex(domain)}[:/?#]`,
      'load-type': ['third-party'],
    },
    action: { type: 'block' },
  }));

  // Extra cosmetic rule to hide common sticky ad banners/popups inside embeds
  iosRules.push({
    trigger: { 'url-filter': '.*' },
    action: {
      type: 'css-display-none',
      selector:
        '[id*="google_ads"], [id*="ad-banner"], .adsbygoogle, .popunder, .ad-overlay, iframe[src*="doubleclick.net"], iframe[src*="googlesyndication.com"], iframe[src*="popads.net"], iframe[src*="highperformanceformat.com"]',
    },
  });

  // Safety allowlist rules (ignore previous blocking rules on core PROFLIX / Auth / Media hosts)
  for (const allow of ALLOWLIST_DOMAINS) {
    iosRules.push({
      trigger: {
        'url-filter': `^https?://+([^:/]+\\.)?${escapeRegex(allow)}[:/?#]`,
      },
      action: { type: 'ignore-previous-rules' },
    });
  }

  const iosFile = path.join(wwwDir, 'adblock-rules.json');
  fs.writeFileSync(iosFile, JSON.stringify(iosRules), 'utf8');

  console.log(`Generated ${pruned.length} unique blocked domains:`);
  console.log(`  Android: ${androidFile} (${(fs.statSync(androidFile).size / 1024).toFixed(1)} KB)`);
  console.log(`  iOS:     ${iosFile} (${(fs.statSync(iosFile).size / 1024).toFixed(1)} KB, ${iosRules.length} WKContentRuleList rules)`);
})();
