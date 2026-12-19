// Builds docs/demo/SupplyGuard-Presentation.pptx: the final presentation in the dashboard's
// neo-brutalist style. Structure: the project, one slide per concept of the course brief, the
// grading rubric, quality evidence, then the demo as real screenshots.
// Usage (needs pptxgenjs):
//   node docs/demo/build-presentation.js <repo dir> <screenshot dir> <diagram dir>
// The screenshot dir holds the demo PNGs named in DEMO below; the diagram dir holds the rendered
// UML diagrams (SG-04-2.png components, SG-04-3 to 5 the three class diagrams).
const path = require("path");
const fs = require("fs");
const pptxgen = require("pptxgenjs");

const [REPO, SHOTS, DIAG] = process.argv.slice(2);
const OUT = path.join(REPO, "docs", "demo", "SupplyGuard-Presentation.pptx");

const K = {
  ink: "1E1219", paper: "FDF8FB", pink: "F57BD0", pinkSoft: "FDC8EC",
  purple: "A991F7", purpleSoft: "DCD2FB", yellow: "F8F18A", teal: "8FD6D6",
  orange: "F79A4F", red: "F56B5A", green: "74D98C", ink2: "4A3A44",
};
const HEAD = "Arial Black", BODY = "Arial", MONO = "Consolas";

const pres = new pptxgen();
pres.layout = "LAYOUT_WIDE"; // 13.33 x 7.5
pres.title = "SupplyGuard";
pres.author = "Omer Irfan, Ali Abdullah, Musa Nadeem";
pres.theme = { headFontFace: HEAD, bodyFontFace: BODY };
pres.defineSlideMaster({
  title: "PINK",
  background: { color: K.pink },
  objects: [],
  slideNumber: { x: 12.55, y: 7.0, w: 0.5, h: 0.3, fontFace: BODY, fontSize: 11, color: K.ink },
});

// The motif: an ink box with a hard offset shadow.
let n = 0;
function box(slide, x, y, w, h, fill, opts = {}) {
  const off = opts.shadow === undefined ? 0.09 : opts.shadow;
  n++;
  if (off > 0) slide.addShape(pres.shapes.RECTANGLE, { x: x + off, y: y + off, w, h, fill: { color: K.ink }, line: { color: K.ink, width: 0 }, objectName: "shadow" + n });
  slide.addShape(pres.shapes.RECTANGLE, { x, y, w, h, fill: { color: fill }, line: { color: K.ink, width: opts.line || 2.5 }, objectName: "box" + n });
}
function text(slide, t, o) {
  slide.addText(t, Object.assign({ isTextBox: true, fontFace: BODY, color: K.ink, margin: 0, valign: "top" }, o));
}
function frame(slide, title, size = 32) {
  box(slide, 0.45, 0.4, 12.4, 6.55, K.paper, { shadow: 0.12, line: 3 });
  text(slide, title.toUpperCase(), { x: 0.85, y: 0.62, w: 11.6, h: 0.8, fontFace: HEAD, fontSize: size, valign: "middle", fit: "shrink" });
}
// "**bold**" and "`code`" inside one string become runs.
function runs(t, base = {}) {
  const out = [];
  t.split(/(\*\*[^*]+\*\*|`[^`]+`)/).filter(Boolean).forEach((p) => {
    if (p.startsWith("**")) out.push({ text: p.slice(2, -2), options: { ...base, bold: true } });
    else if (p.startsWith("`")) out.push({ text: p.slice(1, -1), options: { ...base, fontFace: MONO } });
    else out.push({ text: p, options: { ...base } });
  });
  return out;
}
function bullets(items, size = 15, after = 7) {
  const out = [];
  items.forEach((t, i) => {
    const r = runs(t, { fontSize: size });
    r[0].options = { ...r[0].options, bullet: { indent: 16 }, paraSpaceAfter: after };
    if (i < items.length - 1) r[r.length - 1].options = { ...r[r.length - 1].options, breakLine: true };
    out.push(...r);
  });
  return out;
}
function chip(slide, x, y, fill, label, color = K.ink) {
  const w = Math.max(1.0, 0.095 * label.length + 0.45);
  box(slide, x, y, w, 0.4, fill, { shadow: fill === K.ink ? 0 : 0.04, line: 1.75 });
  text(slide, label, { x, y, w, h: 0.4, fontSize: 12, bold: true, align: "center", valign: "middle", color });
  return x + w + 0.18;
}
function imgSize(file) {
  const b = fs.readFileSync(file);
  return [b.readUInt32BE(16), b.readUInt32BE(20)];
}
function fitImage(slide, file, x, y, maxW, maxH, alt, framed = true) {
  const [iw, ih] = imgSize(file);
  const k = Math.min(maxW / iw, maxH / ih);
  const w = iw * k, h = ih * k;
  const ix = x + (maxW - w) / 2, iy = y + (maxH - h) / 2;
  if (framed) box(slide, ix - 0.04, iy - 0.04, w + 0.08, h + 0.08, K.paper);
  slide.addImage({ path: file, x: ix, y: iy, w, h, altText: alt });
  return { x: ix, y: iy, w, h };
}
function table(slide, rows, colW, y, size, monoCol = -1) {
  const data = rows.map((r, ri) => r.map((c, ci) => ({
    text: c,
    options: ri === 0
      ? { bold: true, color: K.paper, fill: { color: K.ink }, fontSize: size }
      : { bold: ci === 0, fill: { color: ri % 2 ? K.paper : K.pinkSoft }, fontSize: size, fontFace: ci === monoCol && /\//.test(c) && !/:/.test(c) ? MONO : BODY },
  })));
  slide.addTable(data, { x: 0.85, y, w: colW.reduce((a, b) => a + b, 0), colW, fontFace: BODY, color: K.ink, valign: "middle", border: { type: "solid", pt: 1.5, color: K.ink }, margin: 0.07 });
}

const MASCOT =
  '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 210 220">' +
  '<path d="M168 150c18-4 28-22 24-44" fill="none" stroke="#b3226e" stroke-width="4" stroke-linecap="round"/>' +
  '<circle cx="191" cy="98" r="11" fill="#f7a9cf" stroke="#b3226e" stroke-width="3.5"/>' +
  '<rect x="32" y="70" width="140" height="138" rx="62" fill="#f7a9cf" stroke="#b3226e" stroke-width="5"/>' +
  '<path d="M40 86c4-44 32-70 62-70s58 26 62 70Z" fill="#8fd6d6" stroke="#1e1219" stroke-width="5" stroke-linejoin="round"/>' +
  '<rect x="26" y="80" width="152" height="16" rx="8" fill="#1e1219"/>' +
  '<path d="M102 30 88 35v10c0 9 6 14 14 17 8-3 14-8 14-17V35Z" fill="#f8f18a" stroke="#1e1219" stroke-width="3.5"/>' +
  '<path d="m95 45 5 5 8-9" fill="none" stroke="#1e1219" stroke-width="3.5" stroke-linecap="round"/>' +
  '<circle cx="80" cy="132" r="16" fill="#fdf8fb" stroke="#b3226e" stroke-width="3.5"/>' +
  '<circle cx="124" cy="132" r="16" fill="#fdf8fb" stroke="#b3226e" stroke-width="3.5"/>' +
  '<circle cx="82" cy="139" r="6.5" fill="#1e1219"/><circle cx="126" cy="139" r="6.5" fill="#1e1219"/>' +
  '<path d="M64 132a16 16 0 0 1 32 0Z" fill="#e872ad" stroke="#b3226e" stroke-width="3.5"/>' +
  '<path d="M108 132a16 16 0 0 1 32 0Z" fill="#e872ad" stroke="#b3226e" stroke-width="3.5"/>' +
  '<ellipse cx="56" cy="162" rx="11" ry="6.5" fill="#ec6fa9"/><ellipse cx="148" cy="162" rx="11" ry="6.5" fill="#ec6fa9"/>' +
  '<path d="M90 172c9 6 20 5 27-4" fill="none" stroke="#b3226e" stroke-width="4.5" stroke-linecap="round"/></svg>';
const MASCOT_DATA = "image/svg+xml;base64," + Buffer.from(MASCOT).toString("base64");

function splitFrame(s) {
  box(s, 0.45, 0.4, 12.4, 6.55, K.paper, { shadow: 0.12, line: 3 });
  s.addShape(pres.shapes.RECTANGLE, { x: 8.4, y: 0.42, w: 4.43, h: 6.51, fill: { color: K.pinkSoft }, line: { color: K.pinkSoft, width: 0 } });
  s.addShape(pres.shapes.RECTANGLE, { x: 0.45, y: 0.4, w: 12.4, h: 6.55, fill: { type: "none" }, line: { color: K.ink, width: 3 } });
}

// ======================================================================================
// ---- 1. Title ------------------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  splitFrame(s);
  text(s, "SUPPLY\nGUARD", { x: 0.9, y: 0.85, w: 7.4, h: 2.9, fontFace: HEAD, fontSize: 84, lineSpacingMultiple: 0.82 });
  text(s, "An agentic supply-chain security system", { x: 0.9, y: 3.8, w: 7.3, h: 0.5, fontSize: 22, bold: true });
  text(s, "It watches repositories, decides with a policy language and opens tested fix pull requests, using concurrent workers. It never merges.",
    { x: 0.9, y: 4.35, w: 7.0, h: 0.9, fontSize: 16, color: K.ink2 });
  box(s, 0.9, 5.45, 4.9, 0.7, K.yellow);
  text(s, "Defense & Security: threat analysis pipeline", { x: 1.05, y: 5.45, w: 4.7, h: 0.7, fontSize: 14, bold: true, valign: "middle" });
  text(s, "SE-314 Software Construction  |  BESE-15A  |  Instructor: Ma'am Sidra Sultana", { x: 0.9, y: 6.35, w: 7.4, h: 0.35, fontSize: 12, color: K.ink2 });
  s.addImage({ data: MASCOT_DATA, x: 9.15, y: 0.85, w: 2.9, h: 3.04, altText: "SupplyGuard mascot, a pink guard in a cap" });
  box(s, 8.85, 4.3, 3.55, 1.75, K.paper);
  text(s, [
    { text: "TEAM", options: { bold: true, fontSize: 12, charSpacing: 2, breakLine: true } },
    { text: "Omer Irfan", options: { fontSize: 16, breakLine: true } },
    { text: "Ali Abdullah", options: { fontSize: 16, breakLine: true } },
    { text: "Musa Nadeem", options: { fontSize: 16 } },
  ], { x: 9.1, y: 4.45, w: 3.1, h: 1.5 });
  s.addNotes("SupplyGuard: an agent that protects a team's software supply chain. It ingests repository and advisory telemetry, decides with rules written in our own ANTLR policy language, and acts through concurrent workers. Three parts today: the project, how every course concept is mapped, and the live demo.");
}

// ---- 2. Contents ---------------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Table of contents");
  [[K.teal, "01", "The project", "Domain, idea, how the agent works and its architecture"],
   [K.yellow, "02", "Concept mapping", "Every course concept, phase by phase, with code and evidence"],
   [K.purple, "03", "Live demo", "The real system, step by step, in screenshots"]].forEach(([c, num, h, b], i) => {
    const x = 0.85 + i * 4.0;
    box(s, x, 1.9, 3.6, 4.3, c);
    text(s, num, { x: x + 0.3, y: 2.1, w: 2, h: 1.0, fontFace: HEAD, fontSize: 50 });
    text(s, h.toUpperCase(), { x: x + 0.3, y: 3.3, w: 3.0, h: 0.9, fontFace: HEAD, fontSize: 20 });
    text(s, b, { x: x + 0.3, y: 4.3, w: 3.0, h: 1.6, fontSize: 16 });
  });
  s.addNotes("First the project, then the concept mapping the brief asks for, one slide per concept, then the demo.");
}

function section(num, head, lines, color, note) {
  const s = pres.addSlide({ masterName: "PINK" });
  splitFrame(s);
  box(s, 0.9, 1.0, 2.0, 1.5, color);
  text(s, num, { x: 0.9, y: 1.0, w: 2.0, h: 1.5, fontFace: HEAD, fontSize: 54, align: "center", valign: "middle" });
  text(s, head.toUpperCase(), { x: 0.9, y: 2.85, w: 7.3, h: 1.9, fontFace: HEAD, fontSize: 54, lineSpacingMultiple: 0.85 });
  text(s, lines.map((t, i) => ({ text: t, options: { breakLine: i < lines.length - 1, paraSpaceAfter: 10 } })), { x: 0.9, y: 4.85, w: 7.1, h: 1.9, fontSize: 17, color: K.ink2 });
  s.addImage({ data: MASCOT_DATA, x: 9.25, y: 1.7, w: 2.75, h: 2.88, altText: "SupplyGuard mascot" });
  s.addNotes(note);
}

// ---- 3. Section 01 -------------------------------------------------------------------
section("01", "The project", [
  "Domain: Defense & Security, a threat analysis pipeline.",
  "SupplyGuard defends a team's software supply chain: the open-source libraries every project depends on.",
], K.teal, "Section one: what SupplyGuard is, why we chose it and how it is built.");

// ---- 4. Domain and problem -----------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Domain and problem");
  chip(s, 0.85, 1.5, K.ink, "DEFENSE & SECURITY  |  THREAT ANALYSIS PIPELINE", K.paper);
  box(s, 0.85, 2.15, 5.6, 2.1, K.teal);
  text(s, "THE PROBLEM", { x: 1.05, y: 2.27, w: 5.2, h: 0.3, fontSize: 11, bold: true, charSpacing: 1.5 });
  text(s, "Projects depend on hundreds of open-source libraries. When a vulnerability is published, someone has to find every affected project, judge how serious it is, write the fix and test it.", { x: 1.05, y: 2.6, w: 5.2, h: 1.6, fontSize: 15 });
  box(s, 0.85, 4.5, 5.6, 2.0, K.yellow);
  text(s, "OUR ANSWER", { x: 1.05, y: 4.62, w: 5.2, h: 0.3, fontSize: 11, bold: true, charSpacing: 1.5 });
  text(s, "SupplyGuard runs that loop on its own, with no human trigger. It opens the fix as a pull request and leaves the merge to a person.", { x: 1.05, y: 4.95, w: 5.2, h: 1.5, fontSize: 15 });
  [[K.purpleSoft, "TELEMETRY", "Repository pushes, pull requests and published advisories"],
   [K.paper, "RULES", "Written by the security lead in our policy language"],
   [K.green, "CONTROL", "Fix pull requests, tickets, alerts and log entries"],
   [K.pinkSoft, "INVARIANTS", "Never merge, never push to a default branch, checkRep on shared state"]].forEach(([c, h, b], i) => {
    const y = 2.15 + i * 1.1;
    box(s, 6.8, y, 5.65, 0.92, c);
    text(s, [{ text: h, options: { bold: true, fontSize: 12, charSpacing: 1.5, breakLine: true } }, { text: b, options: { fontSize: 14 } }], { x: 7.0, y: y + 0.1, w: 5.3, h: 0.78 });
  });
  s.addNotes("In the brief's terms: our environmental telemetry is pushes and advisories, our DSL is the policy language, our control operations are pull requests, tickets and alerts, and our invariants include rules the agent can never break.");
}

// ---- 5. Idea and brainstorming --------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Idea and brainstorming");
  chip(s, 0.85, 1.5, K.green, "SUBMITTED ON TIME: 27 OCTOBER 2026");
  text(s, [
    { text: "BRAINSTORMING SESSION", options: { bold: true, fontSize: 11, charSpacing: 1.5, breakLine: true } },
    { text: "27 October 2026, attended by Omer, Ali and Musa.", options: { fontSize: 15, breakLine: true, paraSpaceAfter: 12 } },
    { text: "CONSTRAINTS WE SET", options: { bold: true, fontSize: 11, charSpacing: 1.5, breakLine: true } },
    { text: "An agent for a real-time problem that runs end to end with no human trigger, acts through real tools and APIs, uses only free services, and fits a team of three.", options: { fontSize: 15, breakLine: true, paraSpaceAfter: 12 } },
    { text: "FIRST PLAN", options: { bold: true, fontSize: 11, charSpacing: 1.5, breakLine: true } },
    { text: "Python first; changed to Java 21 for the course's Javadoc, ADT and concurrency topics.", options: { fontSize: 15 } },
  ], { x: 0.85, y: 2.2, w: 5.5, h: 4.5 });
  [[K.paper, "FinRule", "A rule language for finance. Not chosen."],
   [K.paper, "SentinelDoc", "Triage of uploaded security documents. Dropped: it depends on uploads, so it is only partly agentic."],
   [K.green, "SupplyGuard", "Chosen: it acts without a human trigger, and its policy language gives the course's ANTLR grammar a real job."]].forEach(([c, h, b], i) => {
    const y = 2.15 + i * 1.5;
    box(s, 6.8, y, 5.65, 1.28, c);
    text(s, [{ text: h.toUpperCase(), options: { fontFace: HEAD, fontSize: 16, breakLine: true } }, { text: b, options: { fontSize: 13.5 } }], { x: 7.0, y: y + 0.12, w: 5.3, h: 1.1 });
  });
  s.addNotes("We set constraints first, compared three ideas and chose SupplyGuard because it is genuinely autonomous and gives the grammar topic a real purpose.");
}

// ---- 6. How the agent works ----------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "How the agent works");
  [[K.yellow, "1  Observe", "Webhooks, the advisory feed and the simulator turn events into immutable TelemetryRecords."],
   [K.teal, "2  Decide", "Read the manifests, match advisories, check reachability in the code, score severity. The policy rules choose the action."],
   [K.purple, "3  Act", "Concurrent workers open a fix pull request, a ticket, an alert or a log entry. One repository is never handled twice at once."],
   [K.green, "4  Verify", "The fix is tested in a locked-down Docker container first. Every decision is audited with the rule line and policy hash."]].forEach(([c, h, b], i) => {
    const x = 0.85 + i * 3.0;
    box(s, x, 1.75, 2.6, 3.7, c);
    text(s, h.toUpperCase(), { x: x + 0.2, y: 1.95, w: 2.25, h: 0.5, fontFace: HEAD, fontSize: 17 });
    text(s, b, { x: x + 0.2, y: 2.6, w: 2.25, h: 2.8, fontSize: 14 });
    if (i < 3) text(s, "→", { x: x + 2.62, y: 3.2, w: 0.4, h: 0.6, fontSize: 24, bold: true, align: "center" });
  });
  box(s, 0.85, 5.8, 11.6, 0.8, K.pinkSoft);
  text(s, "A language model is asked only when static analysis cannot decide reachability. It may propose; only the policy chooses the action.", { x: 1.05, y: 5.8, w: 11.2, h: 0.8, fontSize: 14, bold: true, valign: "middle" });
  s.addNotes("This is the agent loop. The agency is bounded on purpose: no merge or push operation exists in our GitHub client at all.");
}

// ---- 7. Architecture -----------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Architecture");
  fitImage(s, path.join(DIAG, "SG-04-2.png"), 0.85, 1.6, 7.4, 5.0, "Component diagram of SupplyGuard");
  box(s, 8.65, 1.6, 3.8, 5.0, K.yellow);
  text(s, [
    { text: "WHY THIS SHAPE", options: { bold: true, fontSize: 11, charSpacing: 1.5, breakLine: true, paraSpaceAfter: 6 } },
    { text: "Every outside service sits behind an interface:", options: { fontSize: 14, breakLine: true, paraSpaceAfter: 4 } },
    { text: "GitHubClient, AdvisorySource, LlmClient, Notifier, TestRunner, HttpTransport", options: { fontFace: MONO, fontSize: 12, breakLine: true, paraSpaceAfter: 10 } },
    { text: "So every one of the 472 tests runs offline with mocks, and the three of us could build the parts in parallel.", options: { fontSize: 14, breakLine: true, paraSpaceAfter: 10 } },
    { text: "app/Service wires the parts together; the CLI starts it.", options: { fontSize: 14 } },
  ], { x: 8.85, y: 1.8, w: 3.4, h: 4.7 });
  s.addNotes("We modelled before coding because the parts had to be split between three people. The interfaces are the decision that made offline testing possible.");
}

// ---- 8. Vocabulary -------------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "The brief's terms in our domain");
  table(s, [["Brief term", "In SupplyGuard"],
    ["Environmental telemetry", "core/TelemetryRecord: push, pull request and advisory events"],
    ["Custom DSL", "The policy language: policy/Policy.g4"],
    ["System invariants", "ADT rep invariants, plus: never merge, never push to a default branch"],
    ["Concurrent control operations", "Workers run OpenFixPr, OpenTicket, SendAlert and WriteLog"],
    ["SystemGrid, ZoneState", "adt/RepoGrid, adt/RepoState"],
    ["ZoneAgentWorker", "agent/RepoAgentWorker"],
    ["TelemetryRecord, EventLog", "core/TelemetryRecord, core/EventLog"]], [4.0, 7.6], 1.65, 15, 1);
  s.addNotes("The brief uses agriculture-style names. These are the names they map to in our domain.");
}

// ---- 9. Section 02 -------------------------------------------------------------------
section("02", "Concept mapping", [
  "Fourteen concepts from the brief, in its three phases.",
  "Each slide: what the brief asks, how SupplyGuard does it, the real code, and the evidence you can open or run.",
], K.yellow, "Section two follows the brief's own order: Phase 1 design and verification, Phase 2 data abstraction and parsing, Phase 3 concurrency and integration.");

const PHASE = { 1: [K.teal, "PHASE 1: DESIGN AND VERIFICATION"], 2: [K.yellow, "PHASE 2: ABSTRACTION AND PARSING"], 3: [K.purple, "PHASE 3: CONCURRENCY AND INTEGRATION"] };
function concept(c) {
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, c.title, c.size || 30);
  let cx = chip(s, 0.85, 1.5, K.ink, "CONCEPT " + String(c.i).padStart(2, "0") + " OF 14", K.paper);
  chip(s, cx, 1.5, PHASE[c.phase][0], PHASE[c.phase][1]);
  box(s, 0.85, 2.15, 5.55, 1.3, PHASE[c.phase][0]);
  text(s, "THE BRIEF ASKS", { x: 1.05, y: 2.25, w: 5.2, h: 0.3, fontSize: 11, bold: true, charSpacing: 1.5 });
  text(s, c.asks, { x: 1.05, y: 2.55, w: 5.2, h: 0.85, fontSize: 13.5, italic: true });
  text(s, "HOW SUPPLYGUARD DOES IT", { x: 0.85, y: 3.68, w: 5.5, h: 0.3, fontSize: 11, bold: true, charSpacing: 1.5 });
  text(s, bullets(c.how, 13.5, 6), { x: 0.85, y: 4.0, w: 5.55, h: 2.75 });
  if (c.right) c.right(s);
  else {
    box(s, 6.75, 2.15, 5.7, 3.15, K.ink, { shadow: 0 });
    text(s, c.file, { x: 6.95, y: 2.23, w: 5.3, h: 0.3, fontSize: 11, bold: true, color: K.teal });
    text(s, c.code.map((l, i) => ({ text: l === "" ? " " : l, options: { breakLine: i < c.code.length - 1 } })),
      { x: 6.95, y: 2.55, w: 5.4, h: 2.7, fontFace: MONO, fontSize: c.csize || 10.5, color: K.yellow, lineSpacingMultiple: 0.95 });
  }
  box(s, 6.75, 5.5, 5.7, 1.2, K.paper);
  text(s, "EVIDENCE", { x: 6.95, y: 5.58, w: 5.3, h: 0.3, fontSize: 11, bold: true, charSpacing: 1.5 });
  text(s, c.evidence.map((w, i) => ({ text: w, options: { breakLine: i < c.evidence.length - 1 } })), { x: 6.95, y: 5.88, w: 5.35, h: 0.8, fontSize: 11.5, fontFace: MONO });
  s.addNotes(c.note);
}

const CONCEPTS = [
  { i: 1, phase: 1, title: "UML and architectural specs",
    asks: "Class diagrams detailing core entities, agent structures and command hierarchies.",
    how: ["Use-case, component and three class diagrams: **entities**, **agents** and **commands**.",
      "Behaviour too: a sequence diagram of UC-1, an activity diagram of the fix flow, a state diagram of an event.",
      "Every outside service sits behind an interface, which is why every test runs offline.",
      "Diagrams are Mermaid text, versioned and reviewed in Git like the code."],
    evidence: ["docs/uml/", "SG-04 UML Design Models"],
    note: "Three class diagrams the brief names: entities, agents and the sealed command hierarchy. There is no merge or push command anywhere in it.",
    right: (s) => {
      box(s, 6.75, 2.15, 5.7, 3.15, K.paper);
      fitImage(s, path.join(DIAG, "SG-04-3.png"), 6.9, 2.25, 5.4, 1.45, "Class diagram: core entities", false);
      fitImage(s, path.join(DIAG, "SG-04-4.png"), 6.9, 3.8, 2.6, 1.4, "Class diagram: agent structure", false);
      fitImage(s, path.join(DIAG, "SG-04-5.png"), 9.7, 3.8, 2.6, 1.4, "Class diagram: command hierarchy", false);
    } },
  { i: 2, phase: 1, title: "Defensive contracts",
    asks: "Javadoc with @param, @return, @throws and explicit pre- and postconditions, declarative over operational.",
    how: ["Every public method has `@param`, `@return`, `@throws`, `@requires` and `@ensures`.",
      "**ContractTagsTest** parses all main sources and fails the build if a public method lacks them.",
      "Declarative: the spec says what is true afterwards, not how the loop works.",
      "Outside input fails fast (core/Checks); internal invariants use `assert`."],
    file: "adt/VersionRange.java",
    code: ["/**", " * Tells whether a version is in the range.", " *", " * @param version the version to test",
      " * @return true exactly when version satisfies", " *         all bounds of some alternative",
      " * @throws NullPointerException if version is null", " * @throws IllegalArgumentException if version",
      " *         belongs to another ecosystem", " * @requires true", " * @ensures nothing is mutated", " */",
      "public boolean contains(Version version)"],
    evidence: ["quality/ContractTagsTest", "SG-06 Specifications and Contracts"],
    note: "A declarative spec: 'true exactly when the version satisfies all bounds of some alternative'. It stays correct if the implementation changes. The build enforces the tags." },
  { i: 3, phase: 1, title: "Equivalence partitioning, test-first",
    asks: "Black-box and white-box suites designed with partitions and boundary values before the business logic.",
    how: ["Each test class opens with its partitions and boundary values.",
      "Tests were committed before the code that passes them, in every phase.",
      "**62** black-box and **12** white-box test classes, tagged separately.",
      "**472** tests run on every pull request, on Linux and Windows."],
    file: "decider/SeverityCalculatorTest.java",
    code: ["/**", " * Partitions. score band: below 4, 4 to 6.9,", " * 7 to 8.9, 9 to 10;", " * reachability: reachable, unknown,",
      " * not reachable;", " * score source: advisory, NVD, label, none.", " * Boundary values: 0, 3.9, 4.0, 6.9, 7.0,",
      " * 8.9, 9.0, 10.", " */", "@Tag(\"blackbox\")", "class SeverityCalculatorTest {"],
    evidence: ["SeverityCalculatorTest, VersionRangeTest, OutboxTest", "@Tag(\"blackbox\") and @Tag(\"whitebox\")"],
    note: "Writing partitions first forced us to decide behaviour at the edges, such as a score of exactly 7.0, before any code existed." },
  { i: 4, phase: 1, title: "Immutability, defensive copying",
    asks: "TelemetryRecord and EventLog strictly immutable; defensive copies in constructors and getters.",
    how: ["TelemetryRecord, EventLog, Finding, Advisory, AuditRecord, Decision and every command are **records**.",
      "Compact constructors validate, then copy collections (`Map.copyOf`, `List.copyOf`).",
      "These objects cross threads, so immutability removes a whole class of races with no lock.",
      "**ImmutabilityTest** mutates every input and output it can reach."],
    file: "core/TelemetryRecord.java",
    code: ["public record TelemetryRecord(", "        String id,", "        EventType type,", "        String repo,",
      "        Map<String, String> attributes,", "        Instant receivedAt) {", "",
      "    /** @ensures later changes to attributes", "     *  do not affect this record */",
      "    public TelemetryRecord {", "        Checks.text(id, \"id\");", "        Checks.repository(repo);",
      "        attributes = Map.copyOf(attributes);", "    }", "}"],
    evidence: ["core/ImmutabilityTest, adt/AliasingTest", "SG-08 Mutability and Immutability"],
    note: "Map.copyOf makes an unmodifiable copy, so neither the caller nor any other thread can change the record afterwards. AliasingTest shows the aliasing bug and its fix." },
  { i: 5, phase: 1, title: "Recursive search routing",
    asks: "A recursive algorithm with defined base cases and proven termination.",
    how: ["**DependencyGraph.findPath**: depth-first search from a root package to a vulnerable one.",
      "Base cases: target found; node already visited; no unvisited children.",
      "Termination: each call marks one node visited, so the visited set grows strictly and is bounded by the node count.",
      "A depth limit throws **GraphTooDeepException** instead of overflowing the stack."],
    file: "adt/DependencyGraph.java", csize: 10,
    code: ["private boolean search(String current,", "        Predicate<Dependency> target,", "        Set<String> visited,",
      "        List<Dependency> path) {", "    if (path.size() >= MAX_DEPTH)", "        throw new GraphTooDeepException(...);",
      "    visited.add(current);", "    path.add(nodes.get(current));", "    if (target.test(nodes.get(current)))",
      "        return true;                // found", "    for (String child : edges.get(current))",
      "        if (!visited.contains(child)", "                && search(child, target, visited, path))",
      "            return true;", "    path.remove(path.size() - 1);", "    return false;", "}"],
    evidence: ["DependencyGraphTest: empty, cycle, diamond, 5,000-node chain", "SG-09 Recursion"],
    note: "The path falls out of the call stack, and that path is exactly the evidence a fix pull request shows: why this package is in the project." },
  { i: 6, phase: 1, title: "Bug fix sprint",
    asks: "A log reproducing, localizing and resolving at least two non-trivial bugs using runtime assertions.",
    how: ["**18** real bugs logged, each with symptom, reproduction, location, cause and fix.",
      "**BUG-6** and **BUG-8**: an `assert` states the rule each bug broke. On the code before the fix, it stops at the faulty line.",
      "BUG-4 and BUG-5 were found by long soak runs and localized with timing and thread dumps.",
      "Each fix: a failing test first, then the fix, on a bugfix/* branch."],
    file: "app/Service.java and notifier/OutboxDispatcher.java",
    code: ["// BUG-8: a commit must not be marked seen", "// unless its event is in the queue",
      "assert head.equals(r.lastHead())", "    || queue.knows(push(r.name(), head.get()))",
      "    : \"A commit of \" + r.name()", "      + \" would be recorded as seen\"", "      + \" without being queued\";", "",
      "// BUG-6: every pending alert needs a deliverer", "Notifier n = deliverers.get(p.channel());",
      "assert n != null", "    : \"No deliverer for \" + p.channel();"],
    evidence: ["SG-17 Bug Log", "Old code: 7 of 9 ConnectReposTest tests stop at the assert"],
    note: "On the old code for BUG-8, seven of nine ConnectReposTest tests stop with AssertionError at that exact line. For BUG-6, OutboxTest stops with 'No deliverer for GITHUB'." },
  { i: 7, phase: 2, title: "ADTs: AF, RI and checkRep",
    asks: "Documented AF and RI, and checkRep() asserted at the start and end of every public method.",
    how: ["**RepoGrid** (SystemGrid), **RepoState** (ZoneState), DependencyGraph, Version, VersionRange.",
      "Each class states its abstraction function, rep invariant, safety from rep exposure and thread safety.",
      "`assert checkRep()` at the start and end of every public method; **CheckRepTest** enforces it.",
      "Tests and the service always run with `-ea`."],
    file: "adt/RepoGrid.java",
    code: ["/** Abstraction function: AF(states) = the set", " *  of monitored repositories, each with what", " *  is known about it.",
      " *  Rep invariant: every key equals the name of", " *  the state it maps to. */",
      "private final Map<String, RepoState> states;", "", "private boolean checkRep() {",
      "    for (var e : states.entrySet())", "        assert e.getKey().equals(e.getValue().name());",
      "    return true;", "}"],
    evidence: ["quality/CheckRepTest, RepoStateRepTest", "SG-07 Abstract Data Types and Invariants"],
    note: "The grid is shared by all workers. Writing its invariant down told us exactly what the lock must protect, and checkRep turns silent corruption into an immediate failure." },
  { i: 8, phase: 2, title: "No representation exposure",
    asks: "White-box tests proving internal state cannot be modified outside the ADT boundary.",
    how: ["**RepoGrid.snapshot** returns an immutable RepoSnapshot copy, never the mutable RepoState.",
      "White-box tests change every collection passed in or returned, then check the ADT did not change.",
      "Corrupting the rep by reflection or SQL makes checkRep trip, so the check itself is tested.",
      "SpotBugs **EI_EXPOSE_REP** detectors fail the build."],
    file: "adt/RepoGrid.java",
    code: ["public RepoSnapshot snapshot(String name) {", "    lock.lock();", "    try {", "        assert checkRep();",
      "        RepoSnapshot snapshot =", "            state(name).snapshot();  // a copy",
      "        assert checkRep();", "        return snapshot;", "    } finally {", "        lock.unlock();", "    }", "}"],
    evidence: ["RepoGridTest.t33_snapshotsAreIndependentCopies", "AliasingTest, EventQueueRepTest"],
    note: "AliasingTest also includes a deliberately leaky holder, which shows the test really detects exposure." },
  { i: 9, phase: 2, title: "ANTLR grammar (.g4)",
    asks: "A grammar file that lets users write automation policies.",
    how: ["**Policy.g4** defines the rule language: `IF condition THEN actions`.",
      "Maven regenerates the lexer and parser on every build (ANTLR 4.13.2).",
      "Precedence (NOT, then AND, then OR) comes from the order of the grammar's alternatives.",
      "Rules live in a file: reviewed in pull requests, validated, hashed and swapped at run time."],
    file: "src/main/antlr4/io/supplyguard/policy/Policy.g4", csize: 10,
    code: ["policy     : policyRule* EOF ;", "policyRule : IF expr THEN action (',' action)*", "             CONTINUE? ;", "",
      "expr", "    : NOT expr                        # notExpr", "    | expr AND expr                   # andExpr",
      "    | expr OR expr                    # orExpr", "    | '(' expr ')'                    # parenExpr",
      "    | field=IDENT op=COMPARE literal  # compareExpr", "    ;", "",
      "IF severity >= HIGH AND reachable == true", "  THEN pr, alert(github), alert(slack)"],
    evidence: ["policy/Policy.g4, policies/default.policy", "SG-10 Policy Grammar"],
    note: "Security teams change rules more often than code. A policy file can be reviewed, validated with line numbers and replaced while the agent keeps running." },
  { i: 10, phase: 2, title: "AST and error recovery",
    asks: "Build an AST with custom visitors or listeners and recover from syntax errors without crashing.",
    how: ["**AstBuilder** (a visitor) builds our own tree: Not, And, Or, Compare inside Rule and Policy.",
      "**ChannelCollector** (a listener) walks the parse tree to collect alert channels.",
      "**PolicyCompiler** replaces ANTLR's console listener and records every error with line and column.",
      "A broken policy never crashes the app: **PolicyHolder.reload** keeps the previous one."],
    file: "policy/AstBuilder.java and PolicyCompiler.java", csize: 10,
    code: ["final class AstBuilder extends PolicyBaseVisitor<Expr> {", "  public Expr visitNotExpr(NotExprContext c) {",
      "    return new Expr.Not(visit(c.expr()));", "  }", "  public Expr visitAndExpr(AndExprContext c) {",
      "    return new Expr.And(visit(c.expr(0)),", "                        visit(c.expr(1)));", "  }", "}", "",
      "// PolicyCompiler: collect errors, never print", "parser.removeErrorListeners();", "parser.addErrorListener(listener);",
      "if (!listener.errors.isEmpty())", "    return failed(listener.errors, Set.of());"],
    evidence: ["PolicyHolderTest, PolicyLanguageTest (round trip)", "SG-11 Policy Language"],
    note: "Our own AST is a small recursive datatype that the evaluator, validator and toText can recurse over, independent of ANTLR. The demo shows the error messages." },
  { i: 11, phase: 3, title: "Shared memory and message passing", size: 28,
    asks: "Workers (ZoneAgentWorker) evaluating DSL rules on live simulated streams at the same time.",
    how: ["**Message passing**: producers put immutable TelemetryRecords on a LinkedBlockingQueue inbox.",
      "One **Dispatcher** thread moves them into the durable queue.",
      "**Shared memory**: EventQueue (SQLite, one lock), RepoGrid (fair ReentrantLock), PolicyHolder (AtomicReference).",
      "Workers (**RepoAgentWorker**) each claim one event at a time and evaluate the rules."],
    file: "agent/Engine, policy/PolicyHolder, adt/RepoGrid",
    code: ["// producers --submit--> inbox (BlockingQueue)", "//   --Dispatcher--> EventQueue (SQLite)",
      "//   --claim--> RepoAgentWorker x N", "", "// Engine: message passing",
      "BlockingQueue<TelemetryRecord> inbox =", "    new LinkedBlockingQueue<>(INBOX_CAPACITY);", "",
      "// PolicyHolder: readers never block", "AtomicReference<Optional<Policy>> active;", "",
      "// RepoGrid: one fair lock for map and states", "ReentrantLock lock = new ReentrantLock(true);"],
    evidence: ["agent/Engine, agent/Dispatcher, agent/RepoAgentWorker", "SG-12 Concurrency"],
    note: "Message passing keeps producers simple. The queue is shared memory because it must survive a crash and because 'one event per repository at a time' is a question about all events together." },
  { i: 12, phase: 3, title: "Thread safety and race proofs",
    asks: "Prevent race conditions on shared data with concurrency utilities, explicit locks or atomic types.",
    how: ["Each shared class states its thread-safety argument; one lock order for the whole program.",
      "**ClaimRaceTest**: a naive check-then-act claim hands one event to two workers; the locked claim never does.",
      "**EngineConcurrencyTest**: 8 workers, 1,000 events, each processed exactly once.",
      "The claim is one SQL statement: never two events of one repository in flight."],
    file: "store/EventQueue.claim", csize: 10,
    code: ["SELECT id, payload FROM events e", " WHERE e.status = 'queued'", "   AND e.next_try_at <= ?", "   AND NOT EXISTS (",
      "     SELECT 1 FROM events o", "      WHERE o.repo = e.repo", "        AND o.id < e.id",
      "        AND o.status IN ('queued','leased'))", " ORDER BY e.id LIMIT 1", "", "-- then, under the same lock:",
      "UPDATE events SET status='leased', lease_owner=?,", "       attempts = attempts + 1 WHERE id = ?"],
    evidence: ["agent/ClaimRaceTest (8 threads x 100 rounds)", "EngineConcurrencyTest T5.2 to T5.7"],
    note: "We show the race first, then the fix. A lock where several fields must change together, an atomic reference where readers must never block." },
  { i: 13, phase: 3, title: "DSL execution engine",
    asks: "Execute AST actions dynamically against incoming live telemetry streams: code as data.",
    how: ["**EventProcessor.handle** reads the policy once per event and evaluates each finding by walking the tree.",
      "**PolicyGate**: a model may propose, but only the policy chooses the actions.",
      "Rules are data: stored with their SHA-256 hash and reloaded without a restart.",
      "Every audit row records the policy hash and the rule lines that fired."],
    file: "agent/EventProcessor.java (shortened)",
    code: ["public void handle(TelemetryRecord record) {", "  Policy policy = policies.current()",
      "      .orElseThrow(...);           // one read", "  Analysis analysis = analyzer.analyse(record);",
      "  for (Finding finding : analysis.findings()) {", "    Decision decision =", "        PolicyEvaluator.evaluate(policy, finding);",
      "    PolicyGate.Gated gated =", "        PolicyGate.gate(decision, proposal);", "    executor.execute(gated.decision(),",
      "                     finding, record.id());", "  }", "}"],
    evidence: ["agent/EventProcessor, policy/PolicyEvaluator", "audit show <id>"],
    note: "Reading the policy once per event means every decision uses one complete policy, even while another thread reloads it." },
  { i: 14, phase: 3, title: "Git flow and peer code reviews",
    asks: "Feature branches, atomic commits with clear messages, merged pull requests with documented peer reviews.",
    how: ["feature/* and bugfix/* branches, small commits with clear messages, a pull request for each.",
      "CI on every pull request: build and tests on Linux and Windows, CodeQL and a secret scan.",
      "Ali and Musa reviewed the pull requests in writing; the reviews found **BUG-11 to BUG-16**.",
      "All three members commit under their own GitHub accounts."],
    file: "git log --graph --oneline (main)",
    code: ["*   1b11baa Merge pull request #17", "|\\         from bugfix/claim-scan", "| * 01a38ac docs: log BUG-4 with reproduction",
      "| * 71b7ea4 fix(store): index events so a", "|           claim no longer scans the table", "| * 393b4f0 test(store): claim with nothing",
      "|/          claimable must be fast", "*   a729ee7 Merge pull request #16", "", "test commit -> fix commit -> log entry",
      "-> pull request -> CI -> review -> merge"],
    evidence: ["SG-22 Git History and Review Process", "SG-23 Review Checklist, SG-24 Peer Code Reviews"],
    note: "The history shows the order we work in: the failing test, then the fix, then the log entry, all on one bugfix branch, merged by pull request." },
];
CONCEPTS.forEach(concept);

// ---- Rubric --------------------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Grading rubric, mapped");
  table(s, [["Criterion", "Weight", "Where it is answered"],
    ["Idea submission and brainstorming", "10%", "Submitted 27 October 2026; brainstorming with all three (SG-02)"],
    ["Architectural specs and immutability", "15%", "Contracts on every public method, immutable records, no rep exposure (SG-03, SG-06, SG-08)"],
    ["Testing, assertions and bug localization", "10%", "Partitioned black-box and white-box suites, runtime assertions, bug log (SG-17, SG-18)"],
    ["ADT design and invariants", "15%", "AF and RI documented; checkRep at start and end of every public method (SG-07)"],
    ["Grammar, ANTLR parsing and AST", "10%", "Policy.g4, visitor-built AST, syntax error recovery (SG-10, SG-11)"],
    ["Concurrency, Git workflow and teamwork", "10%", "Locks, atomics, race tests, PR history, peer reviews (SG-12, SG-22, SG-24)"],
    ["Documentation skills", "10%", "31 documents, led by the Concept Mapping Report (SG-03)"],
    ["Demonstration and presentation", "10%", "The live agent and the demo section of this deck"]], [3.9, 1.0, 6.7], 1.6, 13);
  s.addNotes("Every rubric line has a document and code behind it. SG numbers refer to the submitted documents.");
}

// ---- Quality -------------------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Quality evidence");
  [[K.teal, "472", "automated tests, all passing"], [K.yellow, "74", "test classes"], [K.purple, "90.0%", "line coverage"], [K.green, "18", "real bugs logged and fixed"]].forEach(([c, big, lab], i) => {
    const x = 0.85 + i * 2.95;
    box(s, x, 1.7, 2.65, 2.2, c);
    text(s, big, { x: x + 0.2, y: 1.85, w: 2.3, h: 1.1, fontFace: HEAD, fontSize: 40, valign: "middle" });
    text(s, lab, { x: x + 0.2, y: 3.05, w: 2.3, h: 0.8, fontSize: 14 });
  });
  text(s, bullets(["CI on Linux and Windows for every pull request: build, tests, CodeQL, secret scan.",
    "SpotBugs and compiler warnings as errors; Javadoc doclint on.",
    "No test calls real GitHub, a language model or Slack: every outside service is mocked.",
    "Endurance: 105 minutes with all 66,532 events done and no errors; a second run of about 153 minutes, 98,338 events, no errors. Memory stayed flat."], 15, 8),
  { x: 0.85, y: 4.3, w: 11.6, h: 2.4 });
  s.addNotes("Soak runs 1 and 2 found BUG-4 and BUG-5. Runs 3 and 4 on the fixed build ran with no errors and flat memory.");
}

// ---- Section 03 ----------------------------------------------------------------------
section("03", "Live demo", [
  "The real program: the dashboard on our live database, the real pull request and tickets on GitHub, and the command line.",
  "The same steps run live during the presentation.",
], K.purple, "Section three: the demo. Each slide is one step, in the order we run it live.");

const DEMO = [
  ["d01-projects.png", "Connect a project", K.teal, "You connect a GitHub project once. From then on SupplyGuard checks it for new commits and new advisories, with no one pressing a button."],
  ["d02-demo-project.png", "Library problems", K.yellow, "Our demo repository has old libraries. Each card shows the problem, the first safe version and what the agent did about it."],
  ["g01-pr11.png", "A real fix pull request", K.green, "Opened by SupplyGuard on GitHub: why, how serious, and which rule line of our policy chose this action."],
  ["g02-pr11-tests.png", "Tested first", K.green, "The project's own tests ran in a locked-down Docker container first: 3 passed. The agent never merges; a person does."],
  ["g03-pr11-diff.png", "The smallest change", K.green, "The fix changes one line in requirements.txt and touches nothing else."],
  ["g04-tickets.png", "Tickets for the rest", K.purple, "Where the policy says ticket, not fix, the agent opens a GitHub issue with the details."],
  ["d03-problem-detail.png", "Code check", K.orange, "Semgrep reads the code in a container without running it. Here: an SQL injection, explained in plain words."],
  ["d04-rules.png", "The rules", K.yellow, "The active policy, written in our language. The first rule that fits decides, and each line shows how often it fired."],
  ["t01-policy-validate-c.png", "The parser at work", K.yellow, "A valid policy, a policy with two mistakes found with line and column, and a syntax error that does not stop the program."],
  ["s01-sim-live.png", "Live workers", K.teal, "400 simulated events at 15 a second, handled by 4 worker threads. Repeated events are skipped, never handled twice."],
  ["t02-sim-summary-c.png", "Run summary", K.teal, "Every event is accounted for. The same seed always gives the same events."],
  ["d05-actions.png", "Actions and alerts", K.purple, "What the agent did, whether it worked, and the alerts waiting for delivery."],
  ["d06-history.png", "History", K.paper, "Every check and every decision, newest first, with the rule that caused it. Nothing here can be edited."],
  ["t03-audit-show-c.png", "One decision in full", K.paper, "audit show: the input facts, the rule line, the exact policy hash, the action and its outcome."],
];
DEMO.forEach(([file, head, c, cap], k) => {
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, head, 30);
  chip(s, 0.85, 1.5, K.ink, "DEMO  |  STEP " + String(k + 1).padStart(2, "0") + " OF " + DEMO.length, K.paper);
  box(s, 0.85, 2.15, 3.15, 4.5, c);
  text(s, cap, { x: 1.05, y: 2.35, w: 2.8, h: 4.1, fontSize: 15 });
  fitImage(s, path.join(SHOTS, file), 4.35, 1.55, 8.1, 5.15, head + ": screenshot of the real program");
  s.addNotes(cap);
});

// ---- End -----------------------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  splitFrame(s);
  text(s, "THANK\nYOU", { x: 0.9, y: 1.0, w: 7.4, h: 2.9, fontFace: HEAD, fontSize: 84, lineSpacingMultiple: 0.82 });
  box(s, 0.9, 4.25, 4.4, 0.8, K.yellow);
  text(s, "Questions?", { x: 1.1, y: 4.25, w: 4.0, h: 0.8, fontSize: 24, bold: true, valign: "middle" });
  text(s, "github.com/OmerIrfan111/supplyguard", { x: 0.9, y: 5.4, w: 7.2, h: 0.4, fontSize: 16, fontFace: MONO, color: K.ink2 });
  text(s, "Omer Irfan  |  Ali Abdullah  |  Musa Nadeem", { x: 0.9, y: 5.9, w: 7.2, h: 0.4, fontSize: 15, bold: true });
  s.addImage({ data: MASCOT_DATA, x: 9.15, y: 1.6, w: 2.9, h: 3.04, altText: "SupplyGuard mascot" });
  s.addNotes("Thank you. We are happy to show any part of the code or the demo again.");
}

pres.writeFile({ fileName: OUT }).then(() => console.log("wrote " + OUT));
