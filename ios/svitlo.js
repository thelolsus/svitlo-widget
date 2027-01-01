// Variables used by Scriptable.
// These must be at the very top of the file. Do not edit.
// icon-color: deep-green; icon-glyph: bolt;

// ⚡ Світло — віджет відключень для iPhone (Scriptable)
// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
// Запусти скрипт у Scriptable, щоб налаштувати адресу/канал. Потім додай віджет Scriptable на екран і вибери цей скрипт.
// Кілька адрес: у налаштуваннях віджета (Parameter) впиши назву адреси, напр. «Батьки».

const VERSION = 23
const UPDATE_REPO = "__UPDATE_REPO__" // підставляється при релізі
const UPDATE_BASE = UPDATE_REPO.includes("/") && !UPDATE_REPO.startsWith("__")
  ? `https://github.com/${UPDATE_REPO}/releases/latest/download` : null

// ---------------------------------------------------------------- регіони

const REGIONS = [
  { key: "kyiv", title: "Київ", yasno: 25, dso: 902, dtek: "kyiv", loe: false, lookup: "https://www.dtek-kem.com.ua/ua/shutdowns" },
  { key: "dnipro", title: "Дніпро та область", yasno: 3, dso: 301, dtek: "dnipro", loe: false, lookup: "https://www.dtek-dnem.com.ua/ua/shutdowns" },
  { key: "kyiv-region", title: "Київська область", yasno: null, dtek: "kyiv-region", loe: false, lookup: "https://www.dtek-krem.com.ua/ua/shutdowns" },
  { key: "odesa", title: "Одеса та область", yasno: null, dtek: "odesa", loe: false, lookup: "https://www.dtek-oem.com.ua/ua/shutdowns" },
  { key: "lviv", title: "Львівська область", yasno: null, dtek: null, loe: true, lookup: "https://poweron.loe.lviv.ua/" },
  { key: "chernihiv", title: "Чернігівська область", yasno: null, dtek: "chernihiv", label: "обленерго", loe: false, lookup: "https://chernihivoblenergo.com.ua/blackouts" },
  { key: "other", title: "Інша область", yasno: null, dtek: null, loe: false, lookup: null },
]
const regionByKey = k => REGIONS.find(r => r.key === k) || null
// чий графік у файлі outage-data-ua: там є не лише ДТЕК
const dtekLabel = reg => (reg && reg.label) || "ДТЕК"

// «Київ та Київська область: екстрені…», «у Києві та на Київщині» — новина для всіх: чий це будинок, не каже
const KC = "(?:м(?:\\.|істо|іст[аі])\\s*)?Ки(?:їв|єв[аіу]|євом)(?!\\p{L})", KR = "(?:Київськ\\p{L}+\\s+обл\\p{L}*\\.?|Київщин\\p{L}*)"
const KA = "\\s*(?:,|/|\\+|&|та|і|й)\\s*(?:(?:на|в|у)\\s+)?"
const BOTH = new RegExp(`${KC}${KA}${KR}|${KR}${KA}${KC}`, "gu")
/** Область, прямо названа в підписі СвітлоБота: «м. Київ, бул. Бикова, 4 · черга 1.1», «ДТЕК повідомляє · Київ». */
function regionOfAddress(text) {
  const m = [...text.replace(BOTH, " ").matchAll(/(?:(м\. Київ|Київська обл)[^\n·]{0,120}·\s*черга)|(?:повідомляє\s*·\s*(Київ(?!\p{L})|Київськ))/gu)].pop()
  return m ? ((m[1] || m[2]).includes("Київськ") ? "kyiv-region" : "kyiv") : null
}
/** Черги від 7 до 60 є лише в Києві: в областях їх 6, у ЦЕК Дніпра — від 1001. */
const regionOfGroup = g => { const n = parseInt(g); return n >= 7 && n <= 99 ? "kyiv" : null }

function guessRegion(posts) {
  const own = regionOfAddress(posts)
  if (own) return own
  const text = posts.replace(BOTH, " ")
  if (text.includes("Чернігівобленерго")) return "chernihiv" // «Графік відключень світла від Чернігівобленерго на сьогодні»
  if (/Київська\s+обл/.test(text)) return "kyiv-region"
  if (text.includes("м. Київ")) return "kyiv"
  // канали-групи без адреси в постах: «…у Бучанському районі», «на Київщині»
  if (/Київщин|(Бучанськ|Броварськ|Бориспільськ|Обухівськ|Фастівськ|Вишгородськ|Білоцерківськ)\S*\s+район/.test(text)) return "kyiv-region"
  if (text.includes("Дніпр")) return "dnipro"
  if (text.includes("Одес")) return "odesa"
  if (text.includes("Львів")) return "lviv"
  return null
}

// ---------------------------------------------------------------- сховище

const fm = FileManager.local()
const dir = fm.joinPath(fm.documentsDirectory(), "svitlo")
if (!fm.fileExists(dir)) fm.createDirectory(dir, true)
const cfgPath = fm.joinPath(dir, "config.json")
const cachePath = id => fm.joinPath(dir, id === 0 ? "cache.json" : `cache-${id}.json`)

function readJson(p, def) {
  try { return fm.fileExists(p) ? JSON.parse(fm.readString(p)) : def } catch (e) { return def }
}
const writeJson = (p, v) => fm.writeString(p, JSON.stringify(v))

const PROFILE_DEFAULTS = { regionKey: "", region: 25, dso: 902, group: "", address: "", channel: "", channelTitle: "" }

/** Налаштування застосунку + список адрес. Версія 1 мала одну адресу прямо в корені — переносимо її в «Дім». */
function loadApp() {
  const raw = readJson(cfgPath, {})
  let app
  if (raw.profiles) app = raw
  else {
    const p0 = Object.assign({ id: 0, name: "Дім" }, PROFILE_DEFAULTS)
    for (const k of Object.keys(PROFILE_DEFAULTS)) if (raw[k] != null) p0[k] = raw[k]
    app = { profiles: [p0], current: 0, notify: { power: raw.notify !== false } }
  }
  app.notify = Object.assign({ power: true, remind: true, remindMin: 30, sched: true, emerg: true }, app.notify || {})
  app.look = Object.assign({ light: false, timer: false }, app.look || {})
  app.profiles = app.profiles.map(p => Object.assign({}, PROFILE_DEFAULTS, p))
  if (!app.profiles.length) app.profiles = [Object.assign({ id: 0, name: "Дім" }, PROFILE_DEFAULTS)]
  return app
}
const app = loadApp()
const saveApp = () => writeJson(cfgPath, app)

/** Активна адреса (для віджета — з параметра віджета). */
let cfg = app.profiles.find(p => p.id === app.current) || app.profiles[0]
const saveCfg = () => saveApp()

function profileFromParam(param) {
  if (!param) return null
  const q = String(param).trim().toLowerCase()
  return app.profiles.find(p => p.name.toLowerCase() === q) || app.profiles.find(p => p.name.toLowerCase().startsWith(q)) || null
}

// ---------------------------------------------------------------- утиліти часу

const pad2 = n => String(n).padStart(2, "0")
// «Екстрені» без проміжків — це про сьогодні: графік на завтра просто ще не опубліковано
function tomorrowOf(snap, now) {
  const d = snap.tomorrow
  return d && d.date === ymd(addDays(now, 1)) && (d.ranges.length || d.status !== "EmergencyShutdowns") ? d : null
}
const ymd = d => `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`
const addDays = (d, n) => { const x = new Date(d); x.setDate(x.getDate() + n); return x }
const hhmm = min => { const m = min > 0 && min % 1440 === 0 ? 1440 : min % 1440; return `${pad2(Math.floor(m / 60))}:${pad2(m % 60)}` }
const fmtTime = (d, now) => ymd(d) === ymd(now)
  ? `${pad2(d.getHours())}:${pad2(d.getMinutes())}`
  : `${pad2(d.getDate())}.${pad2(d.getMonth() + 1)} ${pad2(d.getHours())}:${pad2(d.getMinutes())}`

function dur(mins) {
  mins = Math.max(0, Math.floor(mins))
  const d = Math.floor(mins / 1440), h = Math.floor((mins % 1440) / 60), m = mins % 60
  if (d > 0) return `${d} д ${h} год`
  if (h > 0 && m > 0) return `${h} год ${m} хв`
  if (h > 0) return `${h} год`
  return `${m} хв`
}
const timerText = m => m >= 60 ? `${Math.floor(m / 60)}:${pad2(m % 60)}` : `${m} хв`

// ---------------------------------------------------------------- мережа

// t.me деякі домашні мережі блокують через DNS — тоді беремо ті самі сторінки з telegram.me
const TG = "https://t.me/"
let tgMirror = false
async function get(url, json) {
  if (!url.startsWith(TG)) return await fetchUrl(url, json, 20)
  const mirror = "https://telegram.me/" + url.slice(TG.length)
  if (tgMirror) return await fetchUrl(mirror, json, 20)
  try {
    return await fetchUrl(url, json, config.runsInWidget ? 10 : 15)
  } catch (e) {
    let body
    try { body = await fetchUrl(mirror, json, 15) } catch (e2) { throw e } // причина звичайного шляху найзрозуміліша
    tgMirror = true
    return body
  }
}
async function fetchUrl(url, json, timeout) {
  const r = new Request(url)
  r.headers = { "User-Agent": "Mozilla/5.0 (iPhone) SvitloWidget/ios-" + VERSION, "Accept-Language": "uk" }
  r.timeoutInterval = timeout
  return json ? await r.loadJSON() : await r.loadString()
}

// ---------------------------------------------------------------- Telegram (t.me/s/канал)

function htmlToText(s) {
  let t = s.replace(/<br\s*\/?>/gi, "\n").replace(/<\/p>/gi, "</p>\n").replace(/<[^>]+>/g, "")
  t = t.replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(+n))
    .replace(/&#x([0-9a-f]+);/gi, (_, n) => String.fromCodePoint(parseInt(n, 16)))
    .replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&nbsp;/g, " ")
    .replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&amp;/g, "&")
  return t.split("\n").map(l => l.trim()).join("\n").trim()
}

function parseTelegram(html) {
  const out = []
  for (const part of html.split("tgme_widget_message_wrap").slice(1)) {
    // «канал закріпив «…»» — застаріла копія тексту на момент закріплення, не окремий пост
    if (part.includes("service_message")) continue
    const t = /class="tgme_widget_message_text[^"]*"[^>]*>([\s\S]*?)<\/div>/.exec(part)
    const times = [...part.matchAll(/<time datetime="([^"]+)"/g)]
    if (!t || !times.length) continue
    const time = new Date(times[times.length - 1][1])
    if (isNaN(time)) continue
    const id = /data-post="[^"/]+\/(\d+)"/.exec(part)
    out.push({ time, text: htmlToText(t[1]), id: id ? +id[1] : 0 })
  }
  return out.sort((a, b) => a.time - b.time)
}

const channelTitle = html => { const m = /<meta property="og:title" content="([^"]*)"/.exec(html); return m ? htmlToText(m[1]) : "" }

function eventOf(m) {
  const r = /(\d{1,2}):(\d{2})\s+Світло\s+(з.явилося|зникло)/.exec(m.text)
  if (!r) return null
  const at = new Date(m.time)
  at.setHours(+r[1], +r[2], 0, 0)
  if (at - m.time > 2 * 60000) at.setDate(at.getDate() - 1)
  const n1 = /Наступне планове:\s*(\d{1,2}:\d{2})\s*[-–]\s*(\d{1,2}:\d{2})/.exec(m.text)
  const n2 = /Очікуємо за розкладом о\s*(\d{1,2}:\d{2})/.exec(m.text)
  return {
    on: r[3] !== "зникло", at,
    next: n1 ? `Наступне планове: ${n1[1]}–${n1[2]}` : n2 ? `Очікуємо за розкладом о ${n2[1]}` : null,
  }
}

// За часом самої події, а не поста: адмін може ще раз переслати старий пост.
// «Зникло» і «з'явилося» в одну хвилину — вірний пізніший пост.
function lastPowerEvent(msgs) {
  let best = null
  for (const m of msgs) { const e = eventOf(m); if (e && (!best || e.at >= best.at)) best = e }
  return best
}

// Подія мала б бути на сторінці каналу (є старіші за неї пости), але її там немає: пост видалили.
// 5 хв запасу — бот пише із запізненням.
function absent(e, msgs) {
  if (!msgs.length) return false
  const oldest = Math.min(...msgs.map(m => m.time.getTime()))
  return e.at.getTime() > oldest + 5 * 60000 &&
    !msgs.some(m => { const x = eventOf(m); return x && x.on === e.on && x.at.getTime() === e.at.getTime() })
}

const evKey = (ch, e) => `${ch}|${e.on ? 1 : 0}|${e.at.getTime()}`

/**
 * Остання подія «є/немає світла». Знаємо її зі сторінки, історії та минулого знімка, але правда — те, що зараз є в каналі:
 *  • подія мала б бути на сторінці, а її немає понад 10 хв — забуваємо її (t.me/s інколи віддає стару сторінку);
 *  • подія старша за сторінку — один раз гортаємо назад (older) і звіряємо. older = null у віджеті: там мало часу.
 * st: { events, lastEvt, evOk, evMiss, evScan, rebuild } — змінюється на місці.
 */
async function lastEvent(ch, msgs, prev, st, now, older) {
  let shown = prev.powerOn != null && prev.since ? { on: prev.powerOn, at: new Date(prev.since), next: prev.tgNext || null } : null
  const known = () => {
    const h = st.events.length ? st.events.reduce((a, b) => (b[0] > a[0] ? b : a)) : null
    const list = [shown, h && { on: !!h[1], at: new Date(h[0]), next: null },
      st.lastEvt && st.lastEvt.ch === ch ? { on: st.lastEvt.on, at: new Date(st.lastEvt.at), next: null } : null].filter(Boolean)
    return list.length ? list.reduce((a, b) => (b.at > a.at ? b : a)) : null
  }
  if (!msgs.length) return known()
  const page = lastPowerEvent(msgs)
  let k = known(), sure = false
  while (k && (!page || k.at > page.at) && absent(k, msgs)) {
    const key = evKey(ch, k)
    if (!sure) {
      if (!st.evMiss || st.evMiss.key !== key) { st.evMiss = { key, at: now.getTime() }; return k }
      if (now - st.evMiss.at < 10 * 60000) return k
      sure = true // новішої події точно немає — старіші з тих, що зникли, вже не чекаємо
    }
    const t = k.at.getTime()
    if (shown && shown.at.getTime() === t) shown = null
    if (st.lastEvt && new Date(st.lastEvt.at).getTime() === t) st.lastEvt = null
    st.events = st.events.filter(e => Math.floor(e[0] / 60000) !== Math.floor(t / 60000))
    st.evScan = null // те, що знали, виявилось хибним — канал треба перечитати
    k = known()
  }
  if (page && (!k || k.at <= page.at)) { st.evMiss = null; return page } // подія в каналі є — чекати більше нічого
  if (k && st.evOk === evKey(ch, k)) return k
  if ((!k && st.evScan === ch) || !older) return k
  // у каналах-групах багато інших постів: гортаємо назад до 20 сторінок / 30 днів
  const limit = addDays(now, -30)
  let oldest = msgs, found = null
  for (let i = 0; i < 20 && !found; i++) {
    const ids = oldest.map(m => m.id).filter(x => x > 0)
    if (!ids.length) break
    let pg
    try { pg = await older(Math.min(...ids)) } catch (e) { return k } // мережа підвела — звіримо наступного разу
    if (!pg.length) break
    found = lastPowerEvent(pg)
    if (pg[0].time < limit) break
    oldest = pg
  }
  st.evScan = ch
  const real = [page, found].filter(Boolean).reduce((a, b) => (!a || b.at > a.at ? b : a), null) || k
  if (!real) return null
  if (k && k.at > real.at) { st.events = []; st.rebuild = true } // в історії чуже — зібрати її з каналу заново
  st.events = mergeEvents(st.events, [[real.at.getTime(), real.on ? 1 : 0]], now.getTime())
  st.evOk = evKey(ch, real)
  return k && evKey(ch, k) === st.evOk ? k : real
}

const powerEvents = msgs => msgs.map(eventOf).filter(Boolean).map(e => [e.at.getTime(), e.on ? 1 : 0])

const MONTHS = ["січня", "лютого", "березня", "квітня", "травня", "червня", "липня", "серпня", "вересня", "жовтня", "листопада", "грудня"]
const SCHED_HEAD = /Графік відключень|Змінився графік|Коригування змін графіка|🔖\s*на (сьогодні|завтра)/g
// «✅ Відключень не прогнозується», «🔌Відключення світла не заплановано» — графік є, і він порожній
const NO_OUTAGES = /відключ\S*\s+(?:світла\s+)?(?:не\s+(?:запланован|прогноз|передбач|очіку|планує|буде)|немає)|без\s+відключень/i
// «група 5.1», «черги 1.1, 1.2», «1.1 група»; (?!\d) — щоб дату 27.12 не прийняти за групу 27.1
const GROUP_IN = /(?:груп\S*|черг\S*)\s*:?\s*\d{1,2}\.\d(?!\d)(?:\s*(?:,|\/|та|і|й)\s*\d{1,2}\.\d(?!\d))*|\d{1,2}\.\d\s+(?:група|черга)/gi
// У графіку названо лише чужі черги. «5» підходить до «5.1»: підчергу могли не вказати
function foreignGroup(sec, group) {
  if (!group) return false
  const named = (sec.match(GROUP_IN) || []).flatMap(x => x.match(/\d{1,2}\.\d(?!\d)/g) || [])
  return named.length > 0 && !named.some(n => n === group || n.startsWith(group + "."))
}
const rangesIn = t => [...t.matchAll(/(\d{1,2}):(\d{2})\s*[-–—]\s*(\d{1,2}):(\d{2})/g)]
  .map(x => ({ s: +x[1] * 60 + +x[2], e: +x[3] * 60 + +x[4], p: false }))
  .filter(r => r.e > r.s && r.e <= 1440)

function dateIn(text, base) {
  let d, mo
  const a = new RegExp(`\\b(\\d{1,2})\\s+(${MONTHS.join("|")})`, "i").exec(text)
  const b = /\b(\d{2})\.(\d{2})(?:\.(\d{2,4}))?\b/.exec(text)
  if (a) { d = +a[1]; mo = MONTHS.indexOf(a[2].toLowerCase()) } else if (b) { d = +b[1]; mo = +b[2] - 1 } else return null
  let p = new Date(base.getFullYear(), mo, d)
  if (p < addDays(base, -180)) p = new Date(base.getFullYear() + 1, mo, d)
  if (p > addDays(base, 180)) p = new Date(base.getFullYear() - 1, mo, d)
  return p
}

// Графіки з постів каналу по днях (новіший пост перемагає): «Графік відключень, 1.1 група»,
// «Графік відключень на середу, 2 грудня» (кілька днів в одному пості), «Змінився графік … Стало: …», «🔖 на сьогодні: 🪫/🔋».
// group — черга адреси: у деяких каналах є графіки кількох черг, чужі пропускаємо.
function tgSchedules(msgs, group) {
  const out = {}
  for (const m of msgs) {
    const heads = [...m.text.matchAll(SCHED_HEAD)]
    heads.forEach((h, i) => {
      const sec = m.text.slice(h.index, i + 1 < heads.length ? heads[i + 1].index : m.text.length)
      if (foreignGroup(sec, group)) return
      const head = sec.split("\n")[0]
      const date = head.includes("на завтра") ? addDays(m.time, 1) : (dateIn(head, m.time) || m.time)
      let rs
      if (/^(Змінився|Коригування)/.test(h[0])) {
        const st = sec.split("\n").find(l => l.trim().startsWith("Стало:"))
        if (!st) return
        rs = rangesIn(st)
      } else rs = rangesIn(sec.split("\n").filter(l => !/🔋|Додали|Скасували|Далі/.test(l)).join("\n"))
      out[ymd(date)] = { date: ymd(date), ranges: mergeRanges(rs), status: !rs.length && NO_OUTAGES.test(sec.slice(h[0].length)) ? "ScheduleApplies" : null, source: "tg" }
    })
  }
  return out
}

// «Пульс» бота з напругою («у нормі: 227.5 V», «Звіт за добу … Напруга … V») — бот живий і світло є
// Напруга з каналу (не в усіх каналах). Норма 230 V ±10% = 207…253. Бот пише лише при зміні — остання і є поточна.
// «Станом на 00:03 у нормі: 229.1 V», «Напруга піднялась 215 → 225 V о 23:13», «Низька напруга 207 V, з 01:19»
const voltState = v => (v < 207 ? "low" : v > 253 ? "high" : "ok")
function lastVoltage(msgs) {
  for (let i = msgs.length - 1; i >= 0; i--) {
    const m = msgs[i], t = m.text
    if (t.includes("Звіт за добу")) continue
    if (LIVE_RE.test(t)) continue // закріплений «Стан мережі» — див. liveStatus
    if (!/напруг|нормі/i.test(t)) continue
    const a = /(\d{2,3}(?:[.,]\d+)?)\s*→\s*(\d{2,3}(?:[.,]\d+)?)\s*V\b/.exec(t)
    const o = /(\d{2,3}(?:[.,]\d+)?)\s*V\b/.exec(t)
    const raw = a ? a[2] : o ? o[1] : null
    const v = raw ? parseFloat(raw.replace(",", ".")) : NaN
    if (!(v >= 100)) continue
    let at = new Date(m.time)
    const tm = /(?:Станом на|(?:^|[^\p{L}])[оз])\s+(\d{1,2}):(\d{2})/u.exec(t)
    if (tm && +tm[1] <= 23 && +tm[2] <= 59) {
      at.setHours(+tm[1], +tm[2], 0, 0)
      if (at - m.time > 2 * 60000) at = addDays(at, -1)
    }
    return { v, at: at.toISOString(), u: /не підтверджен/i.test(t) }
  }
  return null
}
// Закріплений пост, який бот переписує: «⚡ Стан мережі (оновлено о 15:06): 🟢 Світло є / Напруга: 225 V».
// Дата поста стара, свіжий лише час «оновлено о» — відлічуємо його від «зараз», а не від дати поста.
const LIVE_RE = /Стан мережі\s*\(оновлено о\s+(\d{1,2}):(\d{2})\)/
function liveStatus(msgs, now) {
  const ms = msgs.filter(m => LIVE_RE.test(m.text))
  if (!ms.length) return null
  const m = ms.reduce((a, b) => (b.id > a.id ? b : a))
  const g = LIVE_RE.exec(m.text)
  if (+g[1] > 23 || +g[2] > 59) return null
  let at = new Date(now)
  at.setHours(+g[1], +g[2], 0, 0)
  if (at - now > 2 * 60000) at = addDays(at, -1)
  if (m.time - at > 2 * 60000) at = new Date(m.time) // не редагувався з публікації
  const t = m.text
  const on = /Світла немає|🔴/i.test(t) ? false : /Світло є|🟢/i.test(t) ? true : null
  const vm = /Напруга:\s*(\d{2,3}(?:[.,]\d+)?)\s*V\b/.exec(t)
  const v = vm ? parseFloat(vm[1].replace(",", ".")) : NaN
  return { id: m.id, at, on, volt: v >= 100 ? { v, at: at.toISOString(), u: false } : null }
}
function voltReport(msgs) {
  for (let i = msgs.length - 1; i >= 0; i--) {
    const t = msgs[i].text
    const d = /Напруга:\s*(мін[^|\n]*?V)/.exec(t)
    if (!t.includes("Звіт за добу") || !d) continue
    const o = /Поза нормою:\s*([^|\n#]+)/.exec(t)
    return d[1].trim() + (o ? ` · поза нормою: ${o[1].trim()}` : "")
  }
  return null
}
// «⚡ 226 V» / «⚠ 205 V»; null — канал напругу не публікує або світла немає
function voltLabel(snap) {
  const v = snap && snap.volt
  if (!v || snap.powerOn !== true) return null // лише коли канал підтверджує, що світло є
  const n = `${Math.round(v.v)} V${v.u ? "?" : ""}`
  return voltState(v.v) === "ok" ? `⚡ ${n}` : `⚠ ${n}`
}

function lastHeartbeat(msgs) {
  for (let i = msgs.length - 1; i >= 0; i--) {
    if ([...msgs[i].text.matchAll(/(\d{3})(?:[.,]\d+)?\s*V\b/g)].some(x => +x[1] >= 150)) return msgs[i].time
  }
  return null
}

// Стан каналу за останнім постом бота: «⚠️ Канал зупинено на технічну перерву!» → пауза; знімає її
// «✅ Роботу каналу відновлено!» або будь-який новіший пост бота. null — постів бота немає.
function channelState(msgs) {
  for (let i = msgs.length - 1; i >= 0; i--) {
    const m = msgs[i]
    if (/^[^\p{L}\d]*Канал зупинено на технічну перерву/iu.test(m.text)) return { paused: true, at: m.time }
    if (/^[^\p{L}\d]*Роботу каналу відновлено/iu.test(m.text) || m.text.search(SCHED_HEAD) >= 0 || eventOf(m) || lastHeartbeat([m])) return { paused: false, at: m.time }
  }
  return null
}

// Чому не віримо «світла немає» з каналу; null — віримо, скільки б воно не тривало: бот пише лише про зміни.
//  • канал відкрився — сумніваємось, коли бот не пише взагалі нічого вже 3 доби (ні світла, ні графіка, ні напруги);
//  • не відкрився — коли за графіком минуло кілька відключень, відколи ми востаннє його бачили.
// Для «світло є» не потрібно: тиша означає, що світло просто не вимикали (про паузу бот пише сам).
function channelDoubt(since, msgs, pinnedAt, seenAt, now, scheds) {
  const latest = (...d) => new Date(Math.max(...d.filter(Boolean).map(x => new Date(x).getTime())))
  if (msgs && msgs.length) {
    const st = channelState(msgs)
    if (now - latest(since, st && st.at, pinnedAt) < 3 * 24 * 3600000) return null
    return `Канал: останній пост про світло ${fmtTime(since, now)} — бот каналу, схоже, не працює. Показую за графіком.`
  }
  const known = latest(since, seenAt)
  return outagesMissed(known, now, scheds) ? `Канал: не бачу новин про світло з ${fmtTime(known, now)}. Показую за графіком.` : null
}

function outagesMissed(lastAt, now, scheds) {
  const ageH = (now - lastAt) / 3600000
  if (ageH >= 48) return true
  const wins = []
  for (let d = new Date(lastAt.getFullYear(), lastAt.getMonth(), lastAt.getDate()); d <= now; d = addDays(d, 1)) {
    for (const r of (scheds[ymd(d)] || []).filter(r => !r.p).sort((a, b) => a.s - b.s)) {
      const s = new Date(d.getTime() + r.s * 60000), e = new Date(d.getTime() + r.e * 60000)
      const l = wins[wins.length - 1]
      if (l && s <= l[1]) l[1] = new Date(Math.max(l[1], e)); else wins.push([s, e])
    }
  }
  const missed = wins.filter(([s, e]) => s - lastAt > 20 * 60000 && now - e > 20 * 60000).length
  return missed >= 2 || (missed >= 1 && ageH >= 24)
}

// Пост СвітлоБота про екстрені: «🚨 адреса · черга · Аварійні ремонтні роботи…», «📢 ДТЕК повідомляє: …графіки не діють».
// Не чинний: «❎ неактуально», після нього «✅ …знято» / 📢 без екстрених, минуло «орієнтовно до HH:MM» + 3 год або 24 год.
// Новий «Графік відключень» екстрені НЕ скасовує — бот публікує графік і під час них.
const isNoticePost = t => t.startsWith("🚨") ||
  ((t.startsWith("📢") || t.startsWith("⚠") || t.startsWith("❗") || /графік не діє|графіки не діють/i.test(t)) && isEmergencyText(t))
const isEndPost = t => t.startsWith("✅") || /знято|скасовано/i.test(t) || (t.startsWith("📢") && !isEmergencyText(t))

function tgNoticeFull(msgs, now) {
  let i = -1
  msgs.forEach((m, k) => { if (isNoticePost(m.text)) i = k })
  if (i < 0) return null
  const n = msgs[i]
  if (/неактуально/i.test(n.text)) return null
  if (msgs.slice(i + 1).some(m => isEndPost(m.text))) return null
  if (n.time - now > 5 * 60000 || now - n.time >= 24 * 3600000) return null
  const u = /орієнтовно до\s*(\d{1,2}):(\d{2})/.exec(n.text)
  if (u && +u[1] <= 23 && +u[2] <= 59) {
    let until = new Date(n.time); until.setHours(+u[1], +u[2], 0, 0)
    if (until < n.time - 3600000) until = addDays(until, 1)
    if (now - until > 3 * 3600000) return null
  }
  return { text: noticeText(n.text), at: n.time }
}
const tgNotice = (msgs, now) => { const n = tgNoticeFull(msgs, now); return n ? n.text : null }

function noticeText(t) {
  const lines = t.split("\n").map(l => l.trim()).filter(l => l && !l.startsWith("❎") && !l.startsWith("🔄"))
  const first = lines[0]
  if (!first) return "екстрені відключення"
  if (first.startsWith("🚨")) {
    const parts = first.split("·").map(p => p.trim()).filter(p => p && !p.startsWith("🚨") && !p.startsWith("черга"))
    return (parts.join(" · ") || first.replace(/^🚨/, "").trim()).slice(0, 120)
  }
  // «⚠️Екстрені відключення у Бучанському районі з 08:23» — заголовок і є суть
  const head = first.replace(/^[^\p{L}\p{N}]+/u, "")
  if (!first.startsWith("📢") && isEmergencyText(head)) return head.slice(0, 120)
  const body = lines.slice(first.startsWith("📢") ? 1 : 0).join(" ")
  const sentence = body.replace(/([.!])\s+/g, "$1\n").split("\n").find(s => isEmergencyText(s))
  return (sentence || body || first).trim().slice(0, 160)
}

function tgGroup(msgs) {
  for (let i = msgs.length - 1; i >= 0; i--) {
    for (const re of [/черга\s+(\d{1,2}\.\d)/, /(\d{1,2}\.\d)\s+група/, /[Гг]рупа\s+(\d{1,2}\.\d)/]) {
      const m = re.exec(msgs[i].text)
      if (m) return m[1]
    }
  }
  return null
}

// ---------------------------------------------------------------- Yasno / ДТЕК / ЛОЕ

function parseYasno(j, group) {
  const g = j && j[group]
  if (!g) return []
  const out = []
  for (const key of ["today", "tomorrow"]) {
    const d = g[key]
    if (!d || !d.date) continue
    const slots = d.slots || []
    const maxEnd = Math.max(0, ...slots.map(s => +s.end || 0))
    const k = maxEnd > 0 && maxEnd <= 24 ? 60 : 1
    const ranges = slots.filter(s => /definite|possib/i.test(s.type || ""))
      .map(s => ({ s: Math.round(s.start * k), e: Math.round(s.end * k), p: /possib/i.test(s.type) }))
    out.push({ date: d.date.slice(0, 10), ranges, status: d.status || null, source: "yasno" })
  }
  return out
}

// «…щоб уникнути екстрених/аварійних відключень» — порада, а не екстрені
const isEmergencyText = t => !!t &&
  /аварійн|екстрені відключення|екстрене відключення|не діють|не діє/i.test(t.replace(/уникнути\s+\S+\s+відключень/gi, ""))

function mergeRanges(list) {
  const out = []
  for (const r of list.slice().sort((a, b) => a.s - b.s)) {
    const l = out[out.length - 1]
    if (l && l.p === r.p && r.s <= l.e) l.e = Math.max(l.e, r.e)
    else out.push(Object.assign({}, r))
  }
  return out
}

// ---- оголошення ДТЕК за змістом: «введені екстрені» — так; «щоб уникнути екстрених», «скасовано» — ні;
// «в Бучанському та Вишгородському районах застосовуються екстрені» — лише для цих районів
const EM_POS = /екстрені відключення|екстрене відключення|аварійн\S*\s+відключен|графік\S*(\s+\S+){0,3}\s+не\s+ді|застосовуються екстрені|введен\S* екстрен/i
const EM_END = /скасован|скасував|знят|відмінен|завершен|припинен|більше не застосов/i
const DISTRICT_WORD = /([А-ЯІЇЄҐ][а-яіїєґʼ'’]+?(?:ськ|цьк|зьк))[а-яіїєґ]*/g
// без lookbehind (?<=…) — його немає в iOS до 16.4, і скрипт там узагалі б не запустився
const sentencesOf = t => t.replace(/([.!?])\s+/g, "$1\n").split(/\n+/).map(s => s.trim()).filter(Boolean)
const districtsIn = t => [...new Set(sentencesOf(t || "").filter(s => /район/i.test(s)).flatMap(s => [...s.matchAll(DISTRICT_WORD)].map(m => m[1])))]

function classifyEmergency(text, hints) {
  if (!text) return { state: "no", districts: [] }
  const all = sentencesOf(text.replace(/уникнути\s+\S+\s+відключень/gi, ""))
  const posIdx = all.map((s, i) => i).filter(i => EM_POS.test(all[i]) && !EM_END.test(all[i]))
  if (!posIdx.length) return { state: "no", districts: [] }
  // «Знеструмлено частково Білоцерківський район. Тут графіки не діють.» — район з попереднього речення;
  // «…по всій області» — для всіх
  const EVERYWHERE = /(всій|усій|всіх|усіх)\s+(області|районах|регіоні)/i
  let whole = false
  const ds = []
  for (const i of posIdx) {
    const own = districtsIn(all[i])
    if (own.length) ds.push(...own)
    else if (EVERYWHERE.test(all[i])) whole = true
    else if (i > 0 && districtsIn(all[i - 1]).length) ds.push(...districtsIn(all[i - 1]))
    else whole = true
  }
  const districts = [...new Set(ds)]
  const f = posIdx[0]
  if (whole) return { state: "yes", sentence: all[f].slice(0, 200), districts: [] }
  const sentence = (f > 0 && !districtsIn(all[f]).length ? all[f - 1] + " " + all[f] : all[f]).slice(0, 200)
  const h = (hints || []).map(x => x.toLowerCase())
  if (!h.length) return { state: "partial", sentence, districts }
  return { state: districts.some(d => h.includes(d.toLowerCase())) ? "yes" : "no", sentence, districts }
}

function parseDtek(j, group, hints) {
  const attention = j && j.attention && j.attention.text ? j.attention.text.trim() : null
  const check = classifyEmergency(attention, hints)
  const emergency = check.state === "yes"
  const updated = j && j.fact && j.fact.update || null
  const todayKey = j && j.fact && j.fact.today != null ? String(j.fact.today) : null
  const data = j && j.fact && j.fact.data
  const days = []
  if (data) for (const k of Object.keys(data)) {
    const g = data[k]["GPV" + group]
    if (!g) continue
    const raw = []
    for (let h = 1; h <= 24; h++) {
      const s = (h - 1) * 60
      const v = g[String(h)]
      if (v === "no") raw.push({ s, e: s + 60, p: false })
      else if (v === "first") raw.push({ s, e: s + 30, p: false })
      else if (v === "second") raw.push({ s: s + 30, e: s + 60, p: false })
      else if (v === "maybe") raw.push({ s, e: s + 60, p: true })
      else if (v === "mfirst") raw.push({ s, e: s + 30, p: true })
      else if (v === "msecond") raw.push({ s: s + 30, e: s + 60, p: true })
    }
    // екстрені — лише на «сьогодні» ДТЕК, не на завтрашній графік
    const em = emergency && (todayKey == null || todayKey === k)
    days.push({ date: ymd(new Date(+k * 1000)), ranges: mergeRanges(raw), status: em ? "EmergencyShutdowns" : "ScheduleApplies", source: "dtek" })
  }
  return { days, attention, emergency, check, updated }
}

function parseLoe(j, group) {
  const html = j && j.rawHtml
  if (!html) return null
  const text = htmlToText(html)
  const d = /відключень на (\d{2})\.(\d{2})\.(\d{4})/.exec(text)
  if (!d) return null
  const date = `${d[3]}-${d[2]}-${d[1]}`
  const line = text.split("\n").find(l => l.startsWith(`Група ${group}.`) || l.startsWith(`Група ${group} `))
  if (!line) return { date, ranges: [], status: null, source: "loe" }
  const ranges = [...line.matchAll(/з (\d{1,2}):(\d{2}) до (\d{1,2}):(\d{2})/g)]
    .map(x => ({ s: +x[1] * 60 + +x[2], e: +x[3] * 60 + +x[4], p: false })).filter(r => r.e > r.s && r.e <= 1440)
  return { date, ranges, status: "ScheduleApplies", source: "loe" }
}

// ---------------------------------------------------------------- історія та статистика

const KEEP_MS = 15 * 86400000

function mergeEvents(old, add, nowMs) {
  const byMin = new Map()
  for (const e of [...(old || []), ...add].sort((a, b) => a[0] - b[0])) {
    if (e[0] < nowMs - KEEP_MS) continue
    byMin.set(Math.floor(e[0] / 60000), e)
  }
  const out = []
  for (const e of [...byMin.values()].sort((a, b) => a[0] - b[0])) if (!out.length || out[out.length - 1][1] !== e[1]) out.push(e)
  return out
}

/** Хвилини зі світлом / без / невідомо по днях за останні n діб. */
function dayStats(events, schedHist, now, n, live) {
  const ev = (events || []).slice().sort((a, b) => a[0] - b[0])
  const out = []
  for (let back = n - 1; back >= 0; back--) {
    const d0 = addDays(new Date(now.getFullYear(), now.getMonth(), now.getDate()), -back)
    const start = d0.getTime()
    const end = Math.min(addDays(d0, 1).getTime(), now.getTime())
    let on = 0, off = 0, unk = 0
    if (end > start) {
      let st = null
      for (const e of ev) if (e[0] <= start) st = e[1]
      let t = start
      for (const e of ev) {
        if (e[0] <= start) continue
        if (e[0] >= end) break
        if (st === 1) on += e[0] - t; else if (st === 0) off += e[0] - t; else unk += e[0] - t
        st = e[1]; t = e[0]
      }
      if (st === 1) on += end - t; else if (st === 0) off += end - t; else unk += end - t
    }
    const date = ymd(d0)
    const rs = schedHist && schedHist[date]
    let planned = null
    if (rs) {
      const limit = date === ymd(now) ? now.getHours() * 60 + now.getMinutes() : 1440
      planned = rs.filter(r => !r.p).reduce((a, r) => a + Math.max(0, Math.min(r.e, limit) - r.s), 0)
    }
    out.push({ date, d0, on: Math.round(on / 60000), off: Math.round(off / 60000), unk: Math.round(unk / 60000), planned, live })
  }
  return out
}

function weekTitle(st) {
  if (st.some(d => d.live)) {
    const on = st.reduce((a, d) => a + d.on, 0), off = st.reduce((a, d) => a + d.off, 0)
    if (on + off === 0) return "Статистика збирається…"
    return `Світло за тиждень: ${Math.floor(on * 100 / (on + off))}% часу · ${Math.floor(on / 60)} год`
  }
  const pl = st.filter(d => d.planned != null)
  if (!pl.length) return "Статистика збирається…"
  return `За графіком без світла: ${Math.floor(pl.reduce((a, d) => a + d.planned, 0) / 60)} год за ${pl.length} дн.`
}

// ---------------------------------------------------------------- збір даних

async function refresh() {
  const now = new Date()
  const prev = readJson(cachePath(cfg.id), {})
  const errors = []
  let msgs = null
  let events = prev.events || []

  if (cfg.channel) {
    try {
      const html = await get(`https://t.me/s/${cfg.channel}`)
      msgs = parseTelegram(html)
      const t = channelTitle(html)
      if (t) cfg.channelTitle = t
      if (!cfg.group) { const g = tgGroup(msgs); if (g) cfg.group = g }
      if (!cfg.regionKey || cfg.regionKey === "other") {
        const r = regionByKey(guessRegion(msgs.map(m => m.text).join("\n")) || (!cfg.regionKey && regionOfGroup(cfg.group)))
        // «Інша область» вибрана самим користувачем — міняємо лише на точну назву обленерго
        if (r && (!cfg.regionKey || r.key === "chernihiv")) { cfg.regionKey = r.key; if (r.yasno) { cfg.region = r.yasno; cfg.dso = r.dso } }
      } else if (cfg.regionKey === "kyiv-region" && !cfg.address && cfg.group) {
        // пошук адреси в Yasno — кілька запитів, тож не частіше разу на добу
        const lookup = cfg.regionCheck !== ymd(now)
        if (lookup) cfg.regionCheck = ymd(now)
        try {
          const f = await CA.kyivNotRegion(html, msgs, cfg.group, lookup)
          if (f) { const r = regionByKey("kyiv"); cfg.regionKey = r.key; cfg.region = r.yasno; cfg.dso = r.dso; if (f.address) cfg.address = f.address }
        } catch (e) {}
      }
      saveCfg()
      events = mergeEvents(events, powerEvents(msgs), now.getTime())
      // один раз гортаємо канал назад, щоб одразу була статистика за тиждень
      if (!prev.backfilled && msgs.length) {
        let oldest = msgs
        for (let i = 0; i < (config.runsInWidget ? 6 : 20); i++) {
          const ids = oldest.map(m => m.id).filter(x => x > 0)
          if (!ids.length || oldest[0].time < addDays(now, -8)) break
          try {
            const page = parseTelegram(await get(`https://t.me/s/${cfg.channel}?before=${Math.min(...ids)}`))
            if (!page.length) break
            events = mergeEvents(events, powerEvents(page), now.getTime())
            oldest = page
          } catch (e) { break }
        }
        prev.backfilled = true
      }
    } catch (e) { errors.push("TG: " + e) }
  }

  const reg = regionByKey(cfg.regionKey)
  const cands = []
  let attention = null, dtekEmergency = false, anySource = false, dtek = null
  // райони адреси — з адреси і постів каналу («…у Бучанському районі»)
  const hints = [...new Set([...districtsIn(cfg.address), ...(msgs ? districtsIn(msgs.map(m => m.text).join("\n")) : [])])]
  if (cfg.group && reg) {
    if (reg.yasno) try {
      cands.push(...parseYasno(await get(`https://app.yasno.ua/api/blackout-service/public/shutdowns/regions/${cfg.region}/dsos/${cfg.dso}/planned-outages`, true), cfg.group))
      anySource = true
    } catch (e) { errors.push("Yasno: " + e) }
    if (reg.dtek) try {
      const d = parseDtek(await get(`https://raw.githubusercontent.com/uapowerguardkit/outage-data-ua/main/data/${reg.dtek}.json`, true), cfg.group, hints)
      dtek = d
      cands.push(...d.days); attention = d.attention; dtekEmergency = d.emergency; anySource = true
    } catch (e) { errors.push(dtekLabel(reg) + ": " + e) }
    if (reg.loe) try {
      const t = parseLoe(await get("https://api.loe.lviv.ua/api/menu_items/238", true), cfg.group)
      if (t) cands.push(t)
      try { const m = parseLoe(await get("https://api.loe.lviv.ua/api/menu_items/256", true), cfg.group); if (m) cands.push(m) } catch (e) {}
      anySource = true
    } catch (e) { errors.push("ЛОЕ: " + e) }
  }

  // остання подія, звірена з тим, що справді є в каналі
  const st = { events, lastEvt: prev.lastEvt || null, evOk: prev.evOk || null, evMiss: prev.evMiss || null, evScan: prev.evScan || null, rebuild: false }
  const older = config.runsInWidget ? null : async id => parseTelegram(await get(`https://t.me/s/${cfg.channel}?before=${id}`))
  const ev = msgs ? await lastEvent(cfg.channel, msgs, prev, st, now, older) : null
  events = st.events
  if (st.rebuild) prev.backfilled = false
  const lastEvt = ev ? { ch: cfg.channel, on: ev.on, at: ev.at.toISOString() } : st.lastEvt
  // графік з каналу — лише запасний, коли Yasno/ДТЕК нічого не дали на цей день
  const tgS = msgs ? tgSchedules(msgs, cfg.group) : {}
  const today = ymd(now)

  function pick(date, old) {
    const c = cands.filter(x => x.date === date)
    const withR = c.find(x => x.ranges.length) || (tgS[date] && tgS[date].ranges.length ? tgS[date] : null)
    let status
    if (c.some(x => x.status === "EmergencyShutdowns") || (dtekEmergency && date === today)) status = "EmergencyShutdowns"
    else if (!withR && c.some(x => x.status === "WaitingForSchedule")) status = "WaitingForSchedule"
    else status = withR ? withR.status : (c[0] ? c[0].status : null)
    const base = withR || c[0]
    if (base) return Object.assign({}, base, { status })
    if (tgS[date] && tgS[date].status === "ScheduleApplies") return tgS[date] // канал прямо пише «відключень не заплановано»
    return old && old.date === date ? old : null
  }

  const prevToday = [prev.today, prev.tomorrow].find(d => d && d.date === today)
  const okAny = msgs !== null || anySource
  // екстрені / аварійні — лише з Yasno і ДТЕК; пости каналу — пересказ, часто вже «замінено новим»
  const notice = null
  // для перевірки: хто саме сказав «екстрені» і які джерела опитано
  const why = []
  if (cands.some(x => x.date === today && x.status === "EmergencyShutdowns" && x.source === "yasno")) why.push(`Yasno: для черги ${cfg.group} сьогодні статус «екстрені відключення»`)
  if (dtekEmergency) why.push(`${dtekLabel(reg)}${dtek && dtek.updated ? ` (оновлено ${dtek.updated.split(" ").pop()})` : ""}: ` + ((dtek && dtek.check.sentence) || (attention || "").slice(0, 160)))
  if (attention && dtek && dtek.check.districts.length && !dtekEmergency) {
    const ds = dtek.check.districts.map(d => d + "ому").join(", ")
    attention = (dtek.check.state === "partial"
      ? `екстрені лише в ${ds} р-ні(ах); твій район невідомий — вкажи канал СвітлоБота або адресу з районом.\n`
      : `екстрені в ${ds} р-ні(ах), твого району це не стосується.\n`) + attention
  }
  const checked = []
  if (msgs) checked.push("канал")
  if (cands.some(x => x.source === "yasno")) checked.push("Yasno")
  if (cands.some(x => x.source === "dtek") || attention) checked.push(dtekLabel(reg))
  if (cands.some(x => x.source === "loe")) checked.push("ЛОЕ")
  const keep = cfg.channel && !msgs // канал не завантажився — лишаємо те, що знали
  let powerOn = ev ? ev.on : (keep ? prev.powerOn : null)
  let since = ev ? ev.at.toISOString() : (keep ? prev.since : null)
  let tgNext = ev ? ev.next : (keep ? prev.tgNext : null)
  // закріплений «Стан мережі»: пост старий і з часом зникає з першої сторінки — тоді беремо його за номером
  let live = msgs ? liveStatus(msgs, now) : null
  let liveMsg = prev.liveMsg && prev.liveMsg.ch === cfg.channel ? prev.liveMsg : null
  if (live) liveMsg = { ch: cfg.channel, id: live.id }
  else if (msgs && liveMsg && !msgs.some(m => m.id === liveMsg.id)) {
    try {
      const page = parseTelegram(await get(`https://t.me/s/${cfg.channel}?before=${liveMsg.id + 1}`))
      live = liveStatus(page.filter(m => m.id === liveMsg.id), now)
      if (!live) liveMsg = null // пост видалили — більше не шукаємо
    } catch (e) {}
  }
  // технічна перерва каналу — статусу не віримо, доки бот не напише знову
  let paused = prev.paused && prev.paused.ch === cfg.channel ? prev.paused : null
  const chState = msgs ? channelState(msgs) : null
  if (chState) paused = chState.paused ? { ch: cfg.channel, at: chState.at.toISOString() } : null
  if (paused && since && new Date(since) >= new Date(paused.at)) paused = null
  if (paused) { live = null; powerOn = null; since = null; tgNext = null }
  if (live && live.on !== null && live.on !== powerOn && (!since || live.at > new Date(since))) {
    powerOn = live.on; since = null; tgNext = null
  }
  const todayS = pick(today, prevToday), tomorrowS = pick(ymd(addDays(now, 1)), prev.tomorrow)
  // коли канал востаннє відкрився
  let tgSeen = prev.tgSeen && prev.tgSeen.ch === cfg.channel ? prev.tgSeen : null
  if (cfg.channel && since && powerOn === false) {
    const scheds = Object.assign({}, prev.schedHist || {})
    for (const d of [todayS, tomorrowS]) if (d) scheds[d.date] = d.ranges
    const doubt = channelDoubt(new Date(since), msgs, live && live.on === false ? live.at : null, tgSeen && tgSeen.at, now, scheds)
    if (doubt) {
      errors.push(doubt)
      powerOn = null; since = null; tgNext = null
    }
  }
  if (msgs && msgs.length) tgSeen = { ch: cfg.channel, at: now.toISOString() }
  // «Наступне планове: …» з поста стосується найближчої доби — зі старого поста не показуємо
  if (tgNext && !(since && now - new Date(since) < 24 * 3600000)) tgNext = null
  // напруга — лише якщо канал її публікує
  let volt = null, voltDay = null
  if (cfg.channel) {
    volt = msgs ? lastVoltage(msgs) : null
    voltDay = (msgs && voltReport(msgs)) || prev.voltDay || null
    // бот пише напругу лише при зміні — один раз гортаємо назад до 20 сторінок (≈400 постів, не старше 30 днів)
    // у віджеті мало часу на виконання — гортаємо лише із застосунку
    if (!volt && !prev.volt && msgs && prev.voltScan2 !== cfg.channel && !config.runsInWidget) {
      prev.voltScan2 = cfg.channel
      const limit = Date.now() - 30 * 86400000
      let oldest = msgs
      for (let i = 0; i < 20 && !volt; i++) {
        const ids = oldest.map(m => m.id).filter(x => x > 0)
        if (!ids.length) break
        try {
          const page = parseTelegram(await get(`https://t.me/s/${cfg.channel}?before=${Math.min(...ids)}`))
          if (!page.length) break
          volt = lastVoltage(page)
          if (!volt && Math.min(...page.map(m => new Date(m.time).getTime())) < limit) break
          oldest = page
        } catch (e) { break }
      }
    }
    if (live && live.volt && (!volt || new Date(live.volt.at) > new Date(volt.at))) volt = live.volt
    if (prev.volt && (!volt || new Date(prev.volt.at) > new Date(volt.at))) volt = prev.volt
  }
  const snap = {
    volt,
    voltDay,
    voltScan2: prev.voltScan2 || null,
    evScan: st.evScan,
    evOk: st.evOk,
    evMiss: st.evMiss,
    lastEvt,
    liveMsg,
    tgSeen,
    paused,
    powerOn,
    since,
    tgNext,
    today: todayS,
    tomorrow: tomorrowS,
    notice,
    attention: attention || (okAny ? null : prev.attention || null),
    why,
    checked,
    fetchedAt: okAny ? now.toISOString() : prev.fetchedAt || null,
    errors,
    events,
    backfilled: !!prev.backfilled,
    schedHist: prev.schedHist || {},
    marks: prev.marks || {},
    lastUpdateCheck: prev.lastUpdateCheck || 0,
  }
  for (const d of [snap.today, snap.tomorrow]) {
    if (d && (d.ranges.length || d.status === "ScheduleApplies")) snap.schedHist[d.date] = d.ranges
  }
  for (const k of Object.keys(snap.schedHist)) if (new Date(k) < addDays(now, -14)) delete snap.schedHist[k]
  return { snap, prev }
}

// ---------------------------------------------------------------- стан для показу

function absRanges(snap, now) {
  const today = ymd(now), tomorrow = ymd(addDays(now, 1))
  const list = []
  if (snap.today && snap.today.date === today) list.push(...snap.today.ranges)
  if (snap.tomorrow && snap.tomorrow.date === tomorrow) list.push(...snap.tomorrow.ranges.map(r => ({ s: r.s + 1440, e: r.e + 1440, p: r.p })))
  list.sort((a, b) => a.s - b.s)
  const out = []
  for (const r of list) {
    const l = out[out.length - 1]
    if (l && r.s <= l.e) { l.e = Math.max(l.e, r.e); l.p = l.p && r.p } else out.push(Object.assign({}, r))
  }
  return out
}

// Помилка оновлення людською мовою — для «Що не так»
function explainError(e) {
  const i = e.indexOf(":"), src = i > 0 ? e.slice(0, i).trim() : ""
  const name = src === "TG" ? "Канал Telegram" : ["Yasno", "ДТЕК", "ЛОЕ", "обленерго"].includes(src) ? "Графік " + src : null
  if (!name) return e
  const d = e.slice(i + 1).toLowerCase()
  const has = (...w) => w.some(x => d.includes(x))
  let h
  if (has("постів не знайдено")) h = "у каналі не видно постів. Перевір, що канал публічний і посилання правильне."
  else if (has("127.0.0.1", "/0.0.0.0", "/::1")) h = "мережа блокує сайт. Спробуй мобільний інтернет або VPN."
  else if (has("resolve host", "unknownhost", "no address associated", "could not be found")) h = "сайт не знаходиться: немає інтернету або мережа його блокує."
  else if (has("offline", "unreachable")) h = "немає інтернету."
  else if (has("timeout", "timed out")) h = "сайт довго не відповідає: повільний інтернет або сайт перевантажений."
  else if (has("http 404")) h = src === "TG" ? "канал не знайдено. Може, його перейменували або видалили?" : "сторінку не знайдено."
  else if (has("http 429")) h = "забагато запитів, спробую трохи пізніше."
  else if (has("http 5")) h = "сайт тимчасово не працює, спробую пізніше."
  else if (has("failed to connect", "refused", "could not connect", "connection was lost", "reset")) h = "не вдалося з'єднатися: немає інтернету або сайт заблоковано."
  else if (has("ssl", "certificate", "secure connection")) h = "мережа підмінює сайт (Wi‑Fi з входом через браузер?). Спробуй іншу мережу."
  else h = "не вдалося завантажити."
  return `${name}: ${h}`
}
function problemsText(snap, now) {
  if (!snap || !(snap.errors || []).length) return null
  return (snap.fetchedAt ? `Дані на віджеті — станом на ${fmtTime(new Date(snap.fetchedAt), now)}.` : "Даних ще немає.") + "\n\n" +
    snap.errors.map(e => "• " + explainError(e)).join("\n") + "\n\nТехнічно:\n" + snap.errors.join("\n")
}

const isEmergency = s => !!s && ((s.today && s.today.status === "EmergencyShutdowns") || !!s.notice)

// «Екстрені: звідки це» — щоб можна було перевірити джерело
function emergencyCheck(snap, now, oblName) {
  if (!snap || !snap.fetchedAt) return "Ще немає даних — вибери адресу або канал."
  const out = []
  if (isEmergency(snap)) {
    out.push("⚠ Екстрені — звідки це:")
    let why = snap.why || []
    if (!why.length) why = [snap.notice ? "Канал СвітлоБота: " + snap.notice : null,
      snap.today && snap.today.status === "EmergencyShutdowns" ? "Статус графіка: екстрені відключення" : null].filter(Boolean)
    why.forEach(w => out.push("• " + w))
  } else {
    out.push("✓ Екстрених немає")
    if (snap.attention) out.push(`📢 ${oblName || "Обленерго"}: ${snap.attention.slice(0, 200)}`)
  }
  if (snap.volt) {
    const st = { low: "низька", high: "висока", ok: "у нормі" }[voltState(snap.volt.v)]
    out.push(`🔌 Напруга: ${snap.volt.v} V (${st}${snap.volt.u ? ", не підтверджено" : ""}) · з ${fmtTime(new Date(snap.volt.at), now)}`)
  }
  if (snap.voltDay) out.push("За добу: " + snap.voltDay)
  if (cfg.channel && snap.paused) out.push(`⏸ Канал на технічній перерві з ${fmtTime(new Date(snap.paused.at), now)}. Показую за графіком.`)
  const src = (snap.checked || []).join(", ")
  out.push(`перевірено ${fmtTime(new Date(snap.fetchedAt), now)}` + (src ? ` (${src})` : ""))
  return out.join("\n")
}

// «7 год», «7,5 год», «40 хв» — до пів години
function hoursText(min) {
  if (min < 60) return `${min} хв`
  const h = Math.floor((min + 15) / 30)
  return h % 2 ? `${(h - 1) / 2},5 год` : `${h / 2} год`
}
// Плашка замість «✓ Діє графік»: скільки ще відключень сьогодні, а ввечері (або коли сьогодні вже все) — що завтра
function planChip(snap, now) {
  const nowMin = now.getHours() * 60 + now.getMinutes()
  const later = (snap.today && snap.today.date === ymd(now) ? snap.today.ranges : []).filter(r => !r.p && r.s > nowMin)
  const t = snap.tomorrow
  const tmr = t && t.date === ymd(addDays(now, 1)) && (t.ranges.length || t.status === "ScheduleApplies") ? t : null
  const sum = rs => hoursText(rs.reduce((a, r) => a + r.e - r.s, 0))
  if (tmr && (!later.length || nowMin >= 16 * 60)) {
    const rs = tmr.ranges.filter(r => !r.p)
    return rs.length ? `Завтра: ${rs.length} відкл. · ${sum(rs)}` : "Завтра без відключень"
  }
  if (later.length) return `Ще сьогодні: ${later.length} відкл. · ${sum(later)}`
  return null
}

function uiState(snap, now) {
  const nowMin = now.getHours() * 60 + now.getMinutes()
  const ranges = absRanges(snap, now)
  const cur = ranges.find(r => nowMin >= r.s && nowMin < r.e)
  const up = ranges.find(r => r.s > nowMin)
  const emergency = isEmergency(snap)
  const hasSched = ranges.length > 0 || (snap.today && snap.today.status === "ScheduleApplies")
  // відключення сьогодні були, але всі вже позаду
  const hadToday = !!snap.today && snap.today.date === ymd(now) && snap.today.ranges.length > 0
  const live = !!cfg.channel && snap.powerOn != null
  const kind = live ? (snap.powerOn ? "on" : "off") : hasSched ? (cur ? "off" : "on") : "unknown"
  const span = r => `${r.s >= 1440 ? "завтра " : ""}${hhmm(r.s)}–${hhmm(r.e)}`
  const title = kind === "on" ? "Світло є" : kind === "off" ? "Світла немає" : emergency ? "Можливі відключення" : "Невідомо"
  let sub
  if (live && snap.since) { const s = new Date(snap.since); sub = `з ${fmtTime(s, now)} · ${dur((now - s) / 60000)}` }
  else if (live) sub = ""
  else if (cur) sub = `за графіком · ще ${dur(cur.e - nowMin)}`
  else if (up) sub = `за графіком · ще ${dur(up.s - nowMin)}`
  else if (hasSched) sub = hadToday ? "за графіком · до кінця доби" : "за графіком · без відключень"
  else sub = "немає даних про світло"
  let next
  const repairUntil = snap.notice && (/до\s*(\d{1,2}:\d{2})/.exec(snap.notice) || [])[1]
  if (live && kind === "off" && repairUntil) next = `Аварійні роботи · орієнтовно до ${repairUntil}`
  else if (live && kind === "on" && cur) next = `Хоча за графіком немає до ${hhmm(cur.e)}`
  else if (live && kind === "on" && up) next = `Відключення: ${span(up)}`
  else if (live && kind === "off" && cur) next = `За графіком увімкнуть о ${hhmm(cur.e)}`
  else if (live && kind === "off" && up) next = `Позапланово. Далі: ${span(up)}`
  else if (!live && cur) next = `Увімкнуть о ${hhmm(cur.e)}`
  else if (!live && up) next = `Відключення: ${span(up)}`
  else if (live && snap.tgNext) next = snap.tgNext
  else if (hasSched) next = hadToday ? "Сьогодні більше без відключень" : "Сьогодні без відключень"
  else if (emergency) next = "Графік зараз не діє"
  else next = "Графіка немає"
  let chip
  if (snap.notice && /ремонтні роботи/i.test(snap.notice)) chip = "⚠ Аварійні роботи"
  else if (emergency) chip = "⚠ Екстрені відключення"
  else if (cfg.channel && snap.paused) chip = "⏸ Канал на паузі"
  else if (snap.today && snap.today.status === "WaitingForSchedule") chip = "⏳ Очікуємо графік"
  else if (hasSched) chip = planChip(snap, now) || "✓ Діє графік"
  else chip = "Немає графіка"
  const boundary = ranges.flatMap(r => [r.s, r.e]).filter(m => m > nowMin).sort((a, b) => a - b)[0]
  // таймер: до світла (коли за графіком вимкнено) або до відключення
  const hard = ranges.filter(r => !r.p)
  const hcur = hard.find(r => nowMin >= r.s && nowMin < r.e)
  let countdown = null
  // світла немає вже понад добу — графік явно не діє, тож «2:28 до світла» було б вигадкою
  const longOff = live && kind === "off" && snap.since && now - new Date(snap.since) >= 24 * 3600000
  if (kind === "off" && hcur && !longOff) countdown = { m: hcur.e - nowMin, label: "до світла" }
  else if (kind === "on" && !hcur) { const u = hard.find(r => r.s > nowMin); if (u) countdown = { m: u.s - nowMin, label: "до відкл." } }
  // у колі: коли до зміни рахувати нема до чого (світла немає поза графіком, екстрені) — скільки вже триває
  const ringTime = countdown || (live && snap.since ? { m: Math.max(0, Math.floor((now - new Date(snap.since)) / 60000)), label: kind === "on" ? "зі світлом" : "без світла" } : null)
  // факт розходиться з графіком — підсвічуємо жовтим
  const offSchedule = live && !emergency && ((kind === "on" && cur && !cur.p) || (kind === "off" && !cur))
  return { kind, live, title, sub, next, emergency, chip, countdown, ringTime, offSchedule, minsToBoundary: boundary == null ? null : boundary - nowMin }
}

// ---------------------------------------------------------------- малювання

const THEMES = {
  dark: { text: "#FFFFFF", sub: ["#FFFFFF", 0.7], muted: ["#FFFFFF", 0.5], faint: ["#FFFFFF", 0.4], green: "#4ADE80", red: "#F87171", amber: "#FBBF24", gray: "#94A3B8", track: ["#FFFFFF", 0.2], card: "#0E141B", dot: "#FFFFFF", bg: { on: "#143524", off: "#3D1616", warn: "#3A2C10", unknown: "#242C38", end: "#0E141B" } },
  light: { text: "#0F172A", sub: ["#475569", 1], muted: ["#64748B", 1], faint: ["#94A3B8", 1], green: "#16A34A", red: "#DC2626", amber: "#D97706", gray: "#64748B", track: ["#000000", 0.12], card: "#FFFFFF", dot: "#0F172A", bg: { on: "#DCFCE7", off: "#FEE2E2", warn: "#FEF3C7", unknown: "#F1F5F9", end: "#FFFFFF" } },
}
const T = () => app.look.light ? THEMES.light : THEMES.dark
const col = c => Array.isArray(c) ? new Color(c[0], c[1]) : new Color(c)
const accentOf = ui => { const t = T(); return new Color(ui.kind === "on" ? t.green : ui.kind === "off" ? t.red : ui.emergency ? t.amber : t.gray) }

function slotState(day, i) {
  if (!day) return 0
  const mid = i * 30 + 15
  const r = day.ranges.find(x => mid >= x.s && mid < x.e)
  if (!r) return day.ranges.length || day.status === "ScheduleApplies" ? 1 : 0
  return r.p ? 3 : 2
}
const slotColor = (st, past) => {
  const t = T()
  if (st === 0) return col(t.track)
  const hex = st === 1 ? t.green : st === 2 ? t.red : t.amber
  return new Color(hex, past ? 0.35 : 1)
}

/** Доба суцільними відрізками {from, to, st, past}: сусідні однакові пів години злиті, поділ — на «зараз». */
function runs(day, nowMin) {
  const out = []
  for (let i = 0; i < 48;) {
    const st = slotState(day, i)
    let j = i
    while (j < 48 && slotState(day, j) === st) j++
    const from = i * 30, to = j * 30
    if (st === 0 || nowMin == null || nowMin <= from) out.push({ from, to, st, past: false })
    else if (nowMin >= to) out.push({ from, to, st, past: true })
    else out.push({ from, to: nowMin, st, past: true }, { from: nowMin, to, st, past: false })
    i = j
  }
  return out
}

function newDc(w, h) {
  const dc = new DrawContext()
  dc.size = new Size(w, h)
  dc.opaque = false
  dc.respectScreenScale = true
  return dc
}

function ringImage(snap, ui, now, size) {
  const t = T()
  const dc = newDc(size, size)
  const c = size / 2, stroke = size * 0.085, rOut = c - 2, rIn = rOut - stroke
  const day = snap && snap.today && snap.today.date === ymd(now) ? snap.today : null
  const nowMin = now.getHours() * 60 + now.getMinutes()
  const pt = (r, deg) => { const a = (deg - 90) * Math.PI / 180; return new Point(c + r * Math.cos(a), c + r * Math.sin(a)) }
  const rs = runs(day, nowMin)
  for (const r of rs) {
    const gap = rs.length > 1 ? 0.8 : 0
    const a0 = r.from / 4 + gap, a1 = r.to / 4 - gap
    if (a1 - a0 < 0.4) continue
    // відключення — тонша дуга: у тонованому режимі iOS (все одним кольором) їх видно за формою
    const thin = r.st === 2 ? stroke * 0.25 : 0
    const n = Math.max(2, Math.ceil((a1 - a0) / 2))
    const pts = []
    for (let k = 0; k <= n; k++) pts.push(pt(rOut - thin, a0 + (a1 - a0) * k / n))
    for (let k = n; k >= 0; k--) pts.push(pt(rIn + thin, a0 + (a1 - a0) * k / n))
    const p = new Path()
    p.addLines(pts)
    p.closeSubpath()
    dc.addPath(p)
    dc.setFillColor(slotColor(r.st, r.past))
    dc.fillPath()
  }
  const acc = accentOf(ui)
  const ri = rIn - size * 0.05
  dc.setFillColor(new Color(acc.hex, app.look.light ? 0.1 : 0.14))
  dc.fillEllipse(new Rect(c - ri, c - ri, ri * 2, ri * 2))
  dc.setFont(Font.boldSystemFont(size * 0.065))
  dc.setTextColor(col(t.muted))
  dc.setTextAlignedCenter()
  const tr = rIn - size * 0.1
  for (const [h, lab] of [[0, "0"], [6, "6"], [12, "12"], [18, "18"]]) {
    const p = pt(tr, h * 15)
    dc.drawTextInRect(lab, new Rect(p.x - size * 0.08, p.y - size * 0.045, size * 0.16, size * 0.09))
  }
  if (app.look.timer && ui.ringTime) {
    const m = ui.ringTime.m
    dc.setFont(Font.boldSystemFont(size * (m >= 600 && m < 1440 ? 0.17 : 0.2)))
    dc.setTextColor(new Color(t.text))
    dc.drawTextInRect(m >= 1440 ? `${Math.floor(m / 1440)} д` : m >= 60 ? `${Math.floor(m / 60)}:${pad2(m % 60)}` : `${m}хв`, new Rect(0, c - size * 0.17, size, size * 0.26))
    dc.setFont(Font.boldSystemFont(size * 0.07))
    dc.setTextColor(ui.offSchedule ? new Color(t.amber) : acc)
    dc.drawTextInRect(ui.ringTime.label, new Rect(0, c + size * 0.09, size, size * 0.1))
  } else {
    dc.setFont(Font.systemFont(size * 0.24))
    const emoji = ui.kind === "on" ? "💡" : ui.kind === "off" ? "🕯️" : "⚡"
    dc.drawTextInRect(emoji, new Rect(0, c - size * 0.2, size, size * 0.3))
    if (cfg.group) {
      dc.setFont(Font.boldSystemFont(size * 0.085))
      dc.setTextColor(col(t.sub))
      dc.drawTextInRect(cfg.group, new Rect(0, c + size * 0.1, size, size * 0.12))
    }
  }
  if (snap) {
    // «зараз» — коротка риска поперек кільця (з темною обвідкою, щоб видно на будь-якому кольорі)
    const ang = (nowMin / 4 - 90) * Math.PI / 180, ca = Math.cos(ang), sa = Math.sin(ang)
    const r0 = rIn - stroke * 0.25, r1 = rOut + 1
    const bar = (hw) => {
      const p = new Path()
      p.addLines([
        new Point(c + r0 * ca - hw * sa, c + r0 * sa + hw * ca), new Point(c + r1 * ca - hw * sa, c + r1 * sa + hw * ca),
        new Point(c + r1 * ca + hw * sa, c + r1 * sa - hw * ca), new Point(c + r0 * ca + hw * sa, c + r0 * sa - hw * ca),
      ])
      p.closeSubpath()
      dc.addPath(p)
      dc.fillPath()
    }
    dc.setFillColor(new Color(t.card))
    bar(stroke * 0.26)
    dc.setFillColor(new Color(t.dot))
    bar(stroke * 0.14)
  }
  return dc.getImage()
}

function barImage(day, w, h, nowMin) {
  const t = T()
  const dc = newDc(w, h)
  const top = h * 0.14, full = h - top * 2
  for (const r of runs(day, nowMin)) {
    const x0 = w * r.from / 1440 + (r.from ? 1 : 0), x1 = w * r.to / 1440 - (r.to < 1440 ? 1 : 0)
    if (x1 - x0 < 0.5) continue
    const thin = r.st === 2 ? full * 0.2 : 0 // відключення — нижчі, видно і без кольору
    const hh = full - thin * 2, rad = Math.min(hh * 0.35, (x1 - x0) / 2)
    const p = new Path()
    p.addRoundedRect(new Rect(x0, top + thin, x1 - x0, hh), rad, rad)
    dc.addPath(p)
    dc.setFillColor(slotColor(r.st, r.past))
    dc.fillPath()
  }
  if (nowMin != null) {
    // «зараз» — біла риска з темною обвідкою, трохи вища за смугу
    const x = Math.min(w - 1.5, Math.max(1.5, w * nowMin / 1440))
    for (const [hw, c] of [[2.5, t.card], [1.2, t.dot]]) {
      const p = new Path()
      p.addRoundedRect(new Rect(x - hw, 0, hw * 2, h), hw, hw)
      dc.addPath(p)
      dc.setFillColor(new Color(c))
      dc.fillPath()
    }
  }
  return dc.getImage()
}

/** Скільки місця для вмісту в середньому/великому віджеті (ширина мінус поля). Ширину віджета iOS не каже — беремо з екрана, з запасом. */
function contentWidth() {
  try {
    const s = Device.screenSize()
    if (!Device.isPad()) return Math.max(262, Math.floor(Math.min(s.width, s.height) * 0.84) - 28)
  } catch (e) {}
  return 262
}

const DAY_NAMES = ["Нд", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб"]

function weekImage(st, now, w, h) {
  const t = T()
  const dc = newDc(w, h)
  const n = st.length
  const fs = w * 0.036, colW = w / n, barW = colW * 0.56, top = fs * 1.5, bottom = h - fs * 1.5, full = bottom - top
  st.forEach((d, i) => {
    const x0 = i * colW + (colW - barW) / 2
    const isToday = d.date === ymd(now)
    const bgp = new Path()
    bgp.addRoundedRect(new Rect(x0, top, barW, full), fs * 0.35, fs * 0.35)
    dc.addPath(bgp); dc.setFillColor(col(t.track)); dc.fillPath()
    let on = d.on, off = d.off, unk = d.unk
    if (!d.live) {
      const elapsed = isToday ? now.getHours() * 60 + now.getMinutes() : 1440
      if (d.planned == null) { on = 0; off = 0; unk = elapsed } else { off = d.planned; on = elapsed - d.planned; unk = 0 }
    }
    let y = bottom
    for (const [m, c, k] of [[off, new Color(t.red), 0.5], [on, new Color(t.green), 1], [unk, new Color(t.gray, 0.4), 1]]) {
      if (m <= 0) continue
      const hh = full * m / 1440
      const p = new Path()
      // частина «без світла» вужча — щоб у тонованому режимі iOS відрізнялась від «світло було»
      const rad = Math.min(fs * 0.35, hh / 2)
      p.addRoundedRect(new Rect(x0 + barW * (1 - k) / 2, y - hh, barW * k, Math.max(0.5, hh - 1.5)), rad, rad)
      dc.addPath(p); dc.setFillColor(c); dc.fillPath()
      y -= hh
    }
    dc.setTextAlignedCenter()
    if (on + off > 0) {
      dc.setFont(Font.boldSystemFont(fs)); dc.setTextColor(col(t.sub))
      dc.drawTextInRect(`${Math.round(on / 60)}г`, new Rect(x0 - 6, 0, barW + 12, top))
    }
    dc.setFont(isToday ? Font.boldSystemFont(fs) : Font.systemFont(fs))
    dc.setTextColor(isToday ? new Color(t.text) : col(t.muted))
    dc.drawTextInRect(DAY_NAMES[d.d0.getDay()], new Rect(x0 - 6, bottom + 2, barW + 12, h - bottom))
  })
  return dc.getImage()
}

function background(ui) {
  const t = T()
  const g = new LinearGradient()
  const tint = ui.kind === "on" ? t.bg.on : ui.kind === "off" ? t.bg.off : ui.emergency ? t.bg.warn : t.bg.unknown
  g.colors = [new Color(tint), new Color(t.bg.end)]
  g.locations = [0, 1]
  g.startPoint = new Point(0, 0)
  g.endPoint = new Point(1, 1)
  return g
}

function text(stack, s, font, color, lines) {
  const t = stack.addText(s)
  t.font = font
  t.textColor = color
  t.lineLimit = lines || 1
  t.minimumScaleFactor = 0.6
  return t
}

function chip(stack, ui, size) {
  const c = stack.addStack()
  c.setPadding(2, 7, 3, 7)
  c.cornerRadius = 8
  c.backgroundColor = ui.emergency ? new Color("#EF4444", 0.25) : app.look.light ? new Color("#000000", 0.08) : new Color("#FFFFFF", 0.1)
  if (ui.emergency) { c.borderColor = new Color("#F87171", 0.5); c.borderWidth = 1 }
  text(c, ui.chip.replace("Ще сьогодні: ", "Ще ").replace("Екстрені відключення", "Екстрені відкл."), Font.semiboldSystemFont(size), ui.emergency ? new Color(app.look.light ? "#B91C1C" : "#FFD4D4") : col(T().sub))
}

const compact = s => s.replace("Хоча за графіком немає до", "графік: немає до").replace("За графіком увімкнуть о", "увімкнуть о")
  .replace("Позапланово. Далі:", "далі:").replace("Відключення:", "відкл.").replace("Сьогодні без відключень", "без відключень").replace("Сьогодні більше без відключень", "більше без відкл.")

function topBlock(w, snap, ui, now, ringSize, titleSize, updated) {
  const t = T()
  const acc = accentOf(ui)
  const multi = app.profiles.length > 1
  const row = w.addStack()
  row.centerAlignContent()
  const ring = row.addImage(ringImage(snap, ui, now, 300))
  ring.imageSize = new Size(ringSize, ringSize)
  row.addSpacer(12)
  const c = row.addStack()
  c.layoutVertically()
  text(c, multi ? `${ui.title} · ${cfg.name}` : ui.title, Font.boldSystemFont(titleSize), new Color(t.text))
  text(c, [ui.sub, voltLabel(snap)].filter(Boolean).join(" · "), Font.systemFont(12), col(t.sub))
  c.addSpacer(4)
  text(c, ui.next, Font.semiboldSystemFont(13), ui.offSchedule ? new Color(t.amber) : acc)
  c.addSpacer(6)
  // плашка ліворуч, час оновлення праворуч (жовтий із «!», якщо щось не завантажилось)
  const last = c.addStack()
  last.centerAlignContent()
  chip(last, ui, 11)
  last.addSpacer()
  text(last, updated, Font.systemFont(11), (snap.errors || []).length ? new Color(t.amber) : col(t.faint))
}

function buildWidget(snap, family) {
  const now = new Date()
  const t = T()
  const w = new ListWidget()
  if (!cfg.group && !cfg.channel) {
    w.backgroundGradient = background({ kind: "unknown" })
    text(w, "⚡ Світло", Font.boldSystemFont(18), new Color(t.text))
    w.addSpacer(4)
    text(w, "Відкрий скрипт у Scriptable, щоб вибрати адресу", Font.systemFont(13), col(t.sub), 3)
    return w
  }
  const ui = uiState(snap, now)
  const acc = accentOf(ui)
  const icon = ui.kind === "on" ? "💡" : ui.kind === "off" ? "🕯️" : "⚡"

  if (family === "accessoryRectangular") {
    text(w, `${icon} ${ui.title}`, Font.boldSystemFont(14), Color.white())
    text(w, ui.countdown ? `${timerText(ui.countdown.m)} ${ui.countdown.label}` : ui.sub, Font.systemFont(12), Color.white())
    text(w, ui.emergency ? "⚠ Екстрені" : ui.next, Font.systemFont(12), Color.white())
    return w
  }
  if (family === "accessoryInline") {
    text(w, `${icon} ${ui.title}${ui.countdown ? " · " + timerText(ui.countdown.m) + " " + ui.countdown.label : ""}`, Font.systemFont(12), Color.white())
    return w
  }
  if (family === "accessoryCircular") {
    const img = w.addImage(ringImage(snap, ui, now, 120))
    img.centerAlignImage()
    return w
  }

  w.backgroundGradient = background(ui)
  const f = snap.fetchedAt ? new Date(snap.fetchedAt) : null
  const updated = (f ? "⟳ " + fmtTime(f, now) : "⟳") + ((snap.errors || []).length ? " !" : "")

  if (family === "small") {
    w.setPadding(12, 12, 10, 12)
    const top = w.addStack()
    top.centerAlignContent()
    const ring = top.addImage(ringImage(snap, ui, now, 180))
    ring.imageSize = new Size(62, 62)
    top.addSpacer()
    w.addSpacer(6)
    text(w, app.profiles.length > 1 ? `${ui.title} · ${cfg.name}` : ui.title, Font.boldSystemFont(17), new Color(t.text))
    text(w, ui.countdown ? `${timerText(ui.countdown.m)} ${ui.countdown.label}` : compact(ui.next), Font.semiboldSystemFont(13), ui.offSchedule ? new Color(t.amber) : acc)
    // у малому напругу показуємо лише коли вона не в нормі
    const vs = snap.volt && voltState(snap.volt.v) !== "ok" ? voltLabel(snap) : null
    text(w, ui.emergency ? ui.chip : [vs, ui.sub].filter(Boolean).join(" · "), Font.systemFont(11), ui.emergency ? new Color(t.amber) : col(t.sub), 2)
  } else if (family === "large" || family === "extraLarge") {
    w.setPadding(14, 14, 12, 14)
    topBlock(w, snap, ui, now, 110, 23, updated)
    w.addSpacer(12)
    const cw = contentWidth()
    for (const [label, day, dimBefore] of [
      ["Сьогодні", snap.today && snap.today.date === ymd(now) ? snap.today : null, now.getHours() * 60 + now.getMinutes()],
      ["Завтра", tomorrowOf(snap, now), null],
    ]) {
      const r = w.addStack()
      r.centerAlignContent()
      const l = r.addStack()
      l.size = new Size(62, 0)
      text(l, label, Font.semiboldSystemFont(11), col(t.sub))
      if (day && (day.ranges.length || day.status === "ScheduleApplies")) {
        const b = r.addImage(barImage(day, cw - 62, 15, dimBefore))
        b.imageSize = new Size(cw - 62, 15)
      } else text(r, day && day.status === "EmergencyShutdowns" ? "екстрені відключення" : "графік ще не опубліковано", Font.systemFont(11), col(t.faint))
      r.addSpacer()
      w.addSpacer(6)
    }
    const hist = readJson(cachePath(cfg.id), {})
    const st = dayStats(snap.events || hist.events, snap.schedHist || hist.schedHist, now, 7, !!cfg.channel)
    w.addSpacer(6)
    text(w, weekTitle(st), Font.semiboldSystemFont(12), col(t.muted))
    w.addSpacer(6)
    // стовпчики заповнюють решту висоти (великий віджет майже квадратний)
    const wh = Math.min(150, Math.max(80, Math.round((cw + 28) * 1.04 - 212)))
    const wi = w.addImage(weekImage(st, now, cw * 2, wh * 2))
    wi.imageSize = new Size(cw, wh)
    wi.centerAlignImage()
    w.addSpacer()
  } else {
    w.setPadding(12, 14, 10, 14)
    topBlock(w, snap, ui, now, 88, 21, updated)
    w.addSpacer()
    // Сьогодні / Завтра на всю ширину, години — між ними: читаються для обох смуг
    const bw = contentWidth() - 58
    const has = d => d && (d.ranges.length || d.status === "ScheduleApplies")
    const rows = [
      ["Сьогодні", snap.today && snap.today.date === ymd(now) ? snap.today : null, now.getHours() * 60 + now.getMinutes()],
      ["Завтра", tomorrowOf(snap, now), null],
    ]
    rows.forEach(([label, day, dimBefore], i) => {
      const r = w.addStack()
      r.centerAlignContent()
      const l = r.addStack()
      l.size = new Size(58, 0)
      text(l, label, Font.systemFont(11), col(t.muted))
      l.addSpacer()
      if (has(day)) {
        const b = r.addImage(barImage(day, bw, 10, dimBefore))
        b.imageSize = new Size(bw, 10)
      } else {
        text(r, day && day.status === "EmergencyShutdowns" ? "екстрені відключення" : "графік ще не опубліковано", Font.systemFont(11), col(t.faint))
      }
      r.addSpacer()
      if (i === 0 && rows.some(([, d]) => has(d))) {
        // 00 / 06 / 12 / 18 — кожна з початку своєї чверті доби
        const tr = w.addStack()
        tr.addSpacer(58)
        for (const h of ["00", "06", "12", "18"]) {
          const c = tr.addStack()
          c.size = new Size(bw / 4, 0)
          text(c, h, Font.systemFont(8), col(t.faint))
          c.addSpacer()
        }
        tr.addSpacer()
      } else if (i === 0) w.addSpacer(3)
    })
  }

  // наступне оновлення: частіше при екстрених і перед зміною за графіком
  let mins = ui.emergency ? 5 : 10
  if (ui.minsToBoundary != null) mins = Math.min(mins, Math.max(1, ui.minsToBoundary))
  w.refreshAfterDate = new Date(Date.now() + mins * 60000)
  return w
}

// ---------------------------------------------------------------- сповіщення

function notify(title, body, id) {
  const n = new Notification()
  n.title = title
  n.body = body
  if (id) n.identifier = id
  n.schedule()
}

/** Світло зникло/з'явилося, екстрені, графік на завтра/змінено, нагадування перед відключенням. */
async function notifications(snap, prev) {
  const now = new Date()
  const m = snap.marks
  const first = !m.init
  const N = app.notify
  const name = app.profiles.length > 1 ? cfg.name + " · " : ""

  if (cfg.channel && snap.powerOn != null && snap.since) {
    const key = `${snap.powerOn}|${snap.since}`
    if (m.power !== key) {
      const old = m.power
      m.power = key
      // повернулися до старішої події — це виправлення (пост видалили), а не новина
      const fixed = old && new Date(old.split("|")[1]) > new Date(snap.since)
      if (!first && old && !fixed && N.power && now - new Date(snap.since) < 3 * 3600000) {
        const oldAt = new Date(old.split("|")[1])
        const was = oldAt < new Date(snap.since) ? dur((new Date(snap.since) - oldAt) / 60000) : null
        notify(
          snap.powerOn ? `🟢 Світло з'явилося о ${fmtTime(new Date(snap.since), now)}` : `🔴 Світло зникло о ${fmtTime(new Date(snap.since), now)}`,
          name + [was ? (snap.powerOn ? `не було ${was}` : `було ${was}`) : null, uiState(snap, now).next].filter(Boolean).join(" · "),
          `svitlo-power-${cfg.id}`,
        )
      }
    }
  }

  // ключ «1|текст каналу»: новий пост (напр. «Аварійні ремонтні роботи») під час екстрених — теж сповіщення
  const em = isEmergency(snap)
  const emKey = em ? "1|" + (snap.notice || "") : "0"
  const oldKey = m.emerg === true ? "1|" : m.emerg === false || m.emerg == null ? "0" : String(m.emerg)
  if (emKey !== oldKey) {
    const oldEm = oldKey.startsWith("1")
    m.emerg = emKey
    if (em && (!oldEm || snap.notice) && !first && N.emerg) {
      const repair = /ремонтні роботи/i.test(snap.notice || "")
      notify(repair ? "⚠ Аварійні ремонтні роботи" : "⚠ Екстрені відключення",
        name + (snap.notice || snap.attention || "графік зараз не діє"), `svitlo-emerg-${cfg.id}`)
    }
  }

  for (const [day, label] of [[snap.today, "сьогодні"], [snap.tomorrow, "завтра"]]) {
    if (!day || !day.ranges.length) continue
    // джерело в ключі: графік з іншого джерела (Yasno не відповів → ДТЕК) — не «зміна графіка»
    const sig = `${day.source}|` + day.ranges.map(r => `${r.s}-${r.e}${r.p ? "?" : ""}`).join(",")
    const k = "sched_" + day.date
    if (m[k] === sig) continue
    const old = m[k]
    m[k] = sig
    if (first || !N.sched) continue
    const sameSource = old && old.includes("|") && old.split("|")[0] === day.source
    const title = !old && label === "завтра" ? "🗓 Графік на завтра" : sameSource ? `🗓 Графік на ${label} змінено` : null
    if (title) notify(title, `${name}гр. ${cfg.group}: ` + day.ranges.map(r => `${hhmm(r.s)}–${hhmm(r.e)}`).join(", "), `svitlo-sched-${cfg.id}`)
  }
  for (const k of Object.keys(m)) if (k.startsWith("sched_") && new Date(k.slice(6)) < addDays(now, -3)) delete m[k]

  // нагадування: заплановане сповіщення на (початок відключення − N хв); перезаписується щоразу
  const rid = `svitlo-remind-${cfg.id}`
  try { await Notification.removePending([rid]) } catch (e) {}
  if (N.remind && !(cfg.channel && snap.powerOn === false)) {
    const nowMin = now.getHours() * 60 + now.getMinutes()
    const r = absRanges(snap, now).find(x => !x.p && x.s > nowMin)
    if (r) {
      const at = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 0, r.s - N.remindMin)
      if (at > now) {
        const n = new Notification()
        n.title = `⚡ Через ${dur(N.remindMin)} відключення`
        n.body = `${name}${hhmm(r.s)}–${hhmm(r.e)} · заряди телефон і павербанк`
        n.identifier = rid
        n.setTriggerDate(at)
        n.schedule()
      }
    }
  }
  m.init = true
}

// ---------------------------------------------------------------- самооновлення

async function selfUpdate() {
  if (!UPDATE_BASE) return null
  try {
    const v = await get(`${UPDATE_BASE}/version.json`, true)
    if (!(v && v.ios > VERSION)) return null
    const code = await get(`${UPDATE_BASE}/svitlo.js`)
    if (!code.includes("const VERSION =")) return null
    const fmi = module.filename.includes("Mobile Documents") ? FileManager.iCloud() : FileManager.local()
    fmi.writeString(module.filename, code)
    return v.ios
  } catch (e) {
    return null
  }
}

// ---------------------------------------------------------------- налаштування (в застосунку)

async function ask(title, message, placeholder, value) {
  const a = new Alert()
  a.title = title
  if (message) a.message = message
  a.addTextField(placeholder || "", value || "")
  a.addAction("OK")
  a.addCancelAction("Скасувати")
  return (await a.presentAlert()) === -1 ? null : a.textFieldValue(0).trim()
}

async function choose(title, items, message) {
  const a = new Alert()
  a.title = title
  if (message) a.message = message
  items.forEach(i => a.addAction(i))
  a.addCancelAction("Скасувати")
  const i = await a.presentSheet()
  return i === -1 ? null : i
}

async function info(msg) {
  const a = new Alert()
  a.message = msg
  a.addAction("OK")
  await a.presentAlert()
}

const YA = "https://app.yasno.ua/api/blackout-service/public/shutdowns/addresses/v2"

// Розумний пошук: Yasno шукає точний шматок своєї назви («бул. Шевченка Тараса»), тому «Тараса Шевченка»,
// «проспект Оболонський», «Шевченко», «Мар'яненка», «Быкова» без допомоги не знаходяться.
const SS = (() => {
  const TYPE = new Set(["вул", "вулиця", "вулица", "улица", "ул", "просп", "проспект", "пр", "пр-т", "прт", "бул", "бульв", "бульвар",
    "пров", "провулок", "переулок", "пер", "пл", "площа", "площадь", "наб", "набережна", "набережная", "шосе", "шоссе", "узвіз",
    "спуск", "туп", "тупик", "майдан", "алея", "аллея", "проїзд", "проезд", "м", "місто", "город", "с", "село", "смт", "селище", "посёлок"])
  const HINT = { просп: "просп", проспект: "просп", пр: "просп", "пр-т": "просп", прт: "просп", бул: "бул", бульв: "бул", бульвар: "бул",
    пров: "пров", провулок: "пров", переулок: "пров", пер: "пров", вул: "вул", вулиця: "вул", улица: "вул", ул: "вул", пл: "пл", площа: "пл", площадь: "пл" }
  const norm = s => s.toLowerCase().replace(/['ʼ`´]/g, "’").replace(/ы/g, "и").replace(/э/g, "е").replace(/ё/g, "е").replace(/ъ/g, "’")
  const tokens = q => norm(q).split(/[\s,.()]+/).filter(Boolean)
  const words = q => tokens(q).filter(t => !TYPE.has(t) && /\p{L}/u.test(t))
  const hint = q => { for (const t of tokens(q)) if (HINT[t]) return HINT[t]; return null }
  const stem = w => w.length >= 6 ? w.slice(0, -2) : w.length >= 4 ? w.slice(0, -1) : w
  const ua = s => s.replace(/([аеиоуяюєії])и/g, "$1ї").replace(/и/g, "і")
  function candidates(q) {
    const ws = words(q).sort((a, b) => b.length - a.length)
    if (!ws.length) return []
    const out = ws.slice(0, 2).map(stem)
    const main = stem(ws[0])
    out.push(ua(main))
    if (main.length >= 5) out.push(main.slice(1))
    return [...new Set(out.filter(c => c.length >= 3))]
  }
  function score(q, name) {
    const n = norm(name)
    const s = words(q).map(stem).filter(w => n.includes(w) || n.includes(ua(w)) || (w.length >= 5 && n.includes(w.slice(1)))).length * 2
    const h = hint(q)
    return s + (h && n.includes(h) ? 1 : 0)
  }
  function depth(q, name) {
    const n = norm(name)
    return words(q).reduce((acc, w) => acc + Math.max(...[w, ua(w)].map(v => { for (let k = v.length; k >= 1; k--) if (n.includes(v.slice(0, k))) return k; return 0 })), 0)
  }
  async function search(q, fetch) {
    const ws = words(q)
    if (!ws.length) return []
    const all = new Map()
    let ok = false, err = null
    const cs = candidates(q)
    for (let i = 0; i < cs.length; i++) {
      try { for (const it of await fetch(cs[i])) if (!all.has(it.id)) all.set(it.id, it); ok = true } catch (e) { err = e }
      const best = Math.max(0, ...[...all.values()].map(it => Math.floor(score(q, it.value) / 2)))
      if (i >= Math.min(ws.length, 2) - 1 && best >= ws.length) break
    }
    if (!ok && err) throw err
    const ranked = [...all.values()].sort((a, b) =>
      score(q, b.value) - score(q, a.value) || depth(q, b.value) - depth(q, a.value) || a.value.length - b.value.length)
    if (!ranked.length) return []
    const top = Math.floor(score(q, ranked[0].value) / 2)
    return top >= ws.length ? ranked.filter(it => Math.floor(score(q, it.value) / 2) >= ws.length) : ranked
  }
  return { search, candidates, score, words }
})()

// Будинки: Yasno віддає не більше 20 на запит і шукає за підрядком номера — збираємо повний список кількома запитами.
const HS = (() => {
  const CAP = 20
  const num = s => { const m = /^\D*(\d+)/.exec(s); return m ? +m[1] : 1e9 }
  const natural = (a, b) => num(a.value) - num(b.value) || a.value.length - b.value.length || a.value.localeCompare(b.value)
  const norm = s => s.toLowerCase().replace(/ /g, "").replace(/a/g, "а").replace(/b/g, "б")
  function rank(q, items) {
    const t = norm(q)
    const uniq = [...new Map(items.map(i => [i.id, i])).values()]
    if (!t) return uniq.sort(natural)
    const group = it => {
      const n = norm(it.value)
      if (n === t) return 0
      if (n.startsWith(t) && (n.length === t.length || !/\d/.test(n[t.length]))) return 1
      if (n.startsWith(t)) return 2
      if (n.includes(t)) return 3
      return 4
    }
    return uniq.filter(i => group(i) < 4).sort((a, b) => group(a) - group(b) || natural(a, b))
  }
  async function all(fetch) {
    const first = await fetch("")
    if (first.length < CAP) return first.sort(natural)
    const map = new Map(first.map(i => [i.id, i]))
    for (let d = 1; d <= 9; d++) { try { for (const i of await fetch(String(d))) if (!map.has(i.id)) map.set(i.id, i) } catch (e) {} }
    return [...map.values()].sort(natural)
  }
  async function search(q, known, fetch) {
    const t = q.trim()
    if (!t) return known
    let extra = []
    try { extra = await fetch(t) } catch (e) {}
    return rank(t, [...known, ...extra])
  }
  return { all, search }
})()

// Автозаповнення з каналу: адміни пишуть адресу й чергу в назві/описі («СвітлоБот ⚡ Бикова 4», «Соборна - Черга 4.1»).
// Для Києва адресу шукаємо в Yasno — тоді і назва вулиці, і група точні.
const CA = (() => {
  const GROUP_RES = [
    /(?:черга|черги|група|групи|(?:^|[^\p{L}])гр\.)(?:\s+відключень)?\s*[№#:]?\s*(\d{1,2})[.,](\d)(?!\d)/iu,
    /(?:^|[^\d])(\d{1,2})[.,](\d)\s*(?:черга|група)/iu,
  ]
  const groupIn = s => { for (const re of GROUP_RES) { const m = re.exec(s); if (m) return `${m[1]}.${m[2]}` } return null }
  const BOT = /світло\s*бот|svitlo\s*bot|светло\s*бот|^\s*(?:світло|свет|світ)(?:\s+(?:на|в|у))?(?=\s)/giu
  const HOUSE = /^(.*?\p{L}{3,}.*?)[\s,]+(?:буд\.?|будинок|№)?\s*(\d{1,4}(?:\s?[а-яіїєґa-z](?!\p{L}))?(?:\s?[/-]\s?\d{1,3}[а-яіїєґa-z]?)?)$/iu
  const description = html => { const m = /<meta property="og:description" content="([^"]*)"/.exec(html); return m ? htmlToText(m[1]) : "" }
  function hint(title, desc) {
    const group = groupIn(title) || groupIn(desc)
    let s = title
    for (const re of GROUP_RES) s = s.replace(new RegExp(re.source, "giu"), " ")
    s = s.replace(BOT, " ").replace(/[^\p{L}\p{N}\s.,'’ʼ/\-–—|]/gu, " ")
    const parts = s.split(/\s[-–—]\s|\|/).filter(p => !/черг|груп/iu.test(p))
    const t = parts.join(" ").replace(/\s+/g, " ").trim().replace(/^[,.\- ]+|[,.\- ]+$/g, "")
    const m = HOUSE.exec(t)
    const street = m ? m[1].trim().replace(/^[,. ]+|[,. ]+$/g, "") : null
    const ok = street && SS.words(street).length > 0
    return { group, street: ok ? street : null, house: ok ? m[2].replace(/ /g, "") : null, region: guessRegion(`${title}\n${desc}`) }
  }
  const hn = s => s.toLowerCase().replace(/ /g, "").replace(/a/g, "а").replace(/b/g, "б").replace(/-/g, "/")
  async function lookupKyiv(street, house) {
    const ws = SS.words(street).length
    if (!ws) return null
    const streets = (await SS.search(street, c => get(`${YA}/streets?regionId=25&dsoId=902&query=${encodeURIComponent(c)}`, true)))
      .filter(s => Math.floor(SS.score(street, s.value) / 2) >= ws).slice(0, 6)
    const hits = []
    for (const s of streets) {
      let hs = []
      try { hs = await get(`${YA}/houses?regionId=25&streetId=${s.id}&dsoId=902&query=${encodeURIComponent(house)}`, true) } catch (e) {}
      const h = hs.find(x => hn(x.value) === hn(house))
      if (h) hits.push([s, h])
    }
    if (hits.length !== 1) return null
    const [s, h] = hits[0]
    const g = await get(`${YA}/group?regionId=25&streetId=${s.id}&houseId=${h.id}&dsoId=902`, true)
    return { address: `${s.value}, ${h.value}`, group: `${g.group}.${g.subgroup}` }
  }
  async function detect(html, msgs, regionKey) {
    const h = hint(channelTitle(html), description(html))
    const posts = msgs.map(m => m.text).join("\n")
    const known = regionKey || h.region || regionOfAddress(posts)
    const reg = known || guessRegion(posts)
    let group = h.group, address = null, yasno = false
    if (h.street && h.house && (!reg || reg === "kyiv" || (!known && reg === "kyiv-region"))) {
      // область лише з новин каналу — ще не доказ: віримо Києву, якщо збіглася й група
      try { const r = await lookupKyiv(h.street, h.house); if (r && (reg !== "kyiv-region" || r.group === tgGroup(msgs))) { address = r.address; group = r.group; yasno = true } } catch (e) {}
    }
    if (!group) group = tgGroup(msgs)
    if (!group && !address) return null
    return { group: group && group.replace(",", "."), address, region: yasno ? "kyiv" : reg || regionOfGroup(group), yasno }
  }
  /** До версії 21 новина «Київ та Київська область: екстрені…» робила київський будинок обласним, і графік був чужий. */
  async function kyivNotRegion(html, msgs, group, lookup) {
    const posts = msgs.map(m => m.text).join("\n")
    const own = regionOfAddress(posts)
    if (own === "kyiv" || regionOfGroup(group)) return { address: null }
    if (!lookup || own || guessRegion(posts) === "kyiv-region") return null
    const f = await detect(html, msgs, null)
    return f && f.yasno && f.group === group ? f : null
  }
  return { hint, detect, groupIn, kyivNotRegion }
})()

/** Після збереження каналу: адреса й група з каналу. Порожній профіль — одразу, інакше питаємо. */
async function autoFromChannel(before) {
  let found = null
  try {
    const html = await get(`https://t.me/s/${cfg.channel}`)
    found = await CA.detect(html, parseTelegram(html), cfg.regionKey)
  } catch (e) { return }
  if (!found) return
  const newAddr = found.address && found.address !== before.address ? found.address : null
  const newGroup = found.group && found.group !== before.group ? found.group : null
  if (!newAddr && !newGroup) return
  const what = [newAddr && `адреса: ${newAddr}`, newGroup && `група: ${newGroup}${found.yasno ? " (Yasno)" : ""}`].filter(Boolean).join("\n")
  const conflict = (newAddr && before.address) || (newGroup && before.group)
  if (conflict) {
    const now = [before.address, before.group && `група ${before.group}`].filter(Boolean).join(", ")
    const i = await choose("Знайшов у каналі", ["Застосувати", "Залишити як є"], `${what}\n\nЗараз у «${cfg.name}»: ${now}`)
    if (i !== 0) return
  }
  const reg = regionByKey(found.region)
  if (reg && (reg.key !== cfg.regionKey || newAddr)) {
    cfg.regionKey = reg.key
    if (reg.yasno) { cfg.region = reg.yasno; cfg.dso = reg.dso }
  }
  if (newAddr) cfg.address = newAddr
  if (newGroup) cfg.group = newGroup
  saveCfg()
  if (!conflict) await info(`З каналу —\n${what}`)
}

async function pickAddress() {
  const i = await choose(`Де «${cfg.name}»?`, REGIONS.map(r => r.yasno ? `${r.title} · пошук за адресою` : r.title))
  if (i == null) return
  const reg = REGIONS[i]
  cfg.regionKey = reg.key
  cfg.address = ""
  if (reg.yasno) {
    cfg.region = reg.yasno
    let dso = reg.dso
    let cityId = null, cityName = null
    if (reg.key === "dnipro") {
      const d = await choose("Оператор мережі", ["ДнЕМ (більшість адрес)", "ЦЕК"])
      if (d == null) return
      dso = d === 0 ? 301 : 303
      const q = await ask("Населений пункт", null, "напр. Дніпро")
      if (!q) return
      if (!SS.candidates(q).length) return info("Введи хоча б 3 літери назви")
      const cities = await SS.search(q, c => get(`${YA}/cities?regionId=${reg.yasno}&dsoId=${dso}&query=${encodeURIComponent(c)}`, true))
      if (!cities.length) return info(`Не знайдено «${q}». Спробуй коротше або українською`)
      const ci = await choose("Населений пункт", cities.slice(0, 40).map(c => c.value))
      if (ci == null) return
      cityId = cities[ci].id; cityName = cities[ci].value
    }
    cfg.dso = dso
    const sq = await ask("Вулиця", null, "напр. Шевченка, Бикова, Оболонський")
    if (!sq) return
    if (!SS.candidates(sq).length) return info("Введи хоча б 3 літери назви вулиці")
    const city = cityId ? `&cityId=${cityId}` : ""
    const streets = await SS.search(sq, c => get(`${YA}/streets?regionId=${reg.yasno}${city}&dsoId=${dso}&query=${encodeURIComponent(c)}`, true))
    if (!streets.length) return info(`Не знайдено «${sq}». Спробуй лише прізвище чи головне слово, українською (напр. «Бикова»)`)
    const si = await choose("Вулиця", streets.slice(0, 40).map(s => s.value))
    if (si == null) return
    const hFetch = q => get(`${YA}/houses?regionId=${reg.yasno}${city}&streetId=${streets[si].id}&dsoId=${dso}&query=${encodeURIComponent(q)}`, true)
    const hq = await ask("Номер будинку", `${streets[si].value}\nПорожньо — показати всі будинки.`, "напр. 21", "")
    if (hq == null) return
    const known = await HS.all(hFetch)
    const houses = await HS.search(hq, known, hFetch)
    if (!houses.length) return info(hq ? `Номера «${hq}» немає. Перевір номер або спробуй без літери/корпусу` : "Будинків не знайдено")
    // точний збіг — без зайвого списку
    const exact = hq && houses[0].value.toLowerCase().replace(/ /g, "") === hq.toLowerCase().replace(/ /g, "")
    const hi = exact ? 0 : await choose(`Будинок (${houses.length})`, houses.slice(0, 120).map(h => h.value))
    if (hi == null) return
    const g = await get(`${YA}/group?regionId=${reg.yasno}${city}&streetId=${streets[si].id}&houseId=${houses[hi].id}&dsoId=${dso}`, true)
    cfg.group = `${g.group}.${g.subgroup}`
    cfg.address = [cityName, `${streets[si].value}, ${houses[hi].value}`].filter(Boolean).join(", ")
    saveCfg()
    return info(`Твоя група: ${cfg.group}`)
  }
  if (reg.key === "other") {
    saveCfg()
    const o = await choose("Інша область",
      ["Відкрити карту СвітлоБота", "Вставити канал"],
      "Тут усе береться з каналу СвітлоБота: чи є світло, наступне відключення, графік. Знайди свій будинок на карті й скопіюй посилання на його Telegram-канал.")
    if (o === 0) Safari.open("https://svitlobot.in.ua/map")
    if (o === 1) await setChannel()
    return
  }
  saveCfg()
  const o = await choose(reg.title, ["Ввести групу", "Відкрити сайт обленерго"],
    "Пошуку за адресою тут немає. Дізнайся свою чергу на сайті обленерго (або встав канал СвітлоБота — група визначиться сама).")
  if (o === 0) await setGroup()
  if (o === 1) Safari.open(reg.lookup)
}

async function setGroup() {
  const g = await ask("Група (черга)", null, "напр. 1.1", cfg.group)
  if (g == null) return
  cfg.group = g.replace(",", ".")
  if (!cfg.regionKey) {
    const i = await choose("Область", REGIONS.map(r => r.title))
    if (i != null) { cfg.regionKey = REGIONS[i].key; if (REGIONS[i].yasno) { cfg.region = REGIONS[i].yasno; cfg.dso = REGIONS[i].dso } }
  }
  saveCfg()
}

async function setChannel() {
  const c = await ask("Канал СвітлоБота", "Посилання на Telegram-канал будинку з карти svitlobot.in.ua/map. Порожньо — без каналу.", "t.me/svitlobot_…", cfg.channel)
  if (c == null) return
  cfg.channel = c.replace(/^https?:\/\//, "").replace(/^t\.me\/(s\/)?/, "").replace(/^@/, "").replace(/\/$/, "")
  cfg.channelTitle = ""
  saveCfg()
  const p = readJson(cachePath(cfg.id), {})
  delete p.backfilled; p.events = []; p.powerOn = null; p.since = null
  if (p.marks) delete p.marks.power // новий канал — без сповіщення про його останню подію
  writeJson(cachePath(cfg.id), p)
  if (cfg.channel) await autoFromChannel({ address: cfg.address, group: cfg.group })
}

async function profilesMenu() {
  const items = app.profiles.map(p => (p.id === cfg.id ? "✓ " : "") + p.name)
  items.push("＋ Додати адресу", `✏ Перейменувати «${cfg.name}»`)
  if (cfg.id !== 0) items.push(`🗑 Видалити «${cfg.name}»`)
  const i = await choose("Адреси", items, "Щоб віджет показував певну адресу: довге натискання на віджет → Редагувати → Parameter → назва адреси.")
  if (i == null) return
  if (i < app.profiles.length) { cfg = app.profiles[i]; app.current = cfg.id; saveApp(); return }
  const k = i - app.profiles.length
  if (k === 0) {
    const name = await ask("Нова адреса", null, "напр. Батьки, Робота")
    if (!name) return
    const id = Math.max(...app.profiles.map(p => p.id)) + 1
    cfg = Object.assign({ id, name }, PROFILE_DEFAULTS)
    app.profiles.push(cfg); app.current = id; saveApp()
    await pickAddress()
  } else if (k === 1) {
    const name = await ask("Назва адреси", null, "напр. Дім", cfg.name)
    if (name) { cfg.name = name; saveApp() }
  } else if (k === 2) {
    app.profiles = app.profiles.filter(p => p.id !== cfg.id)
    cfg = app.profiles[0]; app.current = cfg.id; saveApp()
  }
}

async function notifyMenu() {
  while (true) {
    const N = app.notify
    const on = v => v ? "✓" : "✗"
    const i = await choose("Сповіщення", [
      `${on(N.power)} Світло зникло / з'явилося`,
      `${on(N.remind)} Нагадування перед відключенням`,
      `Нагадувати за ${N.remindMin} хв`,
      `${on(N.sched)} Графік на завтра і зміни`,
      `${on(N.emerg)} Екстрені відключення`,
    ], "iPhone оновлює віджет раз на кілька хвилин, тому «світло зникло» може прийти із затримкою. Нагадування перед відключенням приходять точно вчасно.")
    if (i == null) return
    if (i === 0) N.power = !N.power
    if (i === 1) N.remind = !N.remind
    if (i === 2) { const o = [10, 15, 30, 60]; const j = await choose("Нагадати за…", o.map(x => `${x} хв`)); if (j != null) N.remindMin = o[j] }
    if (i === 3) N.sched = !N.sched
    if (i === 4) N.emerg = !N.emerg
    saveApp()
  }
}

async function lookMenu() {
  while (true) {
    const i = await choose("Вигляд віджета", [
      app.look.light ? "☀ Світла тема → темна" : "🌙 Темна тема → світла",
      `${app.look.timer ? "✓" : "✗"} Таймер у центрі кола`,
    ])
    if (i == null) return
    if (i === 0) app.look.light = !app.look.light
    if (i === 1) app.look.timer = !app.look.timer
    saveApp()
  }
}

async function showStats() {
  const now = new Date()
  const c = readJson(cachePath(cfg.id), {})
  const st = dayStats(c.events, c.schedHist, now, 7, !!cfg.channel)
  const lines = st.map(d => {
    const name = DAY_NAMES[d.d0.getDay()]
    if (d.live) return `${name}: світло ${dur(d.on)}, без світла ${dur(d.off)}` + (d.unk > 60 ? ` (невідомо ${dur(d.unk)})` : "")
    return `${name}: за графіком без світла ${d.planned == null ? "—" : dur(d.planned)}`
  })
  await info(`${weekTitle(st)}\n\n${lines.join("\n")}`)
}

// ---------------------------------------------------------------- поділитися і нюанси

const PAGE = UPDATE_REPO.includes("/") && !UPDATE_REPO.startsWith("__") ? `https://github.com/${UPDATE_REPO}` : null

function shareAndroid() {
  return "⚡ Світло — віджет відключень світла (Android)\n\n" +
    (UPDATE_BASE ? `1. Завантаж і встанови APK: ${UPDATE_BASE}/Svitlo.apk\n` : "1. Попроси в мене APK і встанови.\n") +
    "Android попередить — це нормально для застосунків не з Play Маркету:\n" +
    "• якщо Chrome не дає скачати: ⋮ → «Завантаження» → «Все одно завантажити» (або інший браузер);\n" +
    "• Play Захист: «Детальніше» → «Все одно встановити» (вимикати його не треба).\n" +
    "2. Відкрий → «Вибрати область і адресу».\n3. «Додати віджет на екран».\n" +
    "4. Для миттєвих оновлень — «Увімкнути миттєві оновлення». Якщо пише «Обмежене налаштування»: Налаштування → Застосунки → Світло віджет → ⋮ → «Дозволити обмежені налаштування».\n" +
    "5. На vivo/Xiaomi/Samsung дозволь автозапуск і роботу у фоні.\n\nНові версії приходять самі." +
    (PAGE ? `\nЧому Android сварится і все докладно: ${PAGE}` : "")
}

function shareIphone() {
  const inst = UPDATE_BASE
    ? `const c=await new Request("${UPDATE_BASE}/svitlo.js").loadString()\n` +
      `const f=module.filename.includes("Mobile Documents")?FileManager.iCloud():FileManager.local()\n` +
      `f.writeString(module.filename.replace(/[^/]+$/,"Світло.js"),c)\n` +
      `const a=new Alert();a.message="Готово! Відкрий скрипт «Світло»";a.addAction("OK");await a.presentAlert()`
    : null
  return "⚡ Світло — віджет відключень світла для iPhone\n\n" +
    "Apple не дозволяє ставити застосунки не з App Store, тому віджет працює через безкоштовний застосунок Scriptable.\n\n" +
    "1. Встанови Scriptable: https://apps.apple.com/app/scriptable/id1405459188\n" +
    (inst
      ? `2. Відкрий Scriptable → «＋» (новий скрипт), встав код нижче і натисни ▶:\n\n${inst}\n\n3. З'явиться скрипт «Світло» — запусти його і вибери адресу (той скрипт-установлювач можна видалити).\n`
      : "2. Попроси в мене текст скрипта, встав у новий скрипт Scriptable («＋») і назви «Світло».\n3. Запусти ▶ і вибери адресу.\n") +
    "4. Довге натискання на робочий стіл → «＋» → Scriptable → віджет → натисни на нього → Script: «Світло».\n" +
    "5. Дозволь сповіщення: Налаштування → Сповіщення → Scriptable.\n\n" +
    "Нюанси: iPhone сам вирішує, коли оновлювати віджет (зазвичай раз на 5–15 хв), тож миттєвих оновлень, як на Android, немає. Нагадування перед відключенням приходять вчасно. Скрипт оновлюється сам." +
    (PAGE ? `\nДокладно: ${PAGE}` : "")
}

function shareGroup() {
  return "⚡ Світло — віджет відключень світла\n" +
    "Чи є світло, графік вашої черги, екстрені відключення, нагадування перед відключенням.\n\n" +
    (UPDATE_BASE ? `🤖 Android: ${UPDATE_BASE}/Svitlo.apk → «Вибрати область і адресу» → «Додати віджет».\n` : "🤖 Android: попроси APK → «Вибрати область і адресу» → «Додати віджет».\n") +
    "Chrome чи Play Захист сваряться, бо застосунок не з Маркету — «Детальніше» → «Все одно встановити».\n\n" +
    (PAGE ? `🍏 iPhone (через Scriptable): ${PAGE}#-iphone\n❓ Нюанси й питання: ${PAGE}` : "🍏 iPhone — через безкоштовний Scriptable, пиши мені.")
}

async function shareMenu() {
  const opts = ["🤖 Другу з Android", "🍏 Другу з iPhone", "👥 Пост у групу (Android + iPhone)"]
  if (PAGE) opts.push("🔗 Лише посилання")
  const i = await choose("Кому надіслати?", opts)
  if (i == null) return
  const text = i === 0 ? shareAndroid() : i === 1 ? shareIphone() : i === 2 ? shareGroup()
    : `⚡ Світло — віджет відключень світла для Android та iPhone: ${PAGE}`
  await ShareSheet.present([text])
}

const IOS_FAQ = [
  "⏱ Чому віджет оновлюється не миттєво?",
  "iOS сама вирішує, коли оновлювати віджети, щоб берегти батарею — зазвичай раз на 5–15 хв, інколи рідше. Скрипт просить частіше перед зміною за графіком і під час екстрених, але останнє слово за iOS. Відкрий Scriptable або тапни по віджету — оновиться одразу.",
  "",
  "🔔 Сповіщення не приходять",
  "Налаштування → Сповіщення → Scriptable → дозволити. «Світло зникло/з'явилося» приходить, коли віджет оновився, тобто може запізнюватися; нагадування перед відключенням плануються заздалегідь і приходять вчасно.",
  "",
  "🍏 Чому не окремий застосунок?",
  "Apple дозволяє ставити застосунки лише з App Store. Scriptable — безкоштовний застосунок з App Store, який запускає наш скрипт і малює віджет.",
  "",
  "🏠 Кілька адрес",
  "«Адреси» → «Додати адресу». Потім довге натискання на віджет → «Редагувати віджет» → Parameter: назва адреси (напр. «Батьки»).",
  "",
  "📶 Звідки дані",
  "Telegram-канал СвітлоБота (t.me), Yasno, ДТЕК і Чернігівобленерго (відкритий архів outage-data-ua на GitHub), Львівобленерго. Жодних акаунтів і збору даних: усе зберігається в Scriptable на телефоні.",
  "",
  "❔ «Невідомо» або «Можливі відключення»",
  "Немає каналу СвітлоБота, а графік зараз не діє. Додай канал свого будинку з карти svitlobot.in.ua/map.",
].join("\n")

// «Написати автору»: Telegram автора, а опис проблеми — у буфер, щоб лише вставити в чат
const AUTHOR_TG = "rx8_n"
function writeAuthor(problem) {
  Pasteboard.copy(`Світло (iPhone) ${VERSION}` + (problem ? "\n\n" + problem : ""))
  Safari.open(`https://t.me/${AUTHOR_TG}`)
}

async function menu() {
  const upd = await selfUpdate()
  if (upd) await info(`Скрипт оновлено до версії ${upd}. Запусти його ще раз.`)
  // на віджеті «!» — одразу пояснюємо, що не так
  const problems = problemsText(readJson(cachePath(cfg.id), null), new Date())
  const pick = problems ? await choose("Що не так", ["Повторити", "✈ Написати автору", "Далі"], problems) : null
  if (pick === 1) writeAuthor(problems)
  if (pick === 0) {
    const { snap, prev } = await refresh()
    try { await notifications(snap, prev) } catch (e) {}
    writeJson(cachePath(cfg.id), snap)
    await info(problemsText(snap, new Date()) || "Готово, усе оновилося ✓")
  }
  while (true) {
    const reg = regionByKey(cfg.regionKey)
    const msg = [
      `📍 ${cfg.name}: ` + (cfg.address || (reg ? reg.title : "адресу не вибрано")),
      cfg.group ? `Група ${cfg.group}` : null,
      cfg.channel ? `Канал: ${cfg.channelTitle || cfg.channel}` : "Без каналу СвітлоБота (світло за графіком)",
      `Версія ${VERSION}`,
    ].filter(Boolean).join("\n")
    const i = await choose("⚡ Світло", [
      "Показати віджет",
      "Вибрати область і адресу",
      "Ввести групу вручну",
      "Канал СвітлоБота (живий статус)",
      `Адреси (${app.profiles.length})`,
      "Статистика за тиждень",
      "Сповіщення",
      "Вигляд віджета",
      "Карта СвітлоБота",
      "Поділитися з другом (Android / iPhone)",
      "Нюанси й питання",
      "✈ Написати автору (@rx8_n)",
      "⚠ Екстрені й напруга: перевірити зараз",
    ], msg)
    if (i == null) return
    try {
      if (i === 0) {
        const { snap, prev } = await refresh()
        await notifications(snap, prev)
        writeJson(cachePath(cfg.id), snap)
        const sz = await choose("Розмір", ["Малий", "Середній", "Великий"])
        if (sz === 0) await buildWidget(snap, "small").presentSmall()
        if (sz === 1) await buildWidget(snap, "medium").presentMedium()
        if (sz === 2) await buildWidget(snap, "large").presentLarge()
      }
      if (i === 1) await pickAddress()
      if (i === 2) await setGroup()
      if (i === 3) await setChannel()
      if (i === 4) await profilesMenu()
      if (i === 5) await showStats()
      if (i === 6) await notifyMenu()
      if (i === 7) await lookMenu()
      if (i === 8) Safari.open("https://svitlobot.in.ua/map")
      if (i === 9) await shareMenu()
      if (i === 10) await info(IOS_FAQ)
      if (i === 11) writeAuthor(problemsText(readJson(cachePath(cfg.id), null), new Date()))
      if (i === 12) {
        const { snap, prev } = await refresh()
        await notifications(snap, prev)
        writeJson(cachePath(cfg.id), snap)
        await info(emergencyCheck(snap, new Date(), reg && reg.dtek ? dtekLabel(reg) : null))
      }
    } catch (e) {
      await info("Помилка: " + e)
    }
  }
}

// ---------------------------------------------------------------- запуск

if (config.runsInWidget) {
  cfg = profileFromParam(args.widgetParameter) || cfg
  const { snap, prev } = await refresh()
  try { await notifications(snap, prev) } catch (e) {}
  if (Date.now() - (snap.lastUpdateCheck || 0) > 12 * 3600000) {
    snap.lastUpdateCheck = Date.now()
    await selfUpdate()
  }
  writeJson(cachePath(cfg.id), snap)
  Script.setWidget(buildWidget(snap, config.widgetFamily))
} else {
  await menu()
}
Script.complete()
