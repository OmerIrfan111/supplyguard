// SupplyGuard operator view. Read only. Every value from the server is inserted with
// textContent, never as HTML: repository names and advisory facts are untrusted.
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

  const state = {
    paused: false,
    repo: "",
    showRepeats: false,
    lastOk: null,
    seen: new Set(),
    firstAudit: true,
    timer: null,
    inFlight: null,
    repos: [],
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

  // ---- rendering -------------------------------------------------------

  function setCount(key, value) {
    const node = document.querySelector('.flow .n[data-k="' + key + '"]');
    if (!node) return;
    const text = fmt(value);
    if (node.textContent !== text) {
      node.textContent = text;
      if (!state.firstAudit) {
        node.classList.add("tick");
        requestAnimationFrame(() => requestAnimationFrame(() => node.classList.remove("tick")));
      }
    }
    node.classList.toggle("nonzero", Number(value) > 0);
  }

  function renderSummary(s) {
    const q = s.queue || {};
    setCount("queued", q.queued);
    setCount("leased", q.leased);
    setCount("done", q.done);
    setCount("dead", q.dead);
    setCount("decisions", s.decisions);
    let ran = 0, repeat = 0, failed = 0;
    const actions = s.actions || {};
    for (const a of Object.keys(actions)) {
      ran += actions[a].SUCCEEDED || 0;
      repeat += actions[a].DUPLICATE || 0;
      failed += (actions[a].FAILED || 0);
    }
    setCount("ran", ran);
    setCount("repeat", repeat);
    setCount("failed", failed);
    $(".live-stage").classList.toggle("active", Number(q.leased) > 0);

    const policy = $("#policy");
    policy.replaceChildren();
    if (s.policy) {
      policy.append("Policy ");
      const hash = el("span", "mono", s.policy.hash.slice(0, 12));
      hash.title = s.policy.hash;
      policy.append(hash, ", " + s.policy.rules + " rules, active since " + clock(s.policy.activatedAt));
    } else {
      policy.textContent = "No policy loaded yet";
    }

    const tbody = $("#matrix tbody");
    tbody.replaceChildren();
    for (const a of Object.keys(ACTION_NAME)) {
      const row = actions[a] || {};
      const tr = el("tr");
      const th = el("th", null, ACTION_NAME[a]);
      th.scope = "row";
      tr.append(th);
      for (const o of ["SUCCEEDED", "DUPLICATE", "FAILED", "BLOCKED"]) {
        const v = row[o] || 0;
        let cls = "num";
        if (v === 0) cls += " zero";
        else if (o === "FAILED" || o === "BLOCKED") cls += " bad";
        tr.append(el("td", cls, fmt(v)));
      }
      tbody.append(tr);
    }
  }

  function renderFindings(findings) {
    const box = $("#repos");
    box.replaceChildren();
    const repos = [...new Set(findings.map((f) => f.repo))].sort();
    updateRepoFilter(repos);
    if (findings.length === 0) {
      const empty = el("div", "empty");
      empty.append(el("strong", null, "No findings yet"));
      empty.append("Findings appear here as soon as events are processed. To start a demonstration run:");
      empty.append(el("br"));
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
      const section = el("article", "repo");
      section.setAttribute("aria-label", repo);
      const head = el("div", "repo-head");
      head.append(el("h3", "repo-name", repo));
      const counts = {};
      for (const f of items) counts[f.severity] = (counts[f.severity] || 0) + 1;
      const summary = Object.keys(SEVERITY_RANK)
        .filter((k) => counts[k])
        .map((k) => counts[k] + " " + k.toLowerCase())
        .join(" · ");
      head.append(el("span", "repo-counts", summary));
      section.append(head);

      for (const f of items) {
        const row = el("div", "finding");
        row.append(el("span", "sev sev-" + f.severity, f.severity));
        const pkg = el("span", "pkg", f.package);
        pkg.append(el("span", "ver", "@" + f.version));
        if (!f.direct) pkg.title = "Transitive dependency";
        row.append(pkg);
        const adv = el("span", "adv", f.advisory);
        if (f.cvss !== null && f.cvss !== undefined) adv.title = "CVSS " + f.cvss;
        row.append(adv);
        const reach = el("span", "reach-cell");
        reach.append(el("span", "reach reach-" + f.reachability), REACH_NAME[f.reachability] || f.reachability);
        row.append(reach);
        const done = el("span", "done");
        const kinds = (f.done || []).filter((d) => d !== "WRITE_LOG");
        if (kinds.length === 0) {
          done.append(el("span", "chip", (f.done || []).includes("WRITE_LOG") ? "Logged only" : "Pending"));
        } else {
          for (const d of kinds) done.append(el("span", "chip chip-strong", ACTION_NAME[d] || d));
        }
        row.append(done);
        section.append(row);
      }
      box.append(section);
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
        state.firstAudit = true;
        refreshNow();
      });
      group.append(b);
    }
  }

  function renderAudit(data) {
    const tbody = $("#audit tbody");
    tbody.replaceChildren();
    const rows = data.rows || [];
    if (rows.length === 0) {
      const tr = el("tr", "empty-row");
      const td = el("td", null, state.repo ? "No actions for this repository yet." : "No actions recorded yet.");
      td.colSpan = 8;
      tr.append(td);
      tbody.append(tr);
    }
    for (const r of rows) {
      const tr = el("tr");
      if (!state.firstAudit && !state.seen.has(r.id)) {
        tr.classList.add("fresh");
        requestAnimationFrame(() => requestAnimationFrame(() => tr.classList.remove("fresh")));
      }
      state.seen.add(r.id);
      tr.append(el("td", "when", clock(r.time)));
      tr.append(el("td", "mono", r.repo));
      const f = splitFinding(r.findingId);
      const fc = el("td", "finding-cell");
      fc.append(el("span", "pkg", f.pkg), el("span", "adv", f.advisory));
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
    state.firstAudit = false;
  }

  // ---- status and polling ---------------------------------------------

  function setStatus(kind, text) {
    const s = $("#status");
    s.dataset.state = kind;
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
      const [summary, findings, audit] = await Promise.all([
        getJson("/api/summary", ctrl.signal),
        getJson("/api/findings", ctrl.signal),
        getJson(auditPath(), ctrl.signal),
      ]);
      renderSummary(summary);
      renderFindings(findings);
      renderAudit(audit);
      state.lastOk = new Date();
      setStatus("live", "Live, updated " + clock(state.lastOk.toISOString()));
    } catch (err) {
      if (ctrl.signal.aborted && state.inFlight !== ctrl) return; // replaced by a newer request
      const since = state.lastOk
        ? "Disconnected. Showing data from " + clock(state.lastOk.toISOString()) + ", retrying"
        : "Cannot reach SupplyGuard, retrying";
      setStatus("stale", since);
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

  function init() {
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
      state.firstAudit = true;
      refreshNow();
    });
    document.addEventListener("visibilitychange", () => {
      if (!document.hidden && !state.paused) refreshNow();
    });
    refreshNow();
  }

  init();
})();
