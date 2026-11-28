// Screenshot + screen-recording tool for the README and demos. Not part of the product.
//
//   E2E_EMAIL=... E2E_PASSWORD=... node capture.mjs --base http://localhost:3000 --out ../docs/media/local
//
// Logs in, adds a handful of real domains, waits for their statuses, then writes into --out:
//   01-login.png, 02-dashboard.png, 03-rejected-input.png, demo.webm (and demo.gif when ffmpeg is installed).
// Exits 0 when login works, the dashboard shows at least 3 domains and the app visibly refuses a bad hostname.
// Live sites may change status over time; that is logged, never a failure. The password is never printed.
// It only ever deletes domains IT added: a demo hostname that already exists in the account is left alone (and reused).
import { chromium } from 'playwright'
import { spawnSync } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'

const DEMO_DOMAINS = ['github.com', 'spring.io', 'apple.com', 'expired.badssl.com', 'httpforever.com']
const REFUSED_HOSTNAME = 'localhost'
const MAX_GIF_BYTES = 8 * 1024 * 1024

function arg(name, fallback) {
  const i = process.argv.indexOf(`--${name}`)
  return i > -1 && process.argv[i + 1] ? process.argv[i + 1] : fallback
}

const base = arg('base', 'http://localhost:3000').replace(/\/$/, '')
const out = path.resolve(arg('out', 'docs/media/capture'))
const email = process.env.E2E_EMAIL
const password = process.env.E2E_PASSWORD
if (!email || !password) {
  console.error('Set E2E_EMAIL and E2E_PASSWORD')
  process.exit(2)
}

const started = Date.now()
const lap = (what) => console.log(`[${Math.round((Date.now() - started) / 1000)}s] ${what}`)
const escapeRegExp = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
fs.mkdirSync(out, { recursive: true })
const videoDir = fs.mkdtempSync(path.join(out, '.video-'))

const browser = await chromium.launch({
  headless: true,
  executablePath: process.env.E2E_CHROMIUM_PATH || undefined, // optional: reuse an installed Chromium
})
const context = await browser.newContext({
  viewport: { width: 1280, height: 800 },
  recordVideo: { dir: videoDir, size: { width: 1280, height: 800 } },
})
const page = await context.newPage()
page.setDefaultTimeout(20_000)
let failure = null
const added = [] // hostnames this run added; only these are removed again

try {
  await page.goto(`${base}/login`)
  await page.getByRole('heading', { name: 'Sign in' }).waitFor()
  await page.screenshot({ path: path.join(out, '01-login.png') })

  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Password').fill(password)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await page.getByRole('heading', { name: 'Domains' }).waitFor()
  lap('logged in')

  for (const host of DEMO_DOMAINS) {
    const row = page.getByRole('row', { name: new RegExp(escapeRegExp(host)) })
    if (await row.count()) {
      console.log(`reusing existing ${host} (will not be deleted)`)
      continue
    }
    await page.getByLabel('Hostname').fill(host)
    await page.getByRole('button', { name: 'Add domain' }).click()
    await row.waitFor()
    added.push(host)
    lap(`added ${host}`)
  }

  // The first check of each domain runs asynchronously; wait until none says "Checking…".
  try {
    await page.waitForFunction(() => !document.body.innerText.includes('Checking…'), null, { timeout: 90_000 })
  } catch {
    console.warn('Some domains were still "Checking…" after 90 s; capturing anyway')
  }
  await page.waitForTimeout(800)
  lap('statuses settled')
  await page.screenshot({ path: path.join(out, '02-dashboard.png'), fullPage: true })

  const rows = await page.getByRole('row').allInnerTexts()
  const domainRows = rows.filter((r) => DEMO_DOMAINS.some((d) => r.includes(d)))
  for (const r of domainRows) console.log('row:', r.replace(/\s+/g, ' ').slice(0, 140))
  if (domainRows.length < 3) throw new Error(`expected at least 3 domain rows, found ${domainRows.length}`)

  await page.getByLabel('Hostname').fill(REFUSED_HOSTNAME)
  await page.getByRole('button', { name: 'Add domain' }).click()
  const alert = page.getByRole('alert')
  await alert.waitFor()
  console.log('refusal shown:', (await alert.innerText()).slice(0, 100))
  await page.screenshot({ path: path.join(out, '03-rejected-input.png') })

} catch (e) {
  failure = e
  await page.screenshot({ path: path.join(out, 'failure.png') }).catch(() => {})
} finally {
  // Always remove what this run added, even after a failure, so nothing is left behind in the account.
  for (const host of added) {
    try {
      const del = page.getByRole('button', { name: `Delete ${host}` })
      if (await del.count()) await del.click()
    } catch {
      console.warn(`could not delete ${host}; remove it by hand`)
    }
  }
  await page.waitForTimeout(600).catch(() => {})
  const video = page.video()
  await context.close() // flushes the recording
  if (video) {
    const target = path.join(out, 'demo.webm')
    fs.copyFileSync(await video.path(), target)
    if (spawnSync('ffmpeg', ['-version']).status === 0) {
      const gif = path.join(out, 'demo.gif')
      spawnSync('ffmpeg', ['-y', '-i', target, '-vf', 'fps=6,scale=800:-1:flags=lanczos', gif], { stdio: 'ignore' })
      if (fs.existsSync(gif) && fs.statSync(gif).size > MAX_GIF_BYTES) fs.rmSync(gif)
    }
  }
  fs.rmSync(videoDir, { recursive: true, force: true })
  await browser.close()
}

if (failure) {
  console.error('capture failed:', failure.message)
  process.exit(1)
}
console.log('captured into', out)
