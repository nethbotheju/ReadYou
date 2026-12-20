#!/usr/bin/env node
// Generates app/src/main/assets/site_rules.json from a Bypass Paywalls Clean
// extension checkout (bypass-paywalls-chrome-clean-master/).
//
// Usage:
//   node tools/generate_site_rules.mjs <extension-dir> \
//     [--out app/src/main/assets/site_rules.json] \
//     [--archive-commit <sha>] \
//     [--generated-at <YYYY-MM-DD>]

import fs from 'node:fs'
import path from 'node:path'
import vm from 'node:vm'
import { fileURLToPath } from 'node:url'

const UA_GOOGLEBOT =
  'Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)'
const UA_BINGBOT =
  'Mozilla/5.0 (compatible; bingbot/2.0; +http://www.bing.com/bingbot.htm)'
const UA_FACEBOOKBOT =
  'facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)'
const REFERERS = {
  google: 'https://www.google.com/',
  facebook: 'https://www.facebook.com/',
  twitter: 'https://t.co/',
}

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url))
const REPO_ROOT = path.resolve(SCRIPT_DIR, '..')
const DEFAULT_OUT = path.join(REPO_ROOT, 'app/src/main/assets/site_rules.json')

function fail(message) {
  console.error(`error: ${message}`)
  process.exit(1)
}

function parseArgs(argv) {
  const args = {
    extensionDir: null,
    out: DEFAULT_OUT,
    archiveCommit: '',
    generatedAt: new Date().toISOString().slice(0, 10),
  }
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i]
    if (arg === '--out') args.out = path.resolve(argv[++i])
    else if (arg === '--archive-commit') args.archiveCommit = argv[++i]
    else if (arg === '--generated-at') args.generatedAt = argv[++i]
    else if (arg.startsWith('--')) fail(`unknown option ${arg}`)
    else if (!args.extensionDir) args.extensionDir = path.resolve(arg)
    else fail(`unexpected argument ${arg}`)
  }
  if (!args.extensionDir) {
    fail('missing <extension-dir> (extracted bypass-paywalls-chrome-clean-master)')
  }
  if (!/^\d{4}-\d{2}-\d{2}$/.test(args.generatedAt)) {
    fail('--generated-at must be YYYY-MM-DD')
  }
  return args
}

function loadDefaultSites(sitesSource) {
  const end = sitesSource.indexOf('\nvar ext_api')
  if (end === -1) fail('could not find end of defaultSites in sites.js')
  const context = {}
  vm.createContext(context)
  vm.runInContext(sitesSource.slice(0, end), context)
  if (!context.defaultSites) fail('sites.js did not define defaultSites')
  const sites = context.defaultSites
  for (const site in sites) {
    const rule = sites[site]
    if (!Object.prototype.hasOwnProperty.call(rule, 'group_rule')) continue
    const groupRule = sites[rule.group_rule]
    if (!groupRule) {
      console.warn(`missing group_rule "${rule.group_rule}" for ${site}`)
      continue
    }
    for (const key in groupRule) {
      if (key !== 'group_rule_domains') rule[key] = groupRule[key]
    }
  }
  return sites
}

function regexSource(value, domain) {
  if (value && typeof value === 'object' && typeof value.source === 'string') {
    return value.source
  }
  if (typeof value === 'string') {
    return value.replace(/\{domain\}/g, domain.replace(/\./g, '\\.'))
  }
  return null
}

function headerRuleFor(rule, domain) {
  const out = {}

  const urlPattern = regexSource(rule.headers_filter, domain)
  if (urlPattern) out.urlPattern = urlPattern

  const blockRegex = regexSource(rule.block_regex, domain)
  if (blockRegex) out.blockRegex = blockRegex

  if (rule.useragent === 'googlebot') {
    out.userAgent = UA_GOOGLEBOT
    out.referer = REFERERS.google
    out.xForwardedFor = '66.249.66.1'
  } else if (rule.useragent === 'bingbot') {
    out.userAgent = UA_BINGBOT
  } else if (rule.useragent === 'facebookbot') {
    out.userAgent = UA_FACEBOOKBOT
  } else if (rule.useragent_custom || rule.headers_custom) {
    if (rule.useragent_custom) out.userAgent = rule.useragent_custom
    if (rule.headers_custom) out.headers = { ...rule.headers_custom }
  } else if (rule.referer || rule.referer_custom) {
    if (rule.referer && REFERERS[rule.referer]) out.referer = REFERERS[rule.referer]
    if (rule.referer_custom) out.referer = rule.referer_custom
  }

  if (rule.random_ip) {
    if (rule.random_ip === 'eu' || rule.random_ip === 'private_lan') {
      out.xForwardedForMode = rule.random_ip
    } else {
      out.xForwardedForMode = 'random'
    }
  }

  return out
}

function buildRules(defaultSites) {
  const rules = {}
  const conflicts = []

  for (const [siteName, siteRule] of Object.entries(defaultSites)) {
    const domains = siteRule.group
      ? Array.isArray(siteRule.group)
        ? siteRule.group
        : String(siteRule.group).split(',')
      : [siteRule.domain]

    for (const rawDomain of domains) {
      const domain = String(rawDomain ?? '').trim().toLowerCase()
      if (!domain || domain.startsWith('#')) continue
      if (!/^[a-z0-9][a-z0-9.-]*\.[a-z]{2,}$/.test(domain)) {
        console.warn(`skipping invalid domain "${domain}" (${siteName})`)
        continue
      }

      const exception = (siteRule.exception ?? []).find(
        (candidate) =>
          domain === candidate.domain ||
          (Array.isArray(candidate.domain) && candidate.domain.includes(domain)),
      )
      const effectiveRule = exception ?? siteRule
      const headerRule = headerRuleFor(effectiveRule, domain)
      if (Object.keys(headerRule).length === 0) continue

      if (rules[domain]) conflicts.push(domain)
      rules[domain] = headerRule
    }
  }

  return { rules, conflicts }
}

function main() {
  const args = parseArgs(process.argv.slice(2))
  const manifestPath = path.join(args.extensionDir, 'manifest.json')
  const sitesPath = path.join(args.extensionDir, 'sites.js')
  if (!fs.existsSync(manifestPath) || !fs.existsSync(sitesPath)) {
    fail(`not an extracted Bypass Paywalls Clean extension: ${args.extensionDir}`)
  }

  const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'))
  const defaultSites = loadDefaultSites(fs.readFileSync(sitesPath, 'utf8'))
  const { rules, conflicts } = buildRules(defaultSites)
  if (conflicts.length) {
    console.warn(`duplicate rules for domains: ${conflicts.join(', ')}`)
  }

  const sortedRules = Object.fromEntries(
    Object.keys(rules)
      .sort()
      .map((domain) => [domain, rules[domain]]),
  )

  const output = {
    source: {
      name: 'Bypass Paywalls Clean',
      version: manifest.version ?? 'unknown',
      license: 'MIT',
      repository:
        'https://gitflic.ru/project/magnolia1234/bypass-paywalls-chrome-clean',
      archiveRepository:
        'https://gitflic.ru/project/magnolia1234/bpc_uploads',
      archiveCommit: args.archiveCommit,
      generatedAt: args.generatedAt,
    },
    rules: sortedRules,
  }

  fs.mkdirSync(path.dirname(args.out), { recursive: true })
  fs.writeFileSync(args.out, `${JSON.stringify(output, null, 2)}\n`)
  console.log(
    `wrote ${Object.keys(sortedRules).length} rules (BPC ${output.source.version}) to ${path.relative(process.cwd(), args.out)}`,
  )
}

main()
