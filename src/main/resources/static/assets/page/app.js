const $ = (selector) => document.querySelector(selector);
const repo = document.body.dataset.repo;
const calm = matchMedia("(prefers-reduced-motion: reduce)").matches;

/* ---------- The field: a donut made of characters. Real log lines make it spin faster. ---------- */

const field = (() => {
  const canvas = $("#field"), ctx = canvas.getContext("2d");
  const CELL_W = 11, CELL_H = 18, SHADES = ".,-~:;=!*#$@";
  const RIPPLE = "01<>/{}[]$#;=+";
  let columns, rows, spinA = 0.9, spinB = 0.4, energy = 0, color = "125 255 176";
  const ripples = [];
  const stamps = document.createElement("canvas");
  let scale = 1, depth, light;

  /** Draws every character once. Copying them is far faster than drawing text on every frame. */
  function drawStamps() {
    stamps.width = CELL_W * scale * SHADES.length;
    stamps.height = CELL_H * scale;
    const s = stamps.getContext("2d");
    s.scale(scale, scale);
    s.font = ctx.font;
    s.textBaseline = "top";
    [...SHADES].forEach((shade, i) => {
      s.fillStyle = `rgb(${color} / ${.18 + i / (SHADES.length - 1) * .82})`;
      s.fillText(shade, i * CELL_W, 0);
    });
  }

  function resize() {
    scale = Math.min(devicePixelRatio || 1, 2);
    canvas.width = innerWidth * scale;
    canvas.height = innerHeight * scale;
    ctx.setTransform(scale, 0, 0, scale, 0, 0);
    ctx.font = `700 15px "Sometype Mono", monospace`;
    ctx.textBaseline = "top";
    columns = Math.ceil(innerWidth / CELL_W);
    rows = Math.ceil(innerHeight / CELL_H);
    depth = new Float32Array(columns * rows);
    light = new Float32Array(columns * rows);
    drawStamps();
  }

  function draw(now) {
    ctx.clearRect(0, 0, innerWidth, innerHeight);
    const wide = innerWidth > 832;
    const home = !repo;
    const centerX = (wide ? (home ? .74 : .86) : .62) * columns, centerY = (home ? (wide ? .46 : .24) : .2) * rows;
    const size = Math.min(columns * CELL_W * (wide ? .42 : .7), rows * CELL_H * .85) * (home ? 1 : .55);
    const strength = home ? (wide ? 1 : .4) : .5;
    depth.fill(0);
    light.fill(-1);
    const cosA = Math.cos(spinA), sinA = Math.sin(spinA), cosB = Math.cos(spinB), sinB = Math.sin(spinB);
    for (let j = 0; j < 6.28; j += .05) {
      const cosJ = Math.cos(j), sinJ = Math.sin(j), ring = cosJ + 2;
      for (let i = 0; i < 6.28; i += .015) {
        const sinI = Math.sin(i), cosI = Math.cos(i);
        const near = 1 / (sinI * ring * sinA + sinJ * cosA + 5);
        const t = sinI * ring * cosA - sinJ * sinA;
        const x = centerX + size / CELL_W * .8 * near * (cosI * ring * cosB - t * sinB) * 1.25 | 0;
        const y = centerY + size / CELL_H * .8 * near * (cosI * ring * sinB + t * cosB) * 1.25 | 0;
        if (x < 0 || y < 0 || x >= columns || y >= rows) continue;
        const cell = y * columns + x;
        if (near > depth[cell]) {
          depth[cell] = near;
          light[cell] = Math.max(0, (sinJ * sinA - sinI * cosJ * cosA) * cosB - sinI * cosJ * sinA - sinJ * cosA - cosI * cosJ * sinB);
        }
      }
    }
    ctx.globalAlpha = strength;
    for (let cell = 0; cell < light.length; cell++) {
      if (light[cell] < 0) continue;
      const shade = Math.min(1, light[cell] / 1.42) * (SHADES.length - 1) | 0;
      ctx.drawImage(stamps, shade * CELL_W * scale, 0, CELL_W * scale, CELL_H * scale,
        cell % columns * CELL_W, (cell / columns | 0) * CELL_H, CELL_W, CELL_H);
    }
    ctx.globalAlpha = 1;
    for (let r = ripples.length - 1; r >= 0; r--) {
      const { x, y, born, reach } = ripples[r], age = (now - born) / 900;
      if (age > 1) { ripples.splice(r, 1); continue; }
      const radius = age * reach;
      ctx.fillStyle = `rgb(${color} / ${(1 - age) * .55})`;
      const around = Math.ceil(radius * 6);
      for (let k = 0; k < around; k++) {
        const angle = k / around * 6.28;
        const cx = Math.round(x / CELL_W + Math.cos(angle) * radius), cy = Math.round(y / CELL_H + Math.sin(angle) * radius * .6);
        ctx.fillText(RIPPLE[(cx * 7 + cy * 13 + (now / 90 | 0) & 0xffff) % RIPPLE.length], cx * CELL_W, cy * CELL_H);
      }
    }
  }

  let last = 0;
  function tick(now) {
    requestAnimationFrame(tick);
    if (now - last < 45) return;
    const passed = Math.min(now - last, 100) / 1000;
    last = now;
    energy *= .95;
    spinA += passed * (.5 + energy * 3);
    spinB += passed * (.22 + energy * 1.2);
    draw(now);
  }

  addEventListener("resize", () => { resize(); if (calm) draw(0); });
  resize();
  document.fonts.ready.then(() => { resize(); draw(0); });
  if (!calm) requestAnimationFrame(tick);

  return {
    pulse(amount = .12) { energy = Math.min(1, energy + amount); },
    ripple(x, y, reach = 14) { if (!calm && ripples.length < 12) ripples.push({ x, y, reach, born: performance.now() }); },
    tint(rgb) { color = rgb; drawStamps(); if (calm) draw(0); },
  };
})();

addEventListener("pointerdown", (e) => field.ripple(e.clientX, e.clientY, 20));

async function ask(url, options) {
  const response = await fetch(url, options).catch(() => { throw new Error("Can't reach the server. Check your connection and try again."); });
  const body = await response.json().catch(() => ({}));
  if (!response.ok) throw Object.assign(new Error(body.detail || "Something went wrong on our side. Try again."), { status: response.status });
  return body;
}

/* ---------- Home ---------- */

$("#open")?.addEventListener("submit", (e) => {
  e.preventDefault();
  const typed = $("#url").value.trim();
  const found = typed.match(/^(?:https?:\/\/)?(?:www\.)?(?:github\.com\/)?([a-z\d][a-z\d-]{0,38})\/([\w.-]{1,100}?)(?:\.git)?(?:[/?#].*)?$/i);
  if (!found || /^github\.com$/i.test(found[1])) {
    $("#url-error").textContent = typed ? "That isn't a GitHub repo link. It should look like github.com/owner/repo." : "Paste a GitHub link first.";
    $("#url").focus();
    return;
  }
  location.assign(`/${found[1]}/${found[2]}`);
});
$("#url")?.addEventListener("input", () => {
  $("#url-error").textContent = "";
  const box = $("#url").getBoundingClientRect();
  field.pulse(.1);
  field.ripple(box.left + 20 + $("#url").value.length * 12 % box.width, box.top + 20, 10);
});

/* ---------- One repo ---------- */

if (repo) {
  const STAGES = ["clone", "scan", "install", "run"];
  const SAYS = { clone: "Downloading the code", scan: "Scanning for known problems", install: "Installing", run: "Starting it" };
  const log = $("#log");
  let stage, stageStart, lastLine, lastSeen, attempt, commands = new Map(), readmeBroken = false, needsDatabase = false, timer;

  // --- what it is ---

  let code = "";
  ask(`/repos/${repo}`).then((facts) => {
    $("#about").textContent = facts.description || "This repo has no description.";
    const add = (name, value) => {
      const row = document.createElement("div"), dt = document.createElement("dt"), dd = document.createElement("dd");
      dt.textContent = name; dd.textContent = value; row.append(dt, dd); $("#facts").append(row);
    };
    add("Language", facts.language ?? "not one we can run");
    add("Stars", facts.stars.toLocaleString());
    add("Size", facts.sizeKb < 1000 ? `${facts.sizeKb} KB` : `${(facts.sizeKb / 1000).toFixed(1)} MB`);
    add("Version", facts.sha.slice(0, 7));
    $("#facts").hidden = false;
    if (!facts.language) $("#start-error").textContent = "We support Node, Python and Java for now, so this one will stop early.";
    if (facts.codeFile) loadCode(facts);
    if (facts.language) loadPlan();
  }).catch((e) => {
    $("#about").textContent = e.message;
    $("#start").disabled = true;
  });

  async function loadPlan() {
    $("#plan p").textContent = "Reading the README…";
    $("#plan").hidden = false;
    const response = await fetch(`/repos/${repo}/plan`).catch(() => null);
    const plan = response?.status === 200 ? await response.json() : null;
    if (!plan) { $("#plan").hidden = true; return; }
    $("#plan p").textContent = plan.summary;
    if (plan.run) {
      $("#plan pre").textContent = [...plan.install, plan.run].map((step) => `$ ${step}`).join("\n");
      $("#plan div").hidden = false;
    }
  }

  async function loadCode({ name, sha, codeFile }) {
    const path = codeFile.split("/").map(encodeURIComponent).join("/");
    const response = await fetch(`https://raw.githubusercontent.com/${name}/${sha}/${path}`).catch(() => null);
    if (!response?.ok) return;
    code = (await response.text()).slice(0, 60_000).replace(/\n{3,}/g, "\n\n");
    $("#typer-hint").textContent = `Every key types this repo's real code, from ${codeFile}. On a phone, tap here.`;
    if (!log.hidden) $("#typer").hidden = false;
  }

  // --- typing like in the movies ---

  const typed = document.createElement("span");
  $("#code").append(typed);
  let at = 0, larping;
  function type() {
    if (at >= code.length) at = 0;
    at += 3 + Math.random() * 5 | 0;
    typed.textContent = code.slice(Math.max(0, at - 2_500), at);
    field.pulse(.03);
    // The joke: it only admits you're pretending while you type.
    $("#larp").classList.add("on");
    clearTimeout(larping);
    larping = setTimeout(() => $("#larp").classList.remove("on"), 1_000);
  }
  addEventListener("keydown", (e) => {
    if ($("#typer").hidden || e.ctrlKey || e.metaKey || e.altKey || (e.key.length > 1 && e.key !== "Enter")) return;
    if (e.target.closest("button, a, input") && (e.key === "Enter" || e.key === " ")) return;
    if (e.key === " ") e.preventDefault();
    type();
  });
  $("#typer").addEventListener("pointerdown", () => { for (let i = 0; i < 4; i++) type(); });

  // --- the log ---

  /** Terminal colours. Everything goes in as text, never as HTML. */
  function paint(line, text) {
    let classes = [];
    for (const [i, part] of text.split(/\x1b\[([\d;]*)m/).entries()) {
      if (i % 2) {
        for (const n of (part || "0").split(";").map(Number)) {
          if (n === 0) classes = [];
          else if (n === 1) classes.push("bold");
          else if (n === 2) classes.push("faint");
          else if (n === 39) classes = classes.filter((c) => c[0] !== "c");
          else if (n >= 30 && n <= 37 || n >= 90 && n <= 97) classes = [...classes.filter((c) => c[0] !== "c"), `c${n % 10}`];
          else if (n === 38 || n === 48) break;
        }
      } else if (part) {
        const span = document.createElement("span");
        span.className = classes.join(" ");
        span.textContent = part;
        line.append(span);
      }
    }
  }

  let following = true;
  function write(text, className) {
    const line = document.createElement("div");
    line.className = className ?? (/^(\[[\w.-]+\] )?\$ /.test(text) ? "command" : "");
    paint(line, text);
    log.append(line);
    if (following) log.scrollTop = log.scrollHeight;
  }
  log.addEventListener("scroll", () => {
    following = log.scrollHeight - log.scrollTop - log.clientHeight < 60;
    $("#follow").hidden = following;
  });
  $("#follow").addEventListener("click", () => { log.scrollTop = log.scrollHeight; });

  // --- progress ---

  const cell = (name) => $(`[data-stage="${name}"]`);
  function clock() {
    if (stage) cell(stage).querySelector("time").textContent = `${Math.round((lastLine - stageStart + performance.now() - lastSeen) / 1000)}s`;
  }
  // Times come from the server, so an old run shows how long it really took.
  function enter(next, at) {
    lastLine = at;
    lastSeen = performance.now();
    if (next === stage || !STAGES.includes(next)) return;
    clock();
    for (const name of STAGES) {
      cell(name).className = STAGES.indexOf(name) < STAGES.indexOf(next) ? "ok" : name === next ? "now" : "";
    }
    stage = next;
    stageStart = at;
    $("#announce").textContent = SAYS[next];
    document.title = `${SAYS[next]}: ${repo}`;
  }

  function reset() {
    log.replaceChildren();
    commands = new Map();
    readmeBroken = needsDatabase = false;
    stage = undefined;
    for (const name of STAGES) { cell(name).className = ""; cell(name).querySelector("time").textContent = ""; }
  }

  function watch(id) {
    reset();
    attempt = undefined;
    following = true;
    $("#ready").hidden = true;
    $("#verdict").hidden = true;
    log.hidden = false;
    $("#typer").hidden = !code;
    field.tint("125 255 176");
    write(String.raw` ___ ___   _   ___  __  __ ___   ___ _   _ _  _ _  _ ___ ___
| _ \ __| /_\ |   \|  \/  | __| | _ \ | | | \| | \| | __| _ \
|   / _| / _ \| |) | |\/| | _|  |   / |_| | .' | .' | _||   /
|_|_\___/_/ \_\___/|_|  |_|___| |_|_\\___/|_|\_|_|\_|___|_|_\ `, "banner");
    $("#announce").textContent = "Waiting for a free machine";
    write("Waiting for a free machine…", "note");
    timer = setInterval(clock, 1000);

    const source = new EventSource(`/runs/${id}/logs`);
    source.addEventListener("line", (e) => {
      const line = JSON.parse(e.data);
      if (attempt && line.attempt !== attempt) {
        reset();
        write(`Our machine crashed. Starting over, try ${line.attempt} of 3.`, "note");
      }
      attempt = line.attempt;
      enter(line.stage, line.at);
      write(line.text);
      if (line.text.startsWith("The README's steps didn't work.")) { commands = new Map([["", commands.get("").slice(0, 1)]]); readmeBroken = true; }
      if (line.text.startsWith("This repo needs PostgreSQL")) needsDatabase = true;
      // Lines from a repo with several parts start with the part's folder: "[backend] $ npm start".
      const [, part = "", command] = line.text.match(/^(?:\[([\w.-]+)\] )?\$ (.*)/) ?? [];
      if (command && line.stage !== "scan") commands.set(part, [...commands.get(part) ?? [], command]);
      field.pulse(.05);
    });
    source.addEventListener("done", async (e) => {
      source.close();
      clearInterval(timer);
      const { findings } = await ask(`/runs/${id}`).catch(() => ({ findings: [] }));
      finish(JSON.parse(e.data), findings);
    });
    source.onerror = () => {
      if (source.readyState !== EventSource.CLOSED) return;
      clearInterval(timer);
      finish({ status: "FAILED", failureReason: "We couldn't find that run." });
    };
  }

  function finish({ status, failureReason }, findings = []) {
    const works = status === "SUCCEEDED";
    clock();
    if (stage) cell(stage).className = works ? "ok" : "bad";
    const verdict = $("#verdict");
    verdict.classList.toggle("failed", !works);
    verdict.querySelector("h2").textContent = works ? "It runs." : "No luck.";
    const parts = [...commands].filter(([part]) => part);
    verdict.querySelector(".reason").textContent = !works ? failureReason
      : readmeBroken ? "It works, but not by following the README. Those steps failed, so we used the usual ones."
      : parts.length > 1 ? `We ran ${parts.map(([part]) => part).join(" and ")} at the same time, and they all worked.`
      : "We downloaded it, installed it and started it, and it worked.";
    verdict.querySelector(".steps").hidden = !works;
    if (works) {
      const [clone, ...rest] = commands.get("");
      const steps = [clone, `cd ${repo.split("/")[1]}`, ...rest];
      if (needsDatabase) steps.push("", "# It also needs a PostgreSQL database. See the repo's README for its settings.");
      for (const [part, own] of parts) steps.push("", `# In a new terminal: ${part}`, `cd ${repo.split("/")[1]}/${part}`, ...own);
      verdict.querySelector("pre").textContent = steps.join("\n");
    }
    $("#findings").hidden = !findings.length;
    $("#findings summary").textContent = `The scan found ${findings.length} ${findings.length === 1 ? "thing" : "things"} to know about`;
    $("#findings ul").replaceChildren(...findings.map((finding) => {
      const item = document.createElement("li");
      item.textContent = `${finding.severity.toLowerCase()}: ${finding.description}`;
      return item;
    }));
    verdict.hidden = false;
    verdict.focus({ preventScroll: true });
    verdict.scrollIntoView({ behavior: calm ? "auto" : "smooth", block: "nearest" });
    $("#announce").textContent = works ? "It runs." : `It didn't run. ${failureReason}`;
    document.title = `${works ? "It runs" : "It didn't run"}: ${repo}`;
    if (!works) field.tint("255 138 122");
    field.pulse(1);
    field.ripple(innerWidth / 2, innerHeight / 2, 70);
  }

  async function start() {
    const button = $("#start");
    button.disabled = true;
    $("#start-error").textContent = "";
    try {
      const { id } = await ask("/runs", {
        method: "POST",
        // Proves that the click came from this page. Only our own pages can read this cookie.
        headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1] ?? "" },
        body: JSON.stringify({ repoUrl: `https://github.com/${repo}` }),
      });
      history.replaceState(null, "", `?run=${id}`);
      field.pulse(1);
      watch(id);
    } catch (e) {
      if (e.status === 401) { location.assign(`/${repo}/sign-in`); return; }
      $("#verdict").hidden = true;
      log.hidden = true;
      $("#ready").hidden = false;
      $("#start-error").textContent = e.message;
    }
    button.disabled = false;
  }
  $("#start").addEventListener("click", start);
  $("#rerun").addEventListener("click", start);
  $("#copy").addEventListener("click", async () => {
    await navigator.clipboard.writeText($("#verdict pre").textContent);
    $("#copy").textContent = "Copied";
    setTimeout(() => { $("#copy").textContent = "Copy commands"; }, 1500);
  });

  const running = new URLSearchParams(location.search).get("run");
  if (/^[\da-f-]{36}$/.test(running ?? "")) watch(running);
}
