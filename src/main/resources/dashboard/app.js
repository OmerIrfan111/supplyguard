// SupplyGuard operator view. Read only. Every value from the server is inserted with
// textContent, never as HTML: repository names, advisory facts and policy text are untrusted.
"use strict";

(() => {
  const POLL_MS = 2000;
  const TIMEOUT_MS = 4000;
  const SEVERITY_RANK = { CRITICAL: 4, HIGH: 3, MEDIUM: 2, LOW: 1 };
  const ACTION_NAME = {
    OPEN_FIX_PR: "Fix PR",
    OPEN_TICKET: "Ticket",
    SEND_ALERT: "Alert",
    WRITE_LOG: "Log",
  };
  const OUTCOME_NAME = {
    SUCCEEDED: "Done",
    DUPLICATE: "Repeat",
    FAILED: "Failed",
    BLOCKED: "Blocked",
  };
  const REACH_NAME = {
    REACHABLE: "Reachable",
    UNKNOWN: "Unknown",
    NOT_REACHABLE: "Not reachable",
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
    $("#report-note").textContent =
      "Alerts go to GitHub issues and Slack through an outbox, so an outage only delays them. " +
      (r.latest ? "Latest daily report: " + r.latest + "." : "No daily report made yet.");

    const line = $("#policy-line");
    line.replaceChildren();
    if (s.policy) {
      line.append("Policy ");
      const hash = el("span", "mono", s.policy.hash.slice(0, 12));
      hash.title = s.policy.hash;
      line.append(hash, " · " + s.policy.rules + " rules · active since " + clock(s.policy.activatedAt));
    } else {
      line.textContent = "No policy loaded yet";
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

  // ---- findings ----------------------------------------------------------

  function renderFindings(findings) {
    const box = $("#repos");
    box.replaceChildren();
    const repos = [...new Set(findings.map((f) => f.repo))].sort();
    setText("findings", findings.length);
    setText("repos", repos.length);
    updateRepoFilter(repos);
    if (findings.length === 0) {
      const empty = el("div", "empty");
      empty.append(el("strong", null, "No findings yet"));
      empty.append("Findings appear as soon as events are processed. To start a demonstration run: ");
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
      const card = el("article", "repo");
      card.setAttribute("aria-label", repo);
      const head = el("div", "repo-head");
      head.append(el("h3", "repo-name", repo));
      const counts = {};
      for (const f of items) counts[f.severity] = (counts[f.severity] || 0) + 1;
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
        if (!f.direct) pkg.title = "Transitive dependency";
        row.append(pkg);
        const meta = el("div", "meta");
        const adv = el("span", "adv", f.advisory + (f.cvss !== null && f.cvss !== undefined ? " · CVSS " + f.cvss : ""));
        meta.append(adv);
        const reach = el("span", "reach-cell");
        reach.append(el("span", "reach reach-" + f.reachability), REACH_NAME[f.reachability] || f.reachability);
        meta.append(reach);
        const chips = el("span", "chips");
        const kinds = (f.done || []).filter((d) => d !== "WRITE_LOG");
        if (kinds.length === 0) {
          chips.append(el("span", "chip", (f.done || []).includes("WRITE_LOG") ? "Logged only" : "Pending"));
        } else {
          for (const d of kinds) chips.append(el("span", "chip chip-strong", ACTION_NAME[d] || d));
        }
        meta.append(chips);
        row.append(meta);
        card.append(row);
      }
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
        list.replaceChildren(el("li", "empty-policy", "No policy is active yet."));
        state.policyHash = "none";
      }
      return;
    }
    state.policyLines = p.lines || [];
    state.policyHash = p.hash;
    $("#policy-meta").textContent =
      "Rules run top to bottom; the first match wins. Marked lines made decisions in the latest audit rows (×N times).";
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
      const td = el("td", null, state.repo ? "No actions for this repository yet." : "No actions recorded yet.");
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
      tr.append(el("td", "mono", lines.length ? "line " + lines.join(", ") : "none"));
      const hash = el("td", "mono", String(r.policyHash).slice(0, 8));
      hash.title = r.policyHash;
      tr.append(hash);
      tr.append(el("td", "mono", r.eventId));
      tbody.append(tr);
    }
    const hidden = data.duplicatesHidden || 0;
    $("#audit-note").textContent =
      "Newest first. Each row is one action and the rule that chose it." +
      (hidden > 0 ? " " + fmt(hidden) + " repeats hidden." : "");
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
      const [summary, findings, audit, policy] = await Promise.all([
        getJson("/api/summary", ctrl.signal),
        getJson("/api/findings", ctrl.signal),
        getJson(auditPath(), ctrl.signal),
        getJson("/api/policy", ctrl.signal),
      ]);
      renderSummary(summary);
      renderFindings(findings);
      renderPolicy(policy);
      renderAudit(audit);
      state.first = false;
      state.lastOk = new Date();
      setStatus("live", "Live · " + clock(state.lastOk.toISOString()));
    } catch (err) {
      if (ctrl.signal.aborted && state.inFlight !== ctrl) return; // replaced by a newer request
      setStatus("stale", state.lastOk
        ? "Disconnected, data from " + clock(state.lastOk.toISOString())
        : "Cannot reach SupplyGuard, retrying");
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
      title: "Findings",
      lede: "Every vulnerable dependency per repository, with severity, CVSS score, reachability and what was done about it.",
    },
    policy: {
      title: "Policy",
      lede: "The policy in force, line by line, and how many of the latest decisions each rule made.",
    },
    actions: {
      title: "Actions & alerts",
      lede: "What the agent did for each kind of action, and where its alerts and daily reports stand.",
    },
    audit: {
      title: "Audit trail",
      lede: "One row per action, newest first, with the event, the rule lines and the policy version behind it.",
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
    window.addEventListener("hashchange", () => showPage(true));
    const pause = $("#pause");
    pause.addEventListener("click", () => {
      state.paused = !state.paused;
      pause.setAttribute("aria-pressed", String(state.paused));
      pause.textContent = state.paused ? "Resume updates" : "Pause updates";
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
