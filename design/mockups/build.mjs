// Writes kolam.html, dabba.html and meter.html. All names and amounts are made up.
import fs from "node:fs";
import { fileURLToPath } from "node:url";
const here = fileURLToPath(new URL(".", import.meta.url));

const DAYS = [12486, 312, 0, 1240.5, 865, 1420, 96, 540, 0, 274, 688, 1935, 760, 118, 405, 0, 352, 1799, 1104, 640, 0, 231, 478, 2020, 552, 260];
const TODAY = 26, FIRST = 1, LENGTH = 31; // December 2026 starts on a Tuesday.
const TOTAL = ["28,575", ".50"];
const CATS = ["Groceries", "Eating out", "Transport", "Chai", "Shopping", "Utilities", "Housing", "Healthcare", "Education", "Family", "Pets", "Other"];
if (DAYS.reduce((a, b) => a + b) !== 28575.5) throw new Error("the days must add up to the total");

const status = `<div class="ac-status"><span>8:42</span><span class="ac-right"><svg width="16" height="12"><path d="M8 11 1 3a10 10 0 0 1 14 0Z"/></svg><svg width="13" height="12"><path d="M12 0v12H0Z"/></svg><svg width="9" height="14"><path d="M3 0h3v1.500h2A1 1 0 0 1 9 2.500V13a1 1 0 0 1-1 1H1a1 1 0 0 1-1-1V2.500a1 1 0 0 1 1-1h2Z"/></svg></span></div><div class="ac-island"></div><div class="ac-home"></div>`;
const more = `<button class="icon-btn" aria-label="More"><svg width="24" height="24" fill="currentColor"><circle cx="12" cy="5" r="2"/><circle cx="12" cy="12" r="2"/><circle cx="12" cy="19" r="2"/></svg></button>`;
const chev = `<svg width="20" height="20" fill="none" stroke="currentColor" stroke-width="2.200" stroke-linecap="round" stroke-linejoin="round" style="vertical-align:-3px;margin-left:4px"><path d="m5 8 5 5 5-5"/></svg>`;
const back = `<svg width="28" height="24" viewBox="0 0 28 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-label="Delete"><path d="M9 4h15v16H9L3 12ZM13 9l6 6m0-6-6 6"/></svg>`;
const keys = `<div class="keys n">${[1, 2, 3, 4, 5, 6, 7, 8, 9, ".", 0, back].map((k) => `<button>${k}</button>`).join("")}</div>`;
const behind = `<div class="behind" data-behind><span>Payment successful</span><b>₹140.00</b><span>Sri Annapurna Tiffin Room</span></div><div class="scrim"></div>`;
const top = `<div class="top"><button class="month grow" style="height:48px">December${chev}</button>${more}</div>`;
const due = `<div class="line due"><div class="grow">Broadband<div class="sub">Due today, ₹799</div></div><button class="small-btn">Skip</button><button class="small-btn">Add</button></div>`;
const line = (name, sub, value, cls = "") => `<div class="line"><div class="grow">${name}<div class="sub">${sub}</div></div><div class="v n ${cls}">${value}</div></div>`;
const entries = `<div class="h">Today</div>${line("Vegetables", "Groceries", "₹186.00")}${line("Auto to station", "Transport", "₹74.00")}<div class="h">Yesterday</div>${line("Dosa and filter coffee", "Eating out", "₹240.00")}`;
const screen = (dir, view, mode, inner) => `<section class="screen ${dir} is-${view}" data-mode="${mode}" data-name="${dir}-${view}-${mode}">${inner}${status}</section>`;
const page = (dir, home, entry) => fs.writeFileSync(here + dir + ".html", `<!doctype html><html lang="en"><head><meta charset="utf-8"><title>${dir}</title><link rel="stylesheet" href="kit.css"></head><body>${["light", "dark"].flatMap((m) => [screen(dir, "entry", m, entry(m)), screen(dir, "home", m, home(m))]).join("\n").replaceAll("₹", "<i>₹</i>")}</body></html>`);
const rand = (seed) => () => (seed = (seed * 16807) % 2147483647) / 2147483647;

// ---- Kolam. One dot a day. Days with expenses are looped, and neighbours join into one line.
function kolam(size, cols, rows, spend) {
  const on = (c, r) => c >= 0 && r >= 0 && c < cols && r < rows && (spend(c, r) > 0 || spend(c, r) === "today");
  const h = size / 2; let lines = "", dots = "";
  for (let r = 0; r < rows; r++) for (let c = 0; c < cols; c++) {
    const v = spend(c, r); if (v === null) continue;
    const x = c * size + h, y = r * size + h, today = v === "today";
    if (on(c, r)) {
      const link = [on(c, r - 1), on(c + 1, r), on(c, r + 1), on(c - 1, r)];
      const dir = [[0, -1], [1, 0], [0, 1], [-1, 0]];
      let d = "";
      for (let k = 0; k < 4; k++) {
        const a = k, b = (k + 1) % 4, A = dir[a], B = dir[b];
        const reach = (l) => (l ? h : h * 0.76);
        const p = [x + A[0] * reach(link[a]), y + A[1] * reach(link[a])], q = [x + B[0] * reach(link[b]), y + B[1] * reach(link[b])];
        // Joined sides cross diagonally; open sides turn back along the edge.
        const ta = link[a] ? [B[0] - A[0], B[1] - A[1]] : B, tb = link[b] ? [A[0] - B[0], A[1] - B[1]] : A;
        const ka = h * (link[a] ? 0.3 : 0.46), kb = h * (link[b] ? 0.3 : 0.46);
        d += `M${p.map((n) => n.toFixed(1))}C${(p[0] + ta[0] * ka).toFixed(1)},${(p[1] + ta[1] * ka).toFixed(1)} ${(q[0] + tb[0] * kb).toFixed(1)},${(q[1] + tb[1] * kb).toFixed(1)} ${q.map((n) => n.toFixed(1))}`;
      }
      lines += `<path d="${d}" ${today ? `style="stroke:var(--accent)" stroke-width="3.400"` : ""}/>`;
    }
    const amount = today ? 260 : v;
    dots += `<circle cx="${x}" cy="${y}" r="${amount > 0 ? Math.min(7.5, 2.2 + Math.sqrt(amount) / 11).toFixed(1) : 1.7}" ${today ? `style="fill:var(--accent)"` : amount < 0 ? `opacity=".5"` : ""}/>`;
  }
  return `<g fill="none" stroke="currentColor" stroke-width="2.300" stroke-linecap="round">${lines}</g><g fill="currentColor">${dots}</g>`;
}
const monthDay = (c, r) => { const d = r * 7 + c - FIRST + 1; if (d < 1 || d > LENGTH) return null; if (d === TODAY) return "today"; return d > TODAY ? -1 : DAYS[d - 1]; };
const S = 48, W = S * 7;
const ICON = {
  Groceries: "M4 10h16l-2 10H6ZM8 10l3-6m5 6-3-6", "Eating out": "M4 11h16a8 8 0 0 1-16 0ZM8 20h8M9 7c0-2 2-2 2-4m3 4c0-2 2-2 2-4", Transport: "M4 17V9c0-3 2-4 5-4h5l5 6v6ZM4 11h15M12 5v6M8 20a2 2 0 1 0 0-4 2 2 0 0 0 0 4Zm8 0a2 2 0 1 0 0-4 2 2 0 0 0 0 4Z",
  Chai: "M7 6h10l-2 14H9ZM8 11h8", Shopping: "M5 8h14l1 12H4ZM9 8a3 3 0 0 1 6 0", Utilities: "M9 18h6M10 21h4M12 3a6 6 0 0 0-3 11v1h6v-1a6 6 0 0 0-3-11Z", Housing: "M4 11 12 4l8 7M6 10v10h12V10M10 20v-5h4v5",
  Healthcare: "M9 4h6v5h5v6h-5v5H9v-5H4V9h5Z", Education: "M12 6C9 4 6 4 3 5v13c3-1 6-1 9 1 3-2 6-2 9-1V5c-3-1-6-1-9 1Zm0 0v13", Family: "M8 10a3 3 0 1 0 0-6 3 3 0 0 0 0 6Zm9 1a2 2 0 1 0 0-4 2 2 0 0 0 0 4ZM3 20c0-9 10-9 10 0m2-5c3-1 6 0 6 5",
  Pets: "M12 12c-3 0-5 3-5 5s2 3 5 2c3 1 5 0 5-2s-2-5-5-5ZM6 11V9m4-2V5m4 2V5m4 6V9", Other: "M6 12h.01M12 12h.01M18 12h.01",
};
page("kolam",
  () => `<div class="home">${top}<div class="total n">₹${TOTAL[0]}<small>${TOTAL[1]}</small></div><svg class="art" width="${W}" height="${S * 5}">${kolam(S, 7, 5, monthDay)}</svg><div class="list" data-scrolls>${due}${line("Eating out", "₹415 over your ₹3,000 limit", "₹3,415.00", "over")}${line("Groceries", "₹1,715.50 left of ₹8,000", "₹6,284.50")}${entries}</div></div><div class="foot"><button class="add">Add expense</button></div>`,
  () => `${behind}<div class="sheet"><div class="row" style="padding-top:14px"><div class="amt n grow">₹140</div><svg width="144" height="48" aria-hidden="true">${kolam(48, 3, 1, (c) => (c === 2 ? "today" : 300))}</svg></div><div class="meta row"><button>Today${chev}</button><button>Add a note</button></div><div class="cats">${CATS.map((c) => `<button><svg width="24" height="24" fill="none" stroke="currentColor" stroke-width="${c === "Other" ? 3.4 : 1.8}" stroke-linecap="round" stroke-linejoin="round"><path d="${ICON[c]}"/></svg>${c}</button>`).join("")}</div>${keys}</div>`);

// ---- Masala dabba. Kind of spice, then light and dark tones.
const SPICE = {
  Groceries: ["powder", "#F2B51D", "#B97708"], "Eating out": ["powder", "#D8432A", "#8C1B10"], Transport: ["seed", "#5B4A42", "#2B211D"], Chai: ["pod", "#A9BC83", "#64784A"],
  Shopping: ["powder", "#E07B26", "#9C4508"], Utilities: ["seed", "#FFFFFF", "#C9CFCF"], Housing: ["bark", "#A9683C", "#5F3115"], Healthcare: ["seed", "#D9BE86", "#94713A"],
  Education: ["seed", "#6B6B66", "#2A2B29"], Family: ["pod", "#C0935A", "#6E4A22"], Pets: ["pod", "#B3BA7E", "#757B45"], Other: ["seed", "#96402B", "#4F1A10"],
};
let uid = 0;
function bowl(cat, R, fill, k) {
  const [kind, a, b] = SPICE[cat], id = "g" + ++uid, r = R * (0.42 + 0.42 * Math.min(fill, 1)), next = rand(cat.length * 7919 + cat.charCodeAt(0));
  let grains = "";
  const count = kind === "powder" ? 26 : kind === "seed" ? Math.round(R * 2.1) : kind === "pod" ? Math.round(R * 0.95) : 9;
  for (let i = 0; i < count; i++) {
    const t = next() * 6.283, q = Math.sqrt(next()) * r * 0.9, x = Math.cos(t) * q, y = Math.sin(t) * q, turn = next() * 180, tone = next() > 0.5 ? a : b, z = R / 36;
    grains += kind === "powder" ? `<circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="${(z * 0.9).toFixed(1)}" fill="${tone}" opacity=".5"/>`
      : kind === "seed" ? `<circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="${(z * 3).toFixed(1)}" fill="${tone}" stroke="${b}" stroke-width=".7"/>`
      : `<${kind === "pod" ? `ellipse rx="${(z * 6).toFixed(1)}" ry="${(z * 2.5).toFixed(1)}"` : `rect x="${(-z * 13).toFixed(1)}" y="${(-z * 3).toFixed(1)}" width="${(z * 26).toFixed(1)}" height="${(z * 6).toFixed(1)}" rx="${(z * 3).toFixed(1)}"`} fill="${tone}" stroke="${b}" stroke-width=".8" transform="translate(${x.toFixed(1)} ${y.toFixed(1)}) rotate(${turn.toFixed(0)})"/>`;
  }
  // Past the limit, the spice spills over the rim.
  let spill = "";
  if (fill > 1) for (let i = 0; i < 26; i++) { const t = -1.15 + next() * 1.5, q = R * (0.86 + next() * 0.34); spill += `<circle cx="${(Math.cos(t) * q).toFixed(1)}" cy="${(Math.sin(t) * q).toFixed(1)}" r="${(1.2 + next() * 2.6).toFixed(1)}" fill="${next() > 0.4 ? a : b}"/>`; }
  return `<defs><radialGradient id="${id}" cx=".4" cy=".34" r=".75"><stop offset="0" stop-color="${a}"/><stop offset="1" stop-color="${b}"/></radialGradient></defs><circle r="${R}" fill="url(#rim${k})"/><circle r="${R * 0.9}" fill="url(#well${k})"/><circle r="${r.toFixed(1)}" fill="url(#${id})"/>${grains}${spill}`;
}
const steel = (k) => `<defs><linearGradient id="rim${k}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" style="stop-color:var(--s1)"/><stop offset=".5" style="stop-color:var(--s2)"/><stop offset="1" style="stop-color:var(--s3)"/></linearGradient><linearGradient id="well${k}" x1="1" y1="1" x2="0" y2="0"><stop offset="0" style="stop-color:var(--s1)"/><stop offset="1" style="stop-color:var(--s3)"/></linearGradient><linearGradient id="plate${k}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" style="stop-color:var(--s1)"/><stop offset=".35" style="stop-color:var(--plate)"/><stop offset="1" style="stop-color:var(--plate2)"/></linearGradient></defs>`;
const TIN = [["Housing", 122, 58, "₹12,000", 1], ["Groceries", 231, 58, "₹6,285", 0.79], ["Eating out", 63, 161, "₹3,415", 1.14], ["Utilities", 176.5, 161, "₹2,149", 0.55], ["Transport", 290, 161, "₹1,876", 0.75], ["Shopping", 122, 264, "₹1,799", 0.45], ["Healthcare", 231, 264, "₹640", 0.2]];
page("dabba",
  (m) => `<div class="home">${top}<div class="total n">₹${TOTAL[0]}<small>${TOTAL[1]}</small></div><div class="tin"><svg width="353" height="353">${steel("h" + m)}<circle cx="176.500" cy="176.500" r="176" fill="url(#rimh${m})"/><circle cx="176.500" cy="176.500" r="169" fill="url(#plateh${m})"/>${TIN.map(([c, x, y, , f]) => `<g transform="translate(${x} ${y})">${bowl(c, 39, f, "h" + m)}</g>`).join("")}</svg>${TIN.map(([c, x, y, v]) => `<div class="bowl-t n" style="left:${x}px;top:${y + 41}px">${c}<br><b>${v}</b></div>`).join("")}</div><div class="list" data-scrolls>${due}<div class="line"><div class="grow">Eating out<div class="sub">₹415 over your ₹3,000 limit</div></div><div class="v n" style="color:var(--neg)">₹3,415.00</div></div>${entries}</div></div><div class="foot"><button class="add">Add expense</button></div>`,
  (m) => `${behind}<div class="sheet"><div class="amt n">₹140</div><div class="meta row"><button>Today${chev}</button><button>Add a note</button></div><div class="cats">${CATS.map((c, i) => `<button><svg width="52" height="52" viewBox="-26 -26 52 52">${i ? "" : steel("e" + m)}${bowl(c, 25, 0.75, "e" + m)}</svg>${c}</button>`).join("")}</div>${keys}</div>`);

// ---- Auto meter. One building a day; the auto is parked at today.
function city(mode) {
  const w = 393, base = 172, step = (w - 24) / LENGTH, next = rand(41); let out = "";
  for (let d = 1; d <= LENGTH; d++) {
    const x = 12 + (d - 1) * step, v = DAYS[d - 1] ?? 0;
    if (!v) {
      // Nothing spent: a tree. Still to come: a street lamp.
      const m = (x + step / 2).toFixed(1);
      out += d < TODAY ? `<rect x="${m - 1}" y="${base - 12}" width="2" height="12" style="fill:var(--trunk)"/><circle cx="${m}" cy="${base - 17}" r="6.500" style="fill:var(--leaf)"/>`
        : d > TODAY + 1 ? `<path d="M${m} ${base}v-26h5" fill="none" stroke-width="1.800" style="stroke:var(--bld)"/><circle cx="${+m + 5}" cy="${base - 24}" r="2.600" style="fill:var(--lamp)"/>` : "";
      continue;
    }
    // Heights are compressed, so rent does not flatten every other day.
    const h = 12 + v ** 0.42 * 2.7;
    out += `<rect x="${(x + 0.75).toFixed(1)}" y="${(base - h).toFixed(1)}" width="${(step - 1.5).toFixed(1)}" height="${h.toFixed(1)}" style="fill:var(${d % 3 ? "--bld" : "--bld2"})"/>`;
    for (let y = base - h + 5; y < base - 6; y += 8) for (const o of [2.6, 6.9]) if (next() > (mode === "dark" ? 0.55 : 0.25)) out += `<rect x="${(x + o).toFixed(1)}" y="${y.toFixed(1)}" width="2.600" height="4" style="fill:var(--win)"/>`;
  }
  const ax = 12 + (TODAY - 1) * step - 26;
  const auto = `<g transform="translate(${ax.toFixed(1)} 131)"><path d="M6 24V11C6 5 9 3 15 3h20c5 0 8 2 11 8l6 13Z" fill="#FFC61A"/><path d="M12 24V12c0-2 1-3 3-3h11v15Z" fill="#14181A"/><path d="M30 9h5c3 0 5 1 7 5l4 8H30Z" style="fill:var(--win)"/><path d="M3 24h52l4 9c1 3 0 5-3 5H7c-3 0-5-2-5-5Z" style="fill:var(--body)"/><path d="M56 27l3 4h-4Z" fill="#FFF3C4"/><circle cx="15" cy="39" r="7" fill="#14181A"/><circle cx="15" cy="39" r="2.800" fill="#C9D3D7"/><circle cx="49" cy="39" r="7" fill="#14181A"/><circle cx="49" cy="39" r="2.800" fill="#C9D3D7"/></g>`;
  const marks = [1, 8, 15, 22, 29].map((d) => `<text x="${(12 + (d - 0.5) * step).toFixed(1)}" y="193" text-anchor="middle" fill="currentColor" style="color:var(--mark)" font-size="13" font-weight="600">${d}</text>`).join("");
  return `<svg class="city" width="${w}" height="202">${out}<rect y="${base}" width="${w}" height="30" style="fill:var(--road)"/>${marks}${auto}</svg>`;
}
const wheels = (text, small) => `<div class="wheels n"><span class="rs">₹</span>${[...text].map((c) => (c === "," ? "" : `<span class="w ${c === "_" ? "off" : ""}">${c === "_" ? 0 : c}</span>`)).join("")}${[...small].map((c) => `<span class="w p">${c}</span>`).join("")}</div>`;
page("meter",
  (m) => `<div class="home">${top}<div class="box">${wheels("28,575", "50")}</div>${city(m)}<div class="list" data-scrolls>${due}${line("Eating out", "₹415 over your ₹3,000 limit", "₹3,415.00")}${line("Transport", "₹624 left of ₹2,500", "₹1,876.00")}${entries}</div></div><div class="foot"><button class="add">Add expense</button></div>`,
  () => `${behind}<div class="sheet"><div class="box">${wheels("__140", "00")}</div><div class="meta row"><button>Today${chev}</button><button>Add a note</button></div><div class="cats">${CATS.map((c) => `<button>${c}</button>`).join("")}</div>${keys}</div>`);
