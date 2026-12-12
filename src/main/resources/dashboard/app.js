// SupplyGuard operator view. It reads everything and changes only the list of watched projects
// (connect, scan now, stop watching). Every value from the server is inserted with textContent,
// never as HTML: repository names, advisory facts and policy text are untrusted.
"use strict";

(() => {
  const POLL_MS = 2000;
  const TIMEOUT_MS = 4000;
  const SEVERITY_RANK = { CRITICAL: 4, HIGH: 3, MEDIUM: 2, LOW: 1 };
  const ACTION_NAME = {
    OPEN_FIX_PR: "Fix proposed",
    OPEN_TICKET: "Issue opened",
    SEND_ALERT: "Alert sent",
    WRITE_LOG: "Noted",
  };
  const OUTCOME_NAME = {
    SUCCEEDED: "Done",
    DUPLICATE: "Skipped",
    FAILED: "Failed",
    BLOCKED: "Blocked",
  };
  const REACH_NAME = {
    REACHABLE: "Used by your code",
    UNKNOWN: "Maybe used",
    NOT_REACHABLE: "Not used by your code",
  };
  const KEYWORDS = new Set(["IF", "THEN", "AND", "OR", "NOT", "CONTINUE"]);

  const state = {
    paused: false,
    repo: "",
    showRepeats: false,
    lastOk: null,
    seen: new Set(),
    first: true,
    timer: null,
    inFlight: null,
    repos: [],
    policyHash: null,
    policyLines: [],
    hits: new Map(),
    canConnect: false,
  };

  const $ = (sel) => document.querySelector(sel);

  function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = String(text);
    return node;
  }

  function fmt(n) {
    return Number(n || 0).toLocaleString();
  }

  function clock(iso) {
    const d = new Date(iso);
    return Number.isNaN(d.getTime())
      ? ""
      : d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit" });
  }

  // finding id is "owner/name|ADVISORY|package@version"
  function splitFinding(id) {
    const parts = String(id).split("|");
    return { advisory: parts[1] || "", pkg: parts[2] || id };
  }

  async function getJson(path, signal) {
    const res = await fetch(path, { signal, cache: "no-store" });
    if (!res.ok) throw new Error(path + " answered " + res.status);
    return res.json();
  }

  // ---- counts ------------------------------------------------------------

  function setCount(key, value) {
    const text = fmt(value);
    for (const node of document.querySelectorAll('.n[data-k="' + key + '"]')) {
      if (node.textContent !== text) {
        node.textContent = text;
        if (!state.first) {
          node.classList.remove("tick");
          void node.offsetWidth; // restart the animation
          node.classList.add("tick");
        }
      }
    }
  }

  function setText(key, value) {
    for (const node of document.querySelectorAll('[data-k="' + key + '"]:not(.n)')) {
      node.textContent = fmt(value);
    }
  }

  function renderSummary(s) {
    const q = s.queue || {};
    setCount("queued", q.queued);
    setCount("leased", q.leased);
    setCount("done", q.done);
    setCount("dead", q.dead);
    setCount("decisions", s.decisions);
    $(".live-stage").classList.toggle("active", Number(q.leased) > 0);

    let repeat = 0, failed = 0, blocked = 0;
    const actions = s.actions || {};
    for (const a of Object.keys(ACTION_NAME)) {
      const row = actions[a] || {};
      setCount(a, row.SUCCEEDED || 0);
      repeat += row.DUPLICATE || 0;
      failed += row.FAILED || 0;
      blocked += row.BLOCKED || 0;
    }
    setCount("repeat", repeat);
    setCount("failed", failed);
    setCount("blocked", blocked);
    document.querySelector('.foot-facts .n[data-k="failed"]').parentElement.classList.toggle("warn", failed > 0);
    document.querySelector('.foot-facts .n[data-k="blocked"]').parentElement.classList.toggle("warn", blocked > 0);

    const o = s.outbox || {};
    setCount("sent", o.sent);
    setCount("pending", o.pending);
    setCount("retrying", o.retrying);
    const badge = $("#nav-pending");
    badge.hidden = !(Number(o.pending) > 0);
    badge.textContent = fmt(o.pending);
    badge.title = fmt(o.pending) + " alerts waiting for delivery";

    const r = s.reports || {};
    setCount("reports", r.count);
    const noChannel = state.alertChannels !== null && state.alertChannels !== undefined &&
      state.alertChannels.length === 0;
    $("#report-note").textContent =
      (noChannel
        ? "No alert channel is set up yet, so alerts are kept here and nothing is sent. To send them, add an alert repository (alerts.repo) to config.yaml or set SUPPLYGUARD_SLACK_WEBHOOK_URL, then restart SupplyGuard. "
        : "Alerts go to GitHub and Slack. If they are down, the alert waits and is sent later; nothing is lost. ") +
      (r.latest ? "Latest daily report: " + r.latest + "." : "No daily report made yet.");
    if (noChannel) badge.title = fmt(o.pending) + " alerts kept: no alert channel is set up";

    const line = $("#policy-line");
    line.replaceChildren();
    if (s.policy) {
      line.append("Rules version ");
      const hash = el("span", "mono", s.policy.hash.slice(0, 12));
      hash.title = s.policy.hash;
      line.append(hash, " · " + s.policy.rules + " rules · in use since " + clock(s.policy.activatedAt));
    } else {
      line.textContent = "No rules loaded yet";
    }
    $("#jump-rules").textContent = s.policy ? fmt(s.policy.rules) : "0";

    const tbody = $("#matrix tbody");
    tbody.replaceChildren();
    for (const a of Object.keys(ACTION_NAME)) {
      const row = actions[a] || {};
      const tr = el("tr");
      const th = el("th", null, ACTION_NAME[a]);
      th.scope = "row";
      tr.append(th);
      for (const outcome of ["SUCCEEDED", "DUPLICATE", "FAILED", "BLOCKED"]) {
        const v = row[outcome] || 0;
        let cls = "num";
        if (v === 0) cls += " zero";
        else if (outcome === "FAILED" || outcome === "BLOCKED") cls += " bad";
        tr.append(el("td", cls, fmt(v)));
      }
      tbody.append(tr);
    }
  }

  // ---- projects ----------------------------------------------------------
  // The home page: each watched project, what its latest scan found, and what to do next.

  const SEV_NAME = { CRITICAL: "Critical", HIGH: "High", MEDIUM: "Medium", LOW: "Low" };
  const SHOWN_PROBLEMS = 4;

  function ago(iso) {
    const t = new Date(iso).getTime();
    if (Number.isNaN(t)) return "";
    const s = Math.max(0, Math.round((Date.now() - t) / 1000));
    if (s < 60) return "just now";
    const m = Math.round(s / 60);
    if (m < 60) return m + " min ago";
    const h = Math.round(m / 60);
    if (h < 24) return h + " h ago";
    return Math.round(h / 24) + " d ago";
  }

  // Only GitHub addresses become links; anything else stays text.
  function githubLink(url, text, className) {
    if (typeof url !== "string" || !url.startsWith("https://github.com/")) return null;
    const a = el("a", className, text);
    a.href = url;
    a.target = "_blank";
    a.rel = "noopener noreferrer";
    return a;
  }

  // Findings in the project's own code, from its latest finished code check.
  function codeFindings(p) {
    return p.code && p.code.status === "done" ? p.code.findings : [];
  }

  function projectStatus(p) {
    if (p.lastError) return { cls: "error", text: "Cannot read" };
    if (p.waiting > 0 || (p.watched && !p.scanned)) return { cls: "checking", text: "Checking" };
    if (!p.scanned) return { cls: "idle", text: "Not scanned" };
    const all = p.problems.concat(codeFindings(p));
    const n = all.length;
    if (n === 0) {
      if (p.code && p.code.status === "running") return { cls: "checking", text: "Checking code" };
      const codeOk = p.code && p.code.status === "done";
      return { cls: "safe", text: codeOk ? "Safe" : "Libraries safe" };
    }
    const worst = all.reduce(
      (w, f) => Math.max(w, SEVERITY_RANK[f.severity] || 0), 0);
    const cls = worst >= 3 ? "danger" : "warn";
    return { cls, text: n === 1 ? "1 problem" : n + " problems" };
  }

  function nextStep(f) {
    const fix = githubLink(f.fixUrl, "Review fix", "act act-fix");
    if (fix) return fix;
    const issue = githubLink(f.issueUrl, "Open issue", "act act-issue");
    if (issue) return issue;
    return el("span", "act act-none", f.reachability === "NOT_REACHABLE" ? "Not used" : "Noted");
  }

  function renderProject(p) {
    const status = projectStatus(p);
    const card = el("article", "project project-" + status.cls);
    card.dataset.repo = p.name;

    const head = el("header", "project-head");
    const title = el("h3", "project-name");
    const link = githubLink("https://github.com/" + p.name, p.name, null);
    title.append(link || p.name);
    head.append(title, el("span", "badge badge-" + status.cls, status.text));
    card.append(head);

    const meta = [];
    if (p.lastChecked) meta.push("Checked " + ago(p.lastChecked));
    if (p.lastScan) meta.push("last scan " + ago(p.lastScan));
    if (p.waiting > 0) meta.push(p.waiting === 1 ? "1 scan waiting" : p.waiting + " scans waiting");
    if (!p.watched) meta.push("not watched now, history only");
    else if (p.source === "config") meta.push("from config.yaml");
    card.append(el("p", "project-meta", meta.join(" · ") || "Waiting for the first check"));

    if (p.lastError) card.append(el("p", "project-why", p.lastError));

    if (p.scanned && p.problems.length === 0) {
      card.append(el("p", "project-safe", "No known security problems in its libraries."));
    } else if (p.problems.length > 0) {
      card.append(el("h4", "project-sub", "Libraries"));
      const list = el("ul", "project-problems");
      const sorted = [...p.problems].sort(
        (a, b) => (SEVERITY_RANK[b.severity] || 0) - (SEVERITY_RANK[a.severity] || 0)
          || a.package.localeCompare(b.package));
      for (const f of sorted.slice(0, SHOWN_PROBLEMS)) {
        const li = el("li", "problem");
        li.append(el("span", "sev sev-" + f.severity, SEV_NAME[f.severity] || f.severity));
        const what = el("span", "problem-what");
        what.append(el("strong", null, f.package), el("span", "ver", "@" + f.version));
        if (f.fixedVersion) what.append(el("span", "problem-to", "safe from " + f.fixedVersion));
        li.append(what, nextStep(f));
        list.append(li);
      }
      card.append(list);
      if (sorted.length > SHOWN_PROBLEMS) {
        const more = el("a", "project-more", "See all " + sorted.length + " problems");
        more.href = "#/findings";
        card.append(more);
      }
    }

    if (p.watched || p.code) card.append(renderCode(p));

    if (state.canConnect && p.watched) {
      const actions = el("footer", "project-actions");
      const scan = el("button", "btn btn-small", "Scan now");
      scan.type = "button";
      scan.dataset.act = "scan";
      actions.append(scan);
      if (p.source === "dashboard") {
        const stop = el("button", "btn btn-small btn-quiet", "Stop watching");
        stop.type = "button";
        stop.dataset.act = "disconnect";
        actions.append(stop);
      }
      actions.append(el("span", "project-msg"));
      actions.lastChild.setAttribute("role", "status");
      card.append(actions);
    }
    return card;
  }

  const SHOWN_CODE = 3;

  // Only the first sentence of a rule's message, so a card stays short; the full text is a tooltip.
  function shortMessage(text) {
    const s = String(text || "").split(/(?<=\.)\s/)[0];
    return s.length > 160 ? s.slice(0, 157) + "..." : s;
  }

  function codeItem(f) {
    const li = el("li", "problem code-item");
    li.append(el("span", "sev sev-" + f.severity, SEV_NAME[f.severity] || f.severity));
    const what = el("span", "problem-what");
    what.append(el("strong", null, f.ruleName));
    const where = f.path + ":" + f.line;
    const link = githubLink(f.url, where, "code-where");
    what.append(link || el("span", "code-where", where));
    const msg = el("span", "code-msg", shortMessage(f.message));
    msg.title = f.message;
    what.append(msg);
    li.append(what);
    return li;
  }

  function renderCode(p) {
    const box = el("section", "project-code");
    box.append(el("h4", "project-sub", "Code"));
    const c = p.code;
    if (!c) {
      box.append(el("p", "project-meta", "Not checked yet."));
      return box;
    }
    if (c.status === "running") {
      box.append(el("p", "project-meta", "Checking the code now. This takes about a minute."));
      return box;
    }
    if (c.status === "failed") {
      box.append(el("p", "project-why", c.error || "The code check failed."));
      return box;
    }
    const found = [...c.findings].sort(
      (a, b) => (SEVERITY_RANK[b.severity] || 0) - (SEVERITY_RANK[a.severity] || 0)
        || a.path.localeCompare(b.path) || a.line - b.line);
    if (found.length === 0) {
      box.append(el("p", "project-safe", "No risky code found" +
        (c.finishedAt ? " (checked " + ago(c.finishedAt) + ")." : ".")));
      return box;
    }
    const list = el("ul", "project-problems");
    found.slice(0, SHOWN_CODE).forEach((f) => list.append(codeItem(f)));
    box.append(list);
    if (found.length > SHOWN_CODE) {
      const more = el("details", "code-more");
      const extra = found.length - SHOWN_CODE;
      more.append(el("summary", null, "Show " + extra + " more code finding" + (extra === 1 ? "" : "s")));
      const rest = el("ul", "project-problems");
      found.slice(SHOWN_CODE).forEach((f) => rest.append(codeItem(f)));
      more.append(rest);
      box.append(more);
    }
    return box;
  }

  function emptyProjects() {
    const box = el("div", "onboard");
    box.append(el("h3", null, "No projects yet"));
    const steps = el("ol", "steps");
    if (state.canConnect) {
      steps.append(
        el("li", null, "Type a project above as owner/name, or paste its GitHub link."),
        el("li", null, "SupplyGuard reads its requirements.txt or package.json and scans it at once."),
        el("li", null, "Problems appear here with a Review fix link for each pull request it opens."));
    } else {
      steps.append(
        el("li", null, "Create a fine-grained GitHub token that may read your projects, and put it in SUPPLYGUARD_GITHUB_TOKEN."),
        el("li", null, "Start SupplyGuard with: java -jar supplyguard.jar run --dashboard 8080"),
        el("li", null, "Open that page and connect a project with the form above."));
    }
    box.append(steps);
    return box;
  }

  function renderProjects(data) {
    state.canConnect = Boolean(data.canConnect);
    state.alertChannels = Array.isArray(data.alertChannels) ? data.alertChannels : null;
    setConnectEnabled(state.canConnect);
    const box = $("#projects");
    if (box.contains(document.activeElement) && document.activeElement.matches("button")) {
      // Do not pull a button away from under the keyboard or a pending click; update next time.
      return;
    }
    const projects = [...(data.repos || [])].sort((a, b) => {
      const order = { danger: 0, warn: 1, error: 2, checking: 3, safe: 4, idle: 5 };
      return order[projectStatus(a).cls] - order[projectStatus(b).cls] || a.name.localeCompare(b.name);
    });
    const messages = new Map();
    const opened = new Set();
    for (const node of box.querySelectorAll(".project")) {
      const msg = node.querySelector(".project-msg");
      if (msg && msg.textContent) messages.set(node.dataset.repo, msg.textContent);
      const more = node.querySelector(".code-more");
      if (more && more.open) opened.add(node.dataset.repo);
    }
    box.replaceChildren(...(projects.length ? projects.map(renderProject) : [emptyProjects()]));
    for (const [repo, text] of messages) {
      const node = box.querySelector('.project[data-repo="' + CSS.escape(repo) + '"] .project-msg');
      if (node) node.textContent = text;
    }
    for (const repo of opened) {
      const node = box.querySelector('.project[data-repo="' + CSS.escape(repo) + '"] .code-more');
      if (node) node.open = true;
    }
    const watched = projects.filter((p) => p.watched).length;
    $("#projects-hint").textContent = watched
      ? watched + (watched === 1 ? " project is" : " projects are") +
        " watched and checked for new commits every 2 minutes. Problems come from each project's latest scan."
      : "Connect a project to start. Projects you only see in the history were scanned before but are not watched now.";
  }

  async function change(path, body) {
    const res = await fetch(path, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
      cache: "no-store",
    });
    let data = {};
    try {
      data = await res.json();
    } catch (e) {
      data = {};
    }
    if (!res.ok) throw new Error(data.error || "SupplyGuard answered " + res.status);
    return data;
  }

  function setConnectEnabled(on) {
    const form = $("#connect");
    for (const node of form.querySelectorAll("input, button")) {
      if (node.id !== "connect-btn" || !form.classList.contains("busy")) node.disabled = !on;
    }
    form.classList.toggle("off", !on);
    if (!on && !$("#connect-msg").textContent) {
      $("#connect-msg").textContent =
        "This page only reads a database file. Start SupplyGuard with 'run --dashboard 8080' to connect projects.";
    }
  }

  function initProjects() {
    const form = $("#connect");
    const msg = $("#connect-msg");
    form.addEventListener("submit", async (e) => {
      e.preventDefault();
      if (form.classList.contains("busy")) return;
      const repo = form.elements.repo.value.trim();
      if (!repo) {
        msg.className = "connect-msg bad";
        msg.textContent = "Type a project as owner/name, for example octocat/hello-world.";
        form.elements.repo.focus();
        return;
      }
      const test = {
        image: form.elements.image.value.trim(),
        install: form.elements.install.value.trim(),
        run: form.elements.run.value.trim(),
      };
      const btn = $("#connect-btn");
      form.classList.add("busy");
      btn.disabled = true;
      btn.textContent = "Connecting";
      msg.className = "connect-msg";
      msg.textContent = "Asking GitHub about " + repo + "…";
      try {
        const body = test.image || test.install || test.run ? { repo, test } : { repo };
        const done = await change("/api/repos/connect", body);
        msg.className = "connect-msg good";
        msg.textContent = "Connected " + done.repo + " (" + done.manifests.join(", ") +
          ", branch " + done.defaultBranch + "). The first scan has started.";
        form.reset();
        refreshNow();
      } catch (err) {
        msg.className = "connect-msg bad";
        msg.textContent = err.message;
        form.elements.repo.focus();
      } finally {
        form.classList.remove("busy");
        btn.disabled = !state.canConnect;
        btn.textContent = "Connect";
      }
    });

    $("#projects").addEventListener("click", async (e) => {
      const btn = e.target.closest("button[data-act]");
      if (!btn || btn.disabled) return;
      const card = btn.closest(".project");
      const repo = card.dataset.repo;
      const note = card.querySelector(".project-msg");
      if (btn.dataset.act === "disconnect" && btn.dataset.armed !== "yes") {
        // A second click confirms, so one stray click never stops watching a project.
        btn.dataset.armed = "yes";
        btn.textContent = "Click again to stop";
        setTimeout(() => {
          if (btn.isConnected) {
            btn.dataset.armed = "";
            btn.textContent = "Stop watching";
          }
        }, 4000);
        return;
      }
      btn.disabled = true;
      note.className = "project-msg";
      note.textContent = btn.dataset.act === "scan" ? "Starting a scan…" : "Stopping…";
      try {
        if (btn.dataset.act === "scan") {
          await change("/api/repos/scan", { repo });
          note.textContent = "Scan started. Results appear here in a moment.";
        } else {
          await change("/api/repos/disconnect", { repo });
          note.textContent = "No longer watched. Its history stays.";
        }
        btn.blur();
        refreshNow();
      } catch (err) {
        note.className = "project-msg bad";
        note.textContent = err.message;
        btn.disabled = false;
      }
    });
  }

  // ---- findings ----------------------------------------------------------

  // Code findings from every project's latest code check, tagged with the project's name.
  function allCodeFindings(reposData) {
    const out = [];
    for (const p of (reposData && reposData.repos) || []) {
      for (const f of codeFindings(p)) out.push(Object.assign({ repo: p.name }, f));
    }
    return out;
  }

  function codeRow(f) {
    const row = el("div", "finding finding-code");
    row.append(el("span", "sev sev-" + f.severity, f.severity));
    const what = el("span", "pkg", f.ruleName);
    row.append(what);
    const meta = el("div", "meta");
    const where = f.path + ":" + f.line;
    meta.append(githubLink(f.url, where, "code-where") || el("span", "code-where", where));
    if (f.cwe) meta.append(el("span", "adv", f.cwe));
    const msg = el("span", "code-msg", shortMessage(f.message));
    msg.title = f.message;
    meta.append(msg);
    row.append(meta);
    return row;
  }

  function renderFindings(findings, reposData) {
    const box = $("#repos");
    box.replaceChildren();
    const code = allCodeFindings(reposData);
    const repos = [...new Set(findings.map((f) => f.repo).concat(code.map((f) => f.repo)))].sort();
    setText("findings", findings.length + code.length);
    setText("repos", repos.length);
    updateRepoFilter([...new Set(findings.map((f) => f.repo))].sort());
    if (findings.length === 0 && code.length === 0) {
      const empty = el("div", "empty");
      empty.append(el("strong", null, "No security problems found yet"));
      empty.append("Problems appear here as soon as a project is checked. To try it with made-up projects, run: ");
      empty.append(el("code", null, "java -jar target/supplyguard.jar simulate --rate 10 --dashboard 8080"));
      box.append(empty);
      return;
    }
    for (const repo of repos) {
      const items = findings
        .filter((f) => f.repo === repo)
        .sort((a, b) =>
          (SEVERITY_RANK[b.severity] || 0) - (SEVERITY_RANK[a.severity] || 0) ||
          (b.cvss || 0) - (a.cvss || 0) ||
          a.package.localeCompare(b.package));
      const codeItems = code
        .filter((f) => f.repo === repo)
        .sort((a, b) =>
          (SEVERITY_RANK[b.severity] || 0) - (SEVERITY_RANK[a.severity] || 0) ||
          a.path.localeCompare(b.path) || a.line - b.line);
      const card = el("article", "repo");
      card.setAttribute("aria-label", repo);
      const head = el("div", "repo-head");
      head.append(el("h3", "repo-name", repo));
      const counts = {};
      for (const f of items.concat(codeItems)) counts[f.severity] = (counts[f.severity] || 0) + 1;
      head.append(el("span", "repo-counts", Object.keys(SEVERITY_RANK)
        .filter((k) => counts[k])
        .map((k) => counts[k] + " " + k.toLowerCase())
        .join(" · ")));
      card.append(head);

      for (const f of items) {
        const row = el("div", "finding");
        row.append(el("span", "sev sev-" + f.severity, f.severity));
        const pkg = el("span", "pkg", f.package);
        pkg.append(el("span", "ver", "@" + f.version));
        if (!f.direct) pkg.title = "Not used directly: another library brings it in";
        row.append(pkg);
        const meta = el("div", "meta");
        const adv = el("span", "adv", f.advisory + (f.cvss !== null && f.cvss !== undefined ? " · risk score " + f.cvss + "/10" : ""));
        meta.append(adv);
        const reach = el("span", "reach-cell");
        reach.append(el("span", "reach reach-" + f.reachability), REACH_NAME[f.reachability] || f.reachability);
        meta.append(reach);
        const chips = el("span", "chips");
        const kinds = (f.done || []).filter((d) => d !== "WRITE_LOG");
        if (kinds.length === 0) {
          chips.append(el("span", "chip", (f.done || []).includes("WRITE_LOG") ? "Noted only" : "Not handled yet"));
        } else {
          for (const d of kinds) chips.append(el("span", "chip chip-strong", ACTION_NAME[d] || d));
        }
        meta.append(chips);
        row.append(meta);
        card.append(row);
      }
      if (codeItems.length > 0) card.append(el("h4", "repo-sub", "In the code"));
      for (const f of codeItems) card.append(codeRow(f));
      box.append(card);
    }
  }

  function updateRepoFilter(repos) {
    if (repos.join(",") === state.repos.join(",")) return;
    state.repos = repos;
    const group = $("#repo-filter");
    group.replaceChildren();
    for (const r of ["", ...repos]) {
      const b = el("button", "seg", r === "" ? "All" : r.split("/").pop());
      b.type = "button";
      b.dataset.repo = r;
      if (r) b.title = r;
      b.setAttribute("aria-pressed", String(r === state.repo));
      b.addEventListener("click", () => {
        state.repo = r;
        for (const other of group.querySelectorAll(".seg")) {
          other.setAttribute("aria-pressed", String(other.dataset.repo === r));
        }
        state.seen.clear();
        refreshNow();
      });
      group.append(b);
    }
  }

  // ---- policy ------------------------------------------------------------

  function codeSpans(text) {
    const frag = document.createDocumentFragment();
    for (const part of text.split(/(\s+)/)) {
      if (KEYWORDS.has(part)) frag.append(el("strong", "kw", part));
      else frag.append(part);
    }
    return frag;
  }

  function renderPolicy(data) {
    const p = data.policy;
    const list = $("#policy");
    if (!p) {
      if (state.policyHash !== "none") {
        list.replaceChildren(el("li", "empty-policy", "No rules are in use yet."));
        state.policyHash = "none";
      }
      return;
    }
    state.policyLines = p.lines || [];
    state.policyHash = p.hash;
    $("#policy-meta").textContent =
      "For each problem, the rules are read from the top. The first rule that fits decides what to do. A ×N badge shows how many of the latest decisions that rule made.";
    paintPolicy();
  }

  function paintPolicy() {
    const list = $("#policy");
    if (!state.policyLines.length) return;
    list.replaceChildren();
    for (const line of state.policyLines) {
      const li = el("li", line.comment ? "comment" : null);
      li.append(el("span", "ln", line.n));
      const code = el("span", "code");
      code.append(line.comment ? line.text : codeSpans(line.text));
      li.append(code);
      const n = state.hits.get(line.n) || 0;
      if (n > 0 && !line.comment) {
        li.classList.add("fired");
        li.append(el("span", "hits", "×" + fmt(n)));
      } else {
        li.append(el("span"));
      }
      list.append(li);
    }
  }

  // ---- audit -------------------------------------------------------------

  function renderAudit(data) {
    const tbody = $("#audit tbody");
    tbody.replaceChildren();
    const rows = data.rows || [];
    state.hits = new Map();
    if (rows.length === 0) {
      const tr = el("tr", "empty-row");
      const td = el("td", null, state.repo ? "Nothing done for this project yet." : "Nothing recorded yet.");
      td.colSpan = 8;
      tr.append(td);
      tbody.append(tr);
    }
    for (const r of rows) {
      const tr = el("tr");
      if (!state.first && state.seen.size > 0 && !state.seen.has(r.id)) {
        tr.classList.add("fresh");
        requestAnimationFrame(() => requestAnimationFrame(() => tr.classList.remove("fresh")));
      }
      state.seen.add(r.id);
      tr.append(el("td", "when", clock(r.time)));
      tr.append(el("td", "mono", r.repo));
      const f = splitFinding(r.findingId);
      const fc = el("td");
      const fcin = el("div", "finding-cell");
      fcin.append(el("span", "pkg", f.pkg), el("span", "adv", f.advisory));
      fc.append(fcin);
      tr.append(fc);
      const action = el("td", null, ACTION_NAME[r.action] || r.action);
      const link = /https:\/\/\S+/.exec(r.detail || "");
      if (r.outcome === "FAILED" || r.outcome === "BLOCKED") {
        action.append(el("span", "detail", r.detail));
      } else if (link) {
        action.append(el("span", "detail", link[0]));
      }
      tr.append(action);
      const out = el("td");
      out.append(el("span", "out out-" + r.outcome, OUTCOME_NAME[r.outcome] || r.outcome));
      tr.append(out);
      const lines = r.ruleLines || [];
      for (const n of lines) state.hits.set(n, (state.hits.get(n) || 0) + 1);
      tr.append(el("td", "mono", lines.length ? "line " + lines.join(", ") : "no rule"));
      const hash = el("td", "mono", String(r.policyHash).slice(0, 8));
      hash.title = r.policyHash;
      tr.append(hash);
      tr.append(el("td", "mono", r.eventId));
      tbody.append(tr);
    }
    const hidden = data.duplicatesHidden || 0;
    $("#audit-note").textContent =
      "Newest first. Each row is one action and the rule that chose it." +
      (hidden > 0 ? " " + fmt(hidden) + " skipped repeats are hidden." : "");
    paintPolicy();
  }

  // ---- status and polling -----------------------------------------------

  function setStatus(kind, text) {
    $("#status").dataset.state = kind;
    $("#status-text").textContent = text;
    document.body.classList.toggle("stale", kind === "stale");
  }

  function auditPath() {
    const params = new URLSearchParams({ limit: "150" });
    if (state.repo) params.set("repo", state.repo);
    if (state.showRepeats) params.set("duplicates", "show");
    return "/api/audit?" + params.toString();
  }

  async function poll() {
    if (state.inFlight) state.inFlight.abort();
    const ctrl = new AbortController();
    state.inFlight = ctrl;
    const timeout = setTimeout(() => ctrl.abort(), TIMEOUT_MS);
    try {
      const [repos, summary, findings, audit, policy] = await Promise.all([
        getJson("/api/repos", ctrl.signal),
        getJson("/api/summary", ctrl.signal),
        getJson("/api/findings", ctrl.signal),
        getJson(auditPath(), ctrl.signal),
        getJson("/api/policy", ctrl.signal),
      ]);
      renderProjects(repos);
      renderSummary(summary);
      renderFindings(findings, repos);
      renderPolicy(policy);
      renderAudit(audit);
      state.first = false;
      state.lastOk = new Date();
      setStatus("live", "Live · " + clock(state.lastOk.toISOString()));
    } catch (err) {
      if (ctrl.signal.aborted && state.inFlight !== ctrl) return; // replaced by a newer request
      setStatus("stale", state.lastOk
        ? "Not connected. Showing data from " + clock(state.lastOk.toISOString())
        : "Cannot reach SupplyGuard. Trying again");
    } finally {
      clearTimeout(timeout);
      if (state.inFlight === ctrl) state.inFlight = null;
    }
  }

  function schedule() {
    clearTimeout(state.timer);
    if (state.paused || document.hidden) return;
    state.timer = setTimeout(async () => {
      await poll();
      schedule();
    }, POLL_MS);
  }

  async function refreshNow() {
    clearTimeout(state.timer);
    await poll();
    schedule();
  }

  // ---- pages -------------------------------------------------------------
  // One document, several pages: "#/findings" shows the findings page and so on. Hashes that
  // do not start with "#/" (the skip link) are ordinary in-page jumps and leave the page alone.

  const PAGES = {
    overview: { title: "", lede: "" },
    findings: {
      title: "Problems",
      lede: "Security problems in your projects: libraries with known holes and risky places in your own code, how serious each is, and what was done.",
    },
    policy: {
      title: "Rules",
      lede: "The rules that decide what to do about each problem, and how often each one was used.",
    },
    actions: {
      title: "Actions & alerts",
      lede: "What SupplyGuard did, whether it worked, and where alerts and daily reports stand.",
    },
    audit: {
      title: "History",
      lede: "Every decision ever made, newest first, with the rule behind it. Nothing here can be changed.",
    },
    help: {
      title: "Help",
      lede: "What SupplyGuard does and what every word on these pages means.",
    },
  };

  function currentPage() {
    const m = /^#\/([a-z]*)$/.exec(location.hash);
    if (!m) return null;
    return PAGES[m[1]] ? m[1] : "overview";
  }

  function showPage(moveFocus) {
    const hashPage = currentPage();
    const routed = document.documentElement.classList.contains("routed");
    if (hashPage === null && location.hash && routed) return; // an in-page jump
    const page = hashPage || "overview";
    document.documentElement.classList.add("routed");
    document.body.dataset.route = page;
    for (const node of document.querySelectorAll("[data-page]")) {
      node.classList.toggle("on", node.dataset.page.split(" ").includes(page));
    }
    for (const link of document.querySelectorAll(".nav-links a[data-route]")) {
      if (link.dataset.route === page) link.setAttribute("aria-current", "page");
      else link.removeAttribute("aria-current");
    }
    const info = PAGES[page];
    if (page !== "overview") {
      $("#page-title").textContent = info.title;
      $("#page-lede").textContent = info.lede;
    }
    document.title = page === "overview" ? "SupplyGuard" : info.title + " · SupplyGuard";
    if (moveFocus) {
      window.scrollTo(0, 0);
      (page === "overview" ? $(".wordmark") : $("#page-title")).focus({ preventScroll: true });
    }
  }

  function init() {
    showPage(false);
    initProjects();
    window.addEventListener("hashchange", () => showPage(true));
    const pause = $("#pause");
    pause.addEventListener("click", () => {
      state.paused = !state.paused;
      pause.setAttribute("aria-pressed", String(state.paused));
      pause.textContent = state.paused ? "Resume updates" : "Pause updates";
      document.body.classList.toggle("paused", state.paused);
      if (state.paused) {
        clearTimeout(state.timer);
        setStatus("paused", "Paused");
      } else {
        refreshNow();
      }
    });
    $("#show-repeats").addEventListener("change", (e) => {
      state.showRepeats = e.target.checked;
      state.seen.clear();
      refreshNow();
    });
    document.addEventListener("visibilitychange", () => {
      if (!document.hidden && !state.paused) refreshNow();
    });
    refreshNow();
  }

  init();
})();
