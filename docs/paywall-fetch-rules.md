# Site fetch rules (paywall bypass headers)

ReadYou fetches full article HTML in `RssHelper.parseFullContent` (OkHttp) and
extracts the body with Readability. Some sites only serve the complete article
to specific clients, so the fetch applies per-domain HTTP header rules matching
the equivalent flags from **Bypass Paywalls Clean** (BPC).

## Current snapshot

| | |
|---|---|
| Source | Bypass Paywalls Clean (Chrome extension) |
| Version | **4.5.1.7** |
| Upstream repo | https://gitflic.ru/project/magnolia1234/bypass-paywalls-chrome-clean |
| Distribution repo | https://gitflic.ru/project/magnolia1234/bpc_uploads |
| Distribution commit | `6ab4002106b4deafd0da851218021e91fd288695` |
| Generated | 2026-12-20 |
| Rules | 608 domains (64 header rules, 569 script-block rules) |
| License | MIT (`docs/third-party/Bypass-Paywalls-Clean-LICENSE.txt`) |

The same metadata is embedded in `source` inside
`app/src/main/assets/site_rules.json`. Check that block to see which BPC
version the rules came from.

## What is ported

Rules that change HTTP headers on the article-page request:

- `useragent: googlebot|bingbot|facebookbot` and `useragent_custom`
- `referer` and `referer_custom`
- `random_ip` (stored as a mode: `random`, `eu`, `private_lan`; generated per request)
- `headers_custom` (e.g. Haaretz app headers)
- `headers_filter` (stored as `urlPattern`; headers only applied when the URL matches)
- `block_regex` (stored as `blockRegex`): enforced in the WebView fallback, where
  subresource requests matching the pattern (e.g. nytimes.com `meter.js` and
  `svc/onsite-messaging/query`) are blocked with an empty 403 response
- `group` and `exception` entries are expanded per domain, so every generated
  rule applies to a concrete domain and its subdomains

Not ported (requires content scripts or different request handling):

- `allow_cookies` / `remove_cookies*`: the HTTP client does not send site cookies;
  the WebView keeps cookies so challenges like DataDome can complete
- Content-script DOM fixes, AMP redirects, archive fallbacks, general script list

Sites without a header rule (e.g. MIT Technology Review) still work when the
full article is present in the returned HTML and only a client-side paywall
overlay hides it.

## WebView fallback

Some sites cannot be fetched with plain HTTP at all: bot protection (e.g.
DataDome on nytimes.com) rejects non-browser clients regardless of headers, or
the article body is rendered by JavaScript. When the HTTP extraction fails or
returns less than `MIN_FULL_CONTENT_TEXT_LENGTH` characters, `RssHelper` loads
the article in an off-screen Android WebView with the matched site rule's
headers/user-agent, waits for the page (and JS challenges) to render, and
passes the rendered DOM to Readability.

- `RenderedPageFetcher` / `WebViewRenderedPageFetcher` implement the fallback;
  requests are serialized so only one hidden WebView runs at a time.
- The fallback has a 25 second timeout and is skipped for background prefetch
  (`ReaderWorker`); pages that need it are fetched on demand when opened.
- WebView cookies persist in the WebView cookie store, which lets challenges
  like DataDome set their cookie once and pass on subsequent loads.
- Script blocking uses `WebViewClient.shouldInterceptRequest`: requests matching
  the rule's `blockRegex` get an empty 403 response. This stops meter/paywall
  scripts (NYT's `meter.js` etc.) from gating the page.
- The first WebView fetch after upgrading from the previous build clears stale
  WebView cookies once, and the full-content cache directory is now
  `readability_v3` so cached paywalled snippets are discarded and refetched.

The extension's runtime `sites_updated.json` overlay is not applied; this
snapshot tracks the released extension version only. The extension uses a
mobile Googlebot user-agent when running in a mobile browser; the generated
rules use the desktop Googlebot user-agent.

## Matching behaviour

`SiteRuleRepository` loads the asset once and `SiteRuleIndex` matches the
request host against the most specific rule domain (`example.com` matches
`example.com` and `*.example.com`, not `notexample.com`). If a rule has a
`urlPattern`, it is applied only when the pattern matches the article URL.
`RssHelper.parseFullContent` applies the matched rule to its `Request.Builder`;
`UserAgentInterceptor` preserves that explicit `User-Agent` and only falls back
to the ReadYou default when no request-specific agent is set.

## Updating the rules

The BPC project releases fixes weekly. To refresh the snapshot:

```sh
git clone --depth 1 https://gitflic.ru/project/magnolia1234/bpc_uploads.git /tmp/bpc_uploads
unzip -o /tmp/bpc_uploads/bypass-paywalls-chrome-clean-master.zip -d /tmp/bpc_ext
node tools/generate_site_rules.mjs /tmp/bpc_ext/bypass-paywalls-chrome-clean-master \
  --archive-commit "$(git -C /tmp/bpc_uploads rev-parse HEAD)"
```

The script reads the version from the extension's `manifest.json`, rewrites
`app/src/main/assets/site_rules.json`, and stamps the archive commit and the
generation date. Then run the unit tests:

```sh
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew :app:testGithubStandardDebugUnitTest
```

Update the table above if the version changes. A scheduled GitHub Action that
opens a rules-update PR is planned but not wired up yet; until then the update
is manual and tracked by the version/commit in `site_rules.json`.

## Attribution

Rules are derived from Bypass Paywalls Clean by magnolia1234, licensed under
the MIT License (see `docs/third-party/Bypass-Paywalls-Clean-LICENSE.txt`).
This integration is intended for a personal fork; do not publish a store
release bundling these rules without checking the legal implications.
