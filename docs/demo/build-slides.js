// Builds docs/demo/SupplyGuard-slides.pptx in the dashboard's neo-brutalist style.
// Usage (needs Node.js and the pptxgenjs package, e.g. npm install pptxgenjs in a scratch folder):
//   node docs/demo/build-slides.js <repo dir> [third soak run summary]
const path = require("path");
const pptxgen = require("pptxgenjs");

const REPO = process.argv[2];
const SOAK3 = process.argv[3] || "Running on the fixed build at the time of writing.";
const OUT = path.join(REPO, "docs", "demo", "SupplyGuard-slides.pptx");

const K = {
  ink: "1E1219", paper: "FDF8FB", pink: "F57BD0", pinkSoft: "FDC8EC",
  purple: "A991F7", purpleSoft: "DCD2FB", yellow: "F8F18A", teal: "8FD6D6",
  orange: "F79A4F", red: "F56B5A", green: "74D98C", ink2: "4A3A44",
};
const HEAD = "Arial Black";
const BODY = "Arial";

const pres = new pptxgen();
pres.layout = "LAYOUT_WIDE"; // 13.33 x 7.5
pres.title = "SupplyGuard";
pres.author = "Omer Irfan, Musa Nadeem, Ali Abdullah";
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
  if (off > 0) {
    slide.addShape(pres.shapes.RECTANGLE, {
      x: x + off, y: y + off, w, h, fill: { color: K.ink }, line: { color: K.ink, width: 0 },
      objectName: "shadow" + n,
    });
  }
  slide.addShape(pres.shapes.RECTANGLE, {
    x, y, w, h, fill: { color: fill }, line: { color: K.ink, width: opts.line || 2.5 },
    objectName: "box" + n,
  });
}
function text(slide, t, o) {
  slide.addText(t, Object.assign({ isTextBox: true, fontFace: BODY, color: K.ink, margin: 0, valign: "top" }, o));
}
function frame(slide, title, size = 34) {
  box(slide, 0.45, 0.4, 12.4, 6.55, K.paper, { shadow: 0.12, line: 3 });
  text(slide, title.toUpperCase(), { x: 0.85, y: 0.7, w: 11.6, h: 0.8, fontFace: HEAD, fontSize: size, valign: "middle" });
}
function bullets(items, size = 16) {
  return items.map((t, i) => ({
    text: t, options: { bullet: true, breakLine: i < items.length - 1, paraSpaceAfter: 8, fontSize: size },
  }));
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

// ---- 1. Title -------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  box(s, 0.45, 0.4, 12.4, 6.55, K.paper, { shadow: 0.12, line: 3 });
  s.addShape(pres.shapes.RECTANGLE, { x: 7.4, y: 0.42, w: 5.43, h: 6.51, fill: { color: K.pinkSoft }, line: { color: K.pinkSoft, width: 0 }, objectName: "split" });
  s.addShape(pres.shapes.RECTANGLE, { x: 0.45, y: 0.4, w: 12.4, h: 6.55, fill: { type: "none" }, line: { color: K.ink, width: 3 }, objectName: "frameline" });
  text(s, "SUPPLY\nGUARD", { x: 0.9, y: 0.9, w: 7.5, h: 3.2, fontFace: HEAD, fontSize: 88, lineSpacingMultiple: 0.82 });
  text(s, "An agent that finds vulnerable dependencies, decides with a policy you write, and opens a tested fix pull request. It never merges.",
    { x: 0.9, y: 4.2, w: 6.2, h: 1.1, fontSize: 18, color: K.ink2 });
  box(s, 0.9, 5.5, 4.6, 0.75, K.yellow);
  text(s, "Defense & Security: supply-chain threat analysis", { x: 1.05, y: 5.5, w: 4.4, h: 0.75, fontSize: 14, bold: true, valign: "middle" });
  s.addImage({ data: MASCOT_DATA, x: 8.6, y: 0.95, w: 2.9, h: 3.04, altText: "SupplyGuard mascot, a pink guard in a cap" });
  box(s, 8.1, 4.45, 4.2, 1.5, K.paper);
  text(s, [
    { text: "TEAM", options: { bold: true, fontSize: 12, charSpacing: 2, breakLine: true } },
    { text: "Omer Irfan", options: { fontSize: 16, breakLine: true } },
    { text: "Musa Nadeem", options: { fontSize: 16, breakLine: true } },
    { text: "Ali Abdullah", options: { fontSize: 16 } },
  ], { x: 8.35, y: 4.6, w: 3.8, h: 1.3 });
  s.addNotes("Introduce the team and the one-sentence idea. Software Construction, NUST SEECS.");
}

// ---- 2. Problem -------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "The problem");
  const cards = [
    [K.teal, "Most code is not yours", "A typical application is mostly third-party packages, and each one brings in more."],
    [K.yellow, "A new advisory lands", "Which repositories use the package? Is the flawed function actually called? Which version fixes it?"],
    [K.purple, "Fixing is manual", "Someone checks every project, upgrades, runs the tests and opens a pull request. It is slow and easy to miss."],
  ];
  cards.forEach(([c, h, b], i) => {
    const x = 0.85 + i * 4.0;
    box(s, x, 1.9, 3.6, 3.3, c);
    text(s, String(i + 1), { x: x + 0.3, y: 2.1, w: 1, h: 0.9, fontFace: HEAD, fontSize: 44 });
    text(s, h, { x: x + 0.3, y: 3.05, w: 3.0, h: 0.8, fontSize: 20, bold: true });
    text(s, b, { x: x + 0.3, y: 3.9, w: 3.0, h: 1.7, fontSize: 15 });
  });
  text(s, "SupplyGuard does these steps for you, and explains every decision.", { x: 0.85, y: 5.65, w: 11.5, h: 0.5, fontSize: 17, bold: true });
  s.addNotes("Keep it short: the pain is finding, judging and fixing, repeated for every repository.");
}

// ---- 3. Flow on a push ---------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "What happens on a push");
  const steps = [
    [K.yellow, "Push", "A developer pushes to a watched repository"],
    [K.teal, "Notice", "A signed webhook, or the check every 2 minutes, sees the new commit"],
    [K.purpleSoft, "Queue", "Stored in SQLite, so a crash loses nothing"],
    [K.teal, "Analyse", "Manifests, dependency tree, advisory match"],
    [K.yellow, "Reachable?", "Does the code call the flaw? Sets severity"],
    [K.purple, "Policy", "Your rules choose the actions"],
    [K.green, "Act", "Tested fix PR, ticket or alert"],
    [K.paper, "Audit", "Rule lines and policy hash recorded"],
  ];
  steps.forEach(([c, h, b], i) => {
    const col = i % 4, row = Math.floor(i / 4);
    const x = 0.85 + col * 3.0, y = 1.85 + row * 2.2;
    box(s, x, y, 2.55, 1.8, c);
    text(s, (i + 1) + "  " + h, { x: x + 0.2, y: y + 0.18, w: 2.2, h: 0.5, fontSize: 18, bold: true });
    text(s, b, { x: x + 0.2, y: y + 0.75, w: 2.2, h: 1.15, fontSize: 14 });
    if (col < 3) text(s, "→", { x: x + 2.6, y: y + 0.65, w: 0.4, h: 0.6, fontSize: 24, bold: true, align: "center" });
  });
  text(s, "The dashboard shows each stage live, within 2 seconds.", { x: 0.85, y: 6.2, w: 11, h: 0.4, fontSize: 14, color: K.ink2 });
  s.addNotes("UC-1. Sequence diagram in docs/uml/behaviour.md. In the demo, the simulator plays the part of GitHub.");
}

// ---- 4. Architecture -------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Architecture");
  const col = (x, w, c, h, items) => {
    box(s, x, 1.85, w, 3.0, c);
    text(s, h, { x: x + 0.25, y: 2.0, w: w - 0.5, h: 0.5, fontSize: 18, bold: true });
    text(s, bullets(items, 14), { x: x + 0.25, y: 2.6, w: w - 0.5, h: 2.1 });
  };
  col(0.85, 2.7, K.yellow, "Intake", ["Repository check", "Webhook (optional)", "Advisory feed poller", "Simulator (offline)"]);
  text(s, "→", { x: 3.6, y: 3.0, w: 0.4, h: 0.6, fontSize: 26, bold: true, align: "center" });
  col(4.05, 2.7, K.teal, "Engine", ["Inbox (message passing)", "Durable event queue", "N repository workers"]);
  text(s, "→", { x: 6.8, y: 3.0, w: 0.4, h: 0.6, fontSize: 26, bold: true, align: "center" });
  col(7.25, 2.7, K.purple, "Decide", ["Analyzer and reachability", "Policy language (ANTLR)", "Policy gate for the LLM"]);
  text(s, "→", { x: 10.0, y: 3.0, w: 0.4, h: 0.6, fontSize: 26, bold: true, align: "center" });
  col(10.45, 2.0, K.green, "Act", ["GitHub", "Slack", "Docker tests", "Audit log"]);
  text(s, "Every outside service sits behind an interface, so the whole system runs offline with mocks.", { x: 0.85, y: 5.3, w: 11.6, h: 0.45, fontSize: 15, bold: true });
  s.addNotes("Component diagram: docs/uml/components.md.");
}


// ---- Course topics ---------------------------------------------------------
// START: in the code from when that part was first written. LATER: added afterwards to code that
// already existed. PART: partly done. TEAM: not done yet, needs the team. NO: not implemented.
const STATUS = {
  START: [K.green, "From the start", "in the code from when that part was first written"],
  LATER: [K.yellow, "Added later", "added afterwards to code that already existed"],
  PART: [K.orange, "Partly", "some of it is done; the row says what is missing"],
  TEAM: [K.purple, "Not yet (team)", "needs Musa, Ali and Omer before 20 December"],
  NO: [K.red, "Not implemented", "not done, and the row says why"],
};
const TOPICS = [
  ["1", "Design and UML", "Modelled before coding: use-case, component and class diagrams in docs/uml. Every outside service sits behind an interface: GitHubClient, AdvisorySource, LlmClient, Notifier, TestRunner", "START"],
  ["1", "Behaviour diagrams", "Sequence diagram of UC-1, activity diagram of FixPrFlow and state diagram of an event, drawn in phase 9 from the finished code (docs/uml/behaviour.md)", "LATER"],
  ["2", "Static checking", "pom.xml fails the build on compiler warnings (-Xlint), SpotBugs and doclint. Real catch in phase 8: DailyReport getters returned their own fields (EI_EXPOSE_REP), fixed with copies", "START"],
  ["2", "Test design", "Each test class lists partitions and boundaries, e.g. SeverityCalculatorTest (6.9, 7.0, 8.9, 9.0); @Tag blackbox and whitebox; tests committed before code. 4 classes got their partition comments later, in phase 9", "START"],
  ["3", "Unit tests, review", "All 472 tests run offline against mocks: MockGitHub, MockLlmClient, RecordingAdapter. Docker tests are opt-in. docs/course/review-checklist.md", "START"],
  ["3", "Version control", "Feature and bugfix branches with small commits from the start. The phase tags phase-0 to phase-8 were added afterwards, in phase 9", "LATER"],
  ["3", "Teammate reviews", "Ali and Musa reviewed #6 to #28 in writing on GitHub against review-checklist.md. Their reviews found six more bugs (BUG-11 to BUG-16), each logged in bugs.md and fixed. #30, #31 and #36 were approved by a teammate", "LATER"],
  ["4", "Specifications", "@param, @return, @throws, @requires and @ensures on every public method; ContractTagsTest fails the build if one is missing. VersionRange.contains is specified declaratively", "START"],
  ["5", "Assertions", "assert checkRep() for invariants; Checks throws on bad outside input; tests and service run with -ea; event, repository and finding IDs in the log context", "START"],
  ["6", "Mutability", "Records such as TelemetryRecord and Finding copy lists in their constructors and return unmodifiable views; ImmutabilityTest tries to change them; AliasingTest shows a leak, then the fix", "START"],
  ["7", "Recursion", "DependencyGraph.findPath with recursive helper search (visited set, depth limit); RequirementsParser.read follows nested -r files with cycle detection; ExprOps.evaluate walks the policy tree", "START"],
  ["8", "Bug log", "docs/course/bugs.md from BUG-1 (phase 2) to BUG-18 (phase 9), each with symptom, reproduction, location, cause and fix", "START"],
  ["8", "Failing test before fix", "Done from BUG-4 on, on bugfix branches. Not for BUG-1 and BUG-3 (caught before their code was first committed) or BUG-16 (a script with no automated test)", "PART"],
  ["8", "Bugs and assertions", "BUG-6 and BUG-8: an assert states the rule each bug broke. Run on the code before the fix, it stops at the faulty line (Service.check, OutboxDispatcher.deliverDue). Both fixes came with a failing test first", "LATER"],
  ["10", "Abstract data types", "Version, VersionRange, DependencyGraph, RepoState, RepoGrid and EventQueue each list creators, producers, observers and mutators; clients use only those operations", "START"],
  ["11", "AF, RI, rep exposure", "Each ADT documents AF and RI; private checkRep asserted on entry and exit; RepoGrid.snapshot returns copies; RepoStateRepTest corrupts the rep and checkRep trips", "START"],
  ["12", "Recursive types, regex", "Expr = Not | And | Or | Compare, with ExprOps evaluate, toText and fieldsUsed; parse(toText(t)) = t in PolicyLanguageTest; AdvisoryExtractor regexes use named groups", "START"],
  ["13", "ANTLR", "Policy.g4 is generated by the Maven build on every run, with ANTLR warnings as errors; tool and runtime are both 4.13.2", "START"],
  ["14", "Parse trees, errors", "AstBuilder (a visitor) builds Expr; ChannelCollector (a listener) collects channels; PolicyCompiler reports line and column; PolicyHolder.reload keeps the old policy on error", "START"],
  ["15", "Concurrency", "Engine inbox (LinkedBlockingQueue) and Dispatcher pass messages; EventQueue.claim under one lock; RepoGrid fair lock; PolicyHolder AtomicReference; ClaimRaceTest, EngineConcurrencyTest", "START"],
  ["16", "Little language", "EventProcessor.handle reads the policy once per event; PolicyEvaluator walks its tree; CommandExecutor runs the chosen commands; Service.reloadPolicy swaps rules without a restart", "START"],
  ["16", "Team version control", "git-history.md shows the graph, blame and pull requests. All three members commit under their own accounts on main", "LATER"],
  ["17", "Concept mapping", "docs/course/concept-mapping.md, written in phase 9 after the code, maps each topic to its classes and tests and gives the reasons", "LATER"],
  ["17", "Slides, demo, video", "This deck and the offline demo (simulate with the dashboard) are ready. The live agent opened a real fix pull request (supplyguard-demo #11). The backup video is recorded. Rehearsals still need the team", "PART"],
  ["17", "Viva practice", "The question bank is in docs/demo/viva-questions.md; each member still has to practise", "TEAM"],
];
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Course topics at a glance");
  const order = ["START", "LATER", "PART", "TEAM", "NO"];
  order.forEach((st, i) => {
    const [c, label, meaning] = STATUS[st];
    const count = TOPICS.filter((t) => t[3] === st).length;
    const x = 0.85 + i * 2.35;
    box(s, x, 1.75, 2.1, 2.9, c);
    text(s, String(count), { x: x + 0.18, y: 1.85, w: 1.8, h: 0.95, fontFace: HEAD, fontSize: 44, valign: "middle" });
    text(s, label, { x: x + 0.18, y: 2.8, w: 1.8, h: 0.45, fontSize: 15, bold: true });
    text(s, meaning, { x: x + 0.18, y: 3.25, w: 1.8, h: 1.3, fontSize: 13 });
  });
  text(s, TOPICS.length + " topics from weeks 1 to 17. Here \"from the start\" and \"added later\" say when each part joined the code.",
    { x: 0.85, y: 5.0, w: 11.6, h: 0.75, fontSize: 15, bold: true });
  text(s, "Next: one slide per topic, in simple words, with where it lives in our code. The full table of all " + TOPICS.length + " rows is at the end of the deck.",
    { x: 0.85, y: 5.8, w: 11.6, h: 0.7, fontSize: 14 });
  s.addNotes("Ma'am asked for each topic: how it is implemented, whether it was there from the start or added later, and if not implemented, why. Each topic slide answers that; the appendix tables list every row.");
}

// ---- One slide per topic ---------------------------------------------------------
// Code excerpts are real code from the repository, shortened where marked with "...".
const TOPIC_SLIDES = [
  {
    week: "1", title: "Design and UML", chips: [["START", "From the start"], ["LATER", "Behaviour diagrams: added later"]],
    simple: "Plan the shape of a program before writing it: who uses it, which parts it has, and how the parts talk to each other.",
    how: [
      "We drew the use cases, components and classes first (phases 0 and 1), so three people could build different parts at once.",
      "Every outside service hides behind a Java interface, so each part can be tested on its own with a fake.",
      "We wrote down one design we rejected, and why.",
      "Added later: the sequence, activity and state diagrams, drawn in phase 9 from the finished code.",
    ],
    file: "One interface per outside service",
    code: ["// actions/TestRunner.java", "public interface TestRunner { ... }", "// analyzer/AdvisorySource.java", "public interface AdvisorySource { ... }",
      "// github/GitHubClient.java", "public interface GitHubClient { ... }", "// llm/LlmClient.java", "public interface LlmClient { ... }",
      "// notifier/Notifier.java", "public interface Notifier { ... }"],
    where: ["docs/uml/use-cases.md, components.md", "docs/uml/class-entities.md, class-agents.md, class-commands.md", "docs/uml/behaviour.md (added later)", "docs/course/design.md (rejected alternative)"],
  },
  {
    week: "2", title: "Static checking", chips: [["START", "From the start"]],
    simple: "Let the compiler and tools find mistakes before the program ever runs, so they never reach a user.",
    how: [
      "The build stops on any compiler warning, not just on errors.",
      "SpotBugs scans the compiled code for common bug patterns; doclint checks every Javadoc comment.",
      "A real catch, in phase 8: DailyReport's getters handed out its own internal lists. SpotBugs stopped the build, and we now return copies.",
    ],
    file: "pom.xml (build settings)",
    code: ["<failOnWarning>true</failOnWarning>", "<arg>-Xlint:all,-processing</arg>", "...", "<artifactId>spotbugs-maven-plugin</artifactId>",
      "<failOnError>true</failOnError>", "...", "<doclint>all</doclint>", "<failOnWarnings>true</failOnWarnings>"],
    where: ["pom.xml: compiler, SpotBugs, Javadoc, Spotless plugins", "spotbugs-exclude.xml (one exclusion, explained)", ".github/workflows: the same checks on every pull request"],
  },
  {
    week: "2", title: "Test design", chips: [["START", "From the start"]],
    simple: "Split all possible inputs into groups that should behave the same, then test one value from each group and the edges between groups.",
    how: [
      "Every test class starts with a comment listing its partitions and boundary values.",
      "Example: scores 6.9 and 7.0 sit on the edge between MEDIUM and HIGH, so both are tested.",
      "In each phase the tests were committed before the code that passes them (phase 4: together).",
      "Black-box and white-box tests are tagged separately. 4 classes got their partition comment later, in phase 9.",
    ],
    file: "decider/SeverityCalculatorTest.java",
    code: ["/**", " * Partitions. score band: below 4, 4 to 6.9,", " * 7 to 8.9, 9 to 10; reachability: reachable,", " * unknown, not reachable; score source:",
      " * advisory, NVD, label, none. Boundary values:", " * 0, 3.9, 4.0, 6.9, 7.0, 8.9, 9.0, 10.", " */", "@Tag(\"blackbox\")", "class SeverityCalculatorTest {"],
    where: ["src/test/java/io/supplyguard: 74 test classes, each with partitions", "@Tag(\"blackbox\") and @Tag(\"whitebox\") on every class", "docs/course/validation.md: verification and validation, separately"],
  },
  {
    week: "3", title: "Unit testing", chips: [["START", "From the start"]],
    simple: "Test each small piece on its own, quickly and repeatably, without the internet or real accounts.",
    how: [
      "472 tests run on every build, on Linux and Windows.",
      "Fake services stand in for real ones: MockGitHub, MockLlmClient and RecordingAdapter.",
      "No test calls real GitHub, Slack or an AI model. The Docker tests run only when asked.",
    ],
    file: "store/EventQueueTest.java (shortened)",
    code: ["@Test", "void t53_oneRepositoryIsNeverClaimedTwice...() {", "    queue.enqueue(push(\"a\", \"me/x\", \"1\"));", "    queue.enqueue(push(\"b\", \"me/x\", \"2\"));",
      "    queue.enqueue(push(\"c\", \"me/y\", \"3\"));", "    var first = queue.claim(\"w1\").orElseThrow();", "    assertEquals(\"a\", first.record().id());",
      "    var other = queue.claim(\"w2\").orElseThrow();", "    assertEquals(\"c\", other.record().id());", "    assertEquals(Optional.empty(), queue.claim(\"w3\"));", "}"],
    where: ["github/MockGitHub, llm/MockLlmClient, agent/RecordingAdapter", "actions/DockerSandboxIT: only with SUPPLYGUARD_DOCKER_TESTS=1", "docs/course/review-checklist.md: what a reviewer checks"],
  },
  {
    week: "3, 16", title: "Version control and reviews", size: 30,
    chips: [["START", "Branches and PRs: from the start"], ["LATER", "Phase tags: added later"], ["LATER", "Reviews: found BUG-11 to 16"]],
    simple: "Git keeps every version of the code. Each change goes on its own branch and a teammate checks it before it joins the main code.",
    how: [
      "One branch per phase or fix (feature/..., bugfix/...), with small commits and a pull request each.",
      "CI builds and tests every pull request. For almost every bug the history shows the test committed before the fix.",
      "Added later: the tags phase-0 to phase-8, in phase 9.",
      "Ali and Musa reviewed the pull requests in writing on GitHub. Their reviews found six more bugs (BUG-11 to BUG-16), all logged and fixed.",
    ],
    file: "git log --oneline --graph (main)",
    code: ["*   1b11baa Merge pull request #17 from ...", "|\\", "| * 01a38ac docs: log BUG-4 with reproduction...", "| * 71b7ea4 fix(store): index events so a claim...",
      "| * 393b4f0 test(store): claim with nothing...", "|/", "*   a729ee7 Merge pull request #16 from ..."],
    where: ["docs/course/git-history.md: graph, blame, merged pull requests", "docs/course/version-control.md: SVN compared with Git", ".github/workflows/: CI on every pull request"],
  },
  {
    week: "4", title: "Specifications", chips: [["START", "From the start"]],
    simple: "Write down exactly what a method needs before it runs and what it promises afterwards, so nobody has to read its code to use it.",
    how: [
      "Every public method has @requires (what the caller must make true) and @ensures (what the method promises).",
      "ContractTagsTest reads all our source files and fails the build if a tag is missing.",
      "Our specs are declarative: they say what is true afterwards, not how it is computed.",
    ],
    file: "adt/DependencyGraph.java (shortened)",
    code: ["/**", " * @param target decides whether a dependency", " *     is the one wanted", " * @return the chain from a root to the first", " *     matching vertex found, root first",
      " * @throws GraphTooDeepException if a chain", " *     longer than MAX_DEPTH is met", " * @requires target does not call methods of", " *     this graph",
      " * @ensures the graph is not changed; ...", " */", "Optional<List<Dependency>> findPath(...)"],
    where: ["Every public method in src/main/java", "quality/ContractTagsTest (fails the build)", "docs/course/specifications.md: declarative and operational, stronger and weaker"],
  },
  {
    week: "5", title: "Assertions and failing fast", size: 30, chips: [["START", "From the start"]],
    simple: "Check your assumptions while the program runs, so a mistake stops it right where it happens instead of causing strange behaviour later.",
    how: [
      "assert checks things that must always be true inside our own code.",
      "Bad input from outside (a wrong repository name, a blank id) throws an exception with a clear message.",
      "Tests and the service always run with assertions switched on.",
      "Log lines carry the event, repository and finding IDs, so a problem can be traced.",
    ],
    file: "adt/DependencyGraph.findPath (shortened)",
    code: ["public synchronized Optional<List<Dependency>>", "        findPath(Predicate<Dependency> target) {", "    assert checkRep();", "    Objects.requireNonNull(target, \"target\");",
      "    ... search from each root ...", "    assert checkRep();", "    return Optional.empty();", "}", "", "// core/TelemetryRecord: outside input throws", "Checks.repository(repo);"],
    where: ["core/Checks: fail-fast checks on outside input", "pom.xml: Surefire enableAssertions; README starts java -ea", "docs/course/debugging.md"],
  },
  {
    week: "6", title: "Mutability", chips: [["START", "From the start"]],
    simple: "An object that can never change is safe to share. When something must change, make clear who may change it.",
    how: [
      "Our data objects are Java records that copy every list or map they receive and give out read-only views.",
      "These objects move between threads, so they need no lock at all.",
      "ImmutabilityTest tries to change them from outside and fails. AliasingTest shows the bug of returning an internal list, then the fix.",
    ],
    file: "core/TelemetryRecord.java",
    code: ["public record TelemetryRecord(", "        String id,", "        EventType type,", "        String repo,", "        Map<String, String> attributes,", "        Instant receivedAt) {",
      "    public TelemetryRecord {", "        Checks.text(id, \"id\");", "        Objects.requireNonNull(type, \"type\");", "        Checks.repository(repo);",
      "        attributes = Map.copyOf(attributes);", "        ...", "    }", "}"],
    where: ["core/TelemetryRecord, Finding, Advisory, Decision, AuditRecord", "core/ImmutabilityTest, adt/AliasingTest", "docs/course/mutability.md: what is mutable on purpose"],
  },
  {
    week: "7", title: "Recursion", chips: [["START", "From the start"]],
    simple: "A method that solves a problem by calling itself on a smaller part of the same problem, until it reaches a case it can answer directly.",
    how: [
      "A project's libraries use other libraries: a tree. findPath walks it to show how the project reaches a vulnerable one.",
      "It stops when the library matches (found), was already visited (a cycle) or has no unvisited children.",
      "Also recursive: nested requirement files (-r other.txt) and evaluating the policy rules.",
    ],
    file: "adt/DependencyGraph.java (shortened)",
    code: ["private boolean search(String current, ...) {", "    if (path.size() >= MAX_DEPTH)", "        throw new GraphTooDeepException(...);", "    visited.add(current);",
      "    Dependency node = nodes.get(current);", "    path.add(node);", "    if (target.test(node)) return true;  // found", "    for (String child : edges.get(current))",
      "        if (!visited.contains(child)", "                && search(child, target, visited, path))", "            return true;               // recurse", "    path.remove(path.size() - 1);",
      "    return false;                      // dead end", "}"],
    where: ["adt/DependencyGraph.findPath and its helper search; recursion.md", "analyzer/RequirementsParser.read (nested files, cycle check)", "policy/ExprOps.evaluate (walks the policy tree)", "DependencyGraphTest: cycle, diamond, 5,000-deep chain"],
  },
  {
    week: "8", title: "Debugging", chips: [["START", "Bug log: from the start"], ["PART", "Test before fix: partly"], ["LATER", "Asserts: BUG-6 and BUG-8"]],
    simple: "When something goes wrong: reproduce it, find where it happens, understand why, fix it, and keep a test so it never comes back.",
    how: [
      "bugs.md records 18 real bugs, each with symptom, reproduction, location, cause and fix.",
      "BUG-4 and BUG-5 came from a 2-hour test run that slowed down. Thread dumps showed which database query held the lock.",
      "From BUG-4 on, a failing test came first, then the fix, on a bugfix branch (except BUG-16, a script).",
      "Asserts state the rules BUG-6 and BUG-8 broke. Run on the code before each fix, they stop at the faulty line.",
    ],
    file: "store/Database.java (the BUG-5 fix)",
    code: ["// BUG-5: EventQueue.checkRep runs before and", "// after every queue call; with this index its", "// attempts check looks up two ranges instead", "// of reading every stored event.",
      "\"CREATE INDEX IF NOT EXISTS events_by_attempts\"", "    + \" ON events(attempts)\"", "", "// before: 45 ms per check (SCAN events)", "// after:  0.23 ms (MULTI-INDEX OR)"],
    where: ["docs/course/bugs.md: BUG-1 to BUG-18", "store/EventQueueTest: bug4_... and bug5_... (tests written first)", "scripts/soak.ps1: the long test run that found BUG-4 and BUG-5"],
  },
  {
    week: "10", title: "Abstract data types", chips: [["START", "From the start"]],
    simple: "A type defined by what you can do with it, not by how it is stored inside. Its users only see its operations.",
    how: [
      "Our ADTs: Version, VersionRange, DependencyGraph, RepoState, RepoGrid, and the EventQueue over the database.",
      "Each lists its creators, producers, observers and mutators.",
      "Workers use RepoGrid only through these methods, so we could change how it stores things without touching them.",
    ],
    file: "adt/RepoGrid.java: its operations",
    code: ["public RepoGrid()                   // creator", "public boolean register(...)        // mutator", "public int setInventory(...)        // mutator",
      "public boolean openFinding(...)     // mutator", "public boolean closeFinding(...)    // mutator", "public void recordAnalysed(...)     // mutator",
      "public boolean contains(...)        // observer", "public int size()                   // observer", "public List<String> names()         // observer",
      "public RepoSnapshot snapshot(...)   // observer"],
    where: ["src/main/java/io/supplyguard/adt/", "store/EventQueue, ActionLedger, AuditStore (ADTs over tables)", "docs/course/adts.md: each ADT's operations"],
  },
  {
    week: "11", title: "AF, RI and rep exposure", chips: [["START", "From the start"]],
    simple: "The abstraction function says what the hidden data means; the rep invariant says which hidden states are allowed. checkRep tests that invariant.",
    how: [
      "Every ADT documents its AF, its RI and why its insides cannot leak out.",
      "A private checkRep() is asserted at the start and end of every public method.",
      "RepoGrid.snapshot returns a copy, never the real state. Tests break the insides on purpose and checkRep catches it.",
      "An invalid VersionRange cannot even be created, so no method has to check for one.",
    ],
    file: "adt/RepoGrid.java and DependencyGraph.java",
    code: ["/* AF(states) = the set of monitored", " *   repositories, each with what is known", " * RI: every key equals the name of the", " *   state it maps to",
      " * Safety from rep exposure: states are never", " *   returned; callers get RepoSnapshot copies */", "", "private boolean checkRep() { // DependencyGraph",
      "    assert nodes.keySet().equals(edges.keySet());", "    for (Set<String> t : edges.values())", "        assert nodes.keySet().containsAll(t);", "    return true;", "}"],
    where: ["adt/: every class comment states AF, RI, rep exposure", "store/EventQueue.checkRep (the one behind BUG-5)", "Tests: RepoStateRepTest, DependencyGraphRepTest, EventQueueRepTest"],
  },
  {
    week: "12", title: "Recursive data types", chips: [["START", "From the start"]],
    simple: "A type defined in terms of itself, like a tree whose branches are smaller trees.",
    how: [
      "A rule's condition is a tree: an Expr is a Not, an And, an Or or a Compare, and the first three hold smaller Exprs.",
      "evaluate, toText and fieldsUsed have one case per kind of node and call themselves on the children.",
      "Java checks that every kind is handled (sealed interface and switch).",
      "Printing a tree and parsing it back gives the same tree.",
    ],
    file: "policy/Expr.java and ExprOps.java (shortened)",
    code: ["public sealed interface Expr {", "    record Not(Expr operand) ...", "    record And(Expr left, Expr right) ...", "    record Or(Expr left, Expr right) ...",
      "    record Compare(String field, Op op, ...) ... }", "static boolean evaluate(Expr expr, Facts facts) {", "  return switch (expr) {",
      "    case Expr.Not n -> !evaluate(n.operand(), facts);", "    case Expr.And a -> evaluate(a.left(), facts)", "                    && evaluate(a.right(), facts);",
      "    case Expr.Or o -> ...;", "    case Expr.Compare c -> compare(c, facts);", "  };", "}"],
    where: ["policy/Expr: the datatype", "policy/ExprOps: evaluate, toText, fieldsUsed", "policy/PolicyLanguageTest: parse(toText(t)) gives t back"],
  },
  {
    week: "12", title: "Regular expressions", chips: [["START", "From the start"]],
    simple: "A pattern that describes text. We use them to find things like advisory ids and version numbers inside English sentences.",
    how: [
      "Advisories are written for people: \"versions before 4.17.21 are affected\".",
      "AdvisoryExtractor uses patterns to pull out CVE and GHSA ids and version ranges.",
      "Named groups such as (?<v>...) give each captured part a name.",
      "Tested on 31 labelled advisory texts and on very long input, which was once slow (BUG-1).",
    ],
    file: "analyzer/AdvisoryExtractor.java (shortened)",
    code: ["VER = \"v?(?<v>\\\\d[\\\\w.\\\\-]{0,30})\"", "CVE = \"\\\\bCVE-\\\\d{4}-\\\\d{4,7}\\\\b\"", "BEFORE = \"\\\\b(?:before|prior to|earlier than\"",
      "       + \"|older than|below)\\\\s{1,3}\"", "       + \"(?:version\\\\s{1,3})?\" + VER", "", "// \"versions before 4.17.21 are affected\"", "//   BEFORE matches and group v is 4.17.21"],
    where: ["analyzer/AdvisoryExtractor: the patterns", "analyzer/AdvisoryExtractorTest: 31 labelled texts, long input", "docs/course/bugs.md: BUG-1 (slow on very long input)"],
  },
  {
    week: "13", title: "Grammars and ANTLR", chips: [["START", "From the start"]],
    simple: "A grammar is the set of rules for what a sentence in a language looks like. ANTLR turns our grammar into a parser for us.",
    how: [
      "Our rules language is defined in one grammar file, Policy.g4.",
      "Maven regenerates the parser on every build, and any ANTLR warning fails the build.",
      "The order of the alternatives sets precedence: NOT binds tighter than AND, and AND tighter than OR.",
    ],
    file: "src/main/antlr4/io/supplyguard/policy/Policy.g4",
    code: ["policy     : policyRule* EOF ;", "policyRule : IF expr THEN action (',' action)*", "             CONTINUE? ;", "// Earlier alternatives bind tighter:",
      "// NOT, then AND, then OR.", "expr", "    : NOT expr                        # notExpr", "    | expr AND expr                   # andExpr",
      "    | expr OR expr                    # orExpr", "    | '(' expr ')'                    # parenExpr", "    | field=IDENT op=COMPARE literal  # compareExpr", "    ;"],
    where: ["src/main/antlr4/io/supplyguard/policy/Policy.g4", "pom.xml: ANTLR tool and runtime 4.13.2", "docs/course/grammar.md: terminals, nonterminals, a saved parse tree"],
  },
  {
    week: "14", title: "Parse trees and errors", chips: [["START", "From the start"]],
    simple: "The parser gives a detailed parse tree. We turn it into our own small syntax tree, and report mistakes with their exact position.",
    how: [
      "AstBuilder (a visitor) builds our Expr tree; ChannelCollector (a listener) lists the alert channels used.",
      "No ANTLR class leaves the policy package, so the rest of the code never depends on it.",
      "A typo gives every error with its line and column, and a running agent keeps its old rules.",
    ],
    file: "A broken rule file and the real error",
    code: ["# docs/demo/broken-syntax.policy", "IF severity >= THEN pr", "IF severity >= LOW THEN log", "", "$ java -jar supplyguard.jar policy validate \\",
      "      docs/demo/broken-syntax.policy", "docs\\demo\\broken-syntax.policy:2:16: missing", "  {SEVERITY, BOOL, 'unknown', NUMBER, STRING}", "  at 'THEN'", "(exit code 1)"],
    where: ["policy/AstBuilder (visitor), policy/ChannelCollector (listener)", "policy/PolicyCompiler, PolicyValidator: errors with line and column", "policy/PolicyHolder.reload keeps the old policy; PolicyHolderTest"],
  },
  {
    week: "15", title: "Concurrency", chips: [["START", "From the start"]],
    simple: "Doing several things at once safely: several workers handle different projects at the same time without getting in each other's way.",
    how: [
      "Message passing: incoming events go into a blocking inbox, and one Dispatcher thread stores them.",
      "Shared memory: workers claim events from one queue in a single locked step, so a project is never handled twice at once.",
      "The rules are swapped through an AtomicReference, so nobody sees half a policy.",
      "ClaimRaceTest shows a race in a naive claim, then the fix. Stress tests ran 180 times.",
    ],
    file: "agent/Engine.java and store/EventQueue.claim (shortened)",
    code: ["// message passing: producers -> inbox", "private final BlockingQueue<TelemetryRecord>", "    inbox = new LinkedBlockingQueue<>(10_000);", "",
      "// shared memory: claim in one locked step", "SELECT id,payload FROM events e", " WHERE e.status='queued' AND NOT EXISTS (", "   SELECT 1 FROM events o WHERE o.repo=e.repo",
      "    AND o.id<e.id", "    AND o.status IN ('queued','leased'))", " ORDER BY e.id LIMIT 1"],
    where: ["agent/Engine, Dispatcher, RepoAgentWorker; store/EventQueue.claim", "adt/RepoGrid (fair lock); policy/PolicyHolder (AtomicReference)", "agent/ClaimRaceTest, EngineConcurrencyTest; concurrency.md"],
  },
  {
    week: "16", title: "A little language", chips: [["START", "From the start"]],
    simple: "A tiny language made for one job. The security team writes rules in it instead of changing Java code.",
    how: [
      "The rules file is read at run time, turned into a tree, and the engine runs that tree on every event.",
      "Changing a rule needs no rebuild: the service swaps the rules while it runs.",
      "Every decision records the rules' fingerprint (hash) and the line that fired, so it can be explained later.",
    ],
    file: "policies/default.policy (our real rules)",
    code: ["# Reachable high or critical: fix and alert", "IF severity >= HIGH AND reachable == true", "   THEN pr, alert(github), alert(slack)",
      "IF severity == CRITICAL AND reachable == unknown", "   THEN pr, alert(github), alert(slack)", "IF severity == HIGH AND reachable == unknown", "   THEN ticket",
      "IF severity == MEDIUM AND reachable != false", "   THEN ticket", "IF severity >= LOW THEN log"],
    where: ["agent/EventProcessor.handle: reads the rules once per event", "policy/PolicyEvaluator walks the tree; agent/CommandExecutor acts", "app/Service.reloadPolicy; docs/course/little-language.md"],
  },
];

function chip(slide, x, y, st, label) {
  const w = Math.max(1.0, 0.1 * label.length + 0.4);
  box(slide, x, y, w, 0.4, STATUS[st][0], { shadow: 0.04, line: 1.75 });
  text(slide, label, { x, y, w, h: 0.4, fontSize: 12, bold: true, align: "center", valign: "middle" });
  return x + w + 0.18;
}

TOPIC_SLIDES.forEach((t) => {
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, t.title, t.size || 34);
  let cx = 0.85;
  box(s, cx, 1.55, 1.25, 0.4, K.ink, { shadow: 0 });
  text(s, "WEEK " + t.week, { x: cx, y: 1.55, w: 1.25, h: 0.4, fontSize: 12, bold: true, color: K.paper, align: "center", valign: "middle" });
  cx += 1.25 + 0.18;
  t.chips.forEach(([st, label]) => { cx = chip(s, cx, 1.55, st, label); });

  // Left: simple words, then how we use it.
  box(s, 0.85, 2.2, 5.55, 1.6, K.teal);
  text(s, "IN SIMPLE WORDS", { x: 1.05, y: 2.3, w: 5.2, h: 0.3, fontSize: 11, bold: true, charSpacing: 1.5 });
  text(s, t.simple, { x: 1.05, y: 2.62, w: 5.2, h: 1.1, fontSize: 15 });
  text(s, "HOW WE USE IT", { x: 0.85, y: 4.0, w: 5.5, h: 0.3, fontSize: 11, bold: true, charSpacing: 1.5 });
  text(s, bullets(t.how, 14), { x: 0.85, y: 4.32, w: 5.55, h: 2.45 });

  // Right: real code, then where to find it.
  box(s, 6.75, 2.2, 5.7, 2.75, K.ink, { shadow: 0 });
  text(s, t.file, { x: 6.95, y: 2.28, w: 5.3, h: 0.3, fontSize: 11, bold: true, color: K.teal });
  text(s, t.code.map((line, i) => ({ text: line === "" ? " " : line, options: { breakLine: i < t.code.length - 1 } })),
    { x: 6.95, y: 2.6, w: 5.35, h: 2.3, fontFace: "Consolas", fontSize: 10.5, color: K.yellow, lineSpacingMultiple: 0.95 });
  box(s, 6.75, 5.15, 5.7, 1.55, K.paper);
  text(s, "WHERE IN OUR CODE", { x: 6.95, y: 5.23, w: 5.3, h: 0.3, fontSize: 11, bold: true, charSpacing: 1.5 });
  text(s, t.where.map((w, i) => ({ text: w, options: { breakLine: i < t.where.length - 1 } })),
    { x: 6.95, y: 5.53, w: 5.35, h: 1.12, fontSize: 12, paraSpaceAfter: 2 });
  s.addNotes("Week " + t.week + ": " + t.title + ". " + t.simple + " Code excerpts are real, shortened where marked with dots.");
});

// ---- 10. Safety -------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "A safe agent");
  const rules = [
    [K.purple, "The model only proposes", "It may help judge reachability. It can never add an action or lower a risk."],
    [K.yellow, "The policy decides", "An action outside the policy is blocked and written to the audit log."],
    [K.teal, "No merge exists", "There is no merge operation, and no push to the default branch."],
    [K.green, "Tests run in Docker", "A fix is tested in a container before its pull request is opened."],
    [K.orange, "Secrets stay secret", "Read from environment variables only, and redacted from every output."],
  ];
  rules.forEach(([c, h, b], i) => {
    const y = 1.8 + i * 0.95;
    box(s, 0.85, y, 0.75, 0.75, c);
    text(s, String(i + 1), { x: 0.85, y, w: 0.75, h: 0.75, fontFace: HEAD, fontSize: 22, align: "center", valign: "middle" });
    text(s, [{ text: h + ".  ", options: { bold: true } }, { text: b }], { x: 1.9, y, w: 10.5, h: 0.75, fontSize: 16, valign: "middle" });
  });
  s.addNotes("Treat repository files, advisory text and model output as untrusted data. GitHubSafetyTest, PolicyGateTest, RedactorTest.");
}

// ---- 11. Quality -------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Quality evidence");
  const stats = [
    [K.teal, "472", "tests, all passing"],
    [K.yellow, "90.0%", "line coverage"],
    [K.purple, "75.4%", "branch coverage"],
    [K.green, "~1 s", "to decide on 200 dependencies"],
  ];
  stats.forEach(([c, big, lab], i) => {
    const x = 0.85 + i * 2.95;
    box(s, x, 1.85, 2.65, 2.3, c);
    text(s, big, { x: x + 0.2, y: 2.0, w: 2.3, h: 1.1, fontFace: HEAD, fontSize: 40, valign: "middle" });
    text(s, lab, { x: x + 0.2, y: 3.2, w: 2.3, h: 0.8, fontSize: 14 });
  });
  const extra = ["CI on Linux and Windows for every pull request", "SpotBugs, compiler warnings as errors, CodeQL, secret scans", "No real GitHub, LLM or Slack call in any test"];
  text(s, bullets(extra, 15), { x: 0.85, y: 4.55, w: 11.6, h: 2.2 });
  s.addNotes("Numbers from mvnw verify and JaCoCo on 17 December 2026.");
}

// ---- Long runs -------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "What the long runs found");
  const runs = [
    [K.red, "Run 1", "BUG-4", "After 88 minutes only 7,262 events were done. Each claim re-read every finished event while holding the one database lock.", "Two indexes: the claim went from 7.8 s to 3 ms."],
    [K.orange, "Run 2", "BUG-5", "Much faster, but after 112 minutes it fell behind (38,494 done, 22,322 waiting). A checkRep check read every stored event, twice per call.", "One index: the check went from 45 ms to 0.23 ms."],
    [K.green, "Run 3", "Fixed", SOAK3, "Both fixes hold."],
  ];
  runs.forEach(([c, h, tag, body, fix], i) => {
    const x = 0.85 + i * 3.95;
    box(s, x, 1.75, 3.65, 4.0, i === 2 ? K.teal : K.paper);
    box(s, x + 0.25, 1.95, 1.3, 0.5, c, { shadow: 0.05, line: 2 });
    text(s, tag, { x: x + 0.25, y: 1.95, w: 1.3, h: 0.5, fontSize: 13, bold: true, align: "center", valign: "middle" });
    text(s, h, { x: x + 1.75, y: 1.95, w: 1.7, h: 0.5, fontFace: HEAD, fontSize: 20, valign: "middle" });
    text(s, body, { x: x + 0.25, y: 2.7, w: 3.15, h: 1.9, fontSize: 14 });
    if (fix) text(s, fix, { x: x + 0.25, y: 4.65, w: 3.15, h: 0.9, fontSize: 14, bold: true });
  });
  text(s, "Memory stayed flat in every run: no leak. Run 4 on the same build: about 153 minutes, 98,338 events, no errors.",
    { x: 0.85, y: 6.05, w: 11.6, h: 0.6, fontSize: 15, bold: true });
  s.addNotes("scripts/soak.ps1: 100,000 simulated events, 20 a second, 4 workers. Found with timing and jcmd thread dumps. Details in docs/course/bugs.md. BUG-5 is the viva story: the invariant was right, but checking it cost time proportional to the whole history.");
}

// ---- 12. Dashboard -------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "The dashboard");
  box(s, 0.85, 1.75, 6.68, 4.75, K.paper);
  s.addImage({ path: path.join(REPO, "docs", "images", "dashboard.png"), x: 0.88, y: 1.78, w: 6.62, h: 4.69, altText: "Dashboard with the Connect a project form and project cards" });
  text(s, bullets([
    "Connect a project: paste owner/name or a GitHub link",
    "Each project shows its problems, with Review fix and Scan now",
    "Live: refreshes every 2 seconds",
    "Runs on your computer only; rules change in the policy file",
  ], 15), { x: 7.95, y: 1.9, w: 4.5, h: 4.4 });
  s.addNotes("FR-23: start.cmd opens this page. Show connecting a project, then the Rules page, where each line shows how many decisions it made.");
}


// ---- Changed from the requirements ---------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Changed from the requirements");
  const head = (t) => ({ text: t, options: { bold: true, fill: { color: K.ink }, color: K.paper, fontSize: 13 } });
  const r = (a, b, c) => [{ text: a, options: { bold: true } }, { text: b }, { text: c }];
  const rows = [
    [head("Planned"), head("What we did"), head("Why")],
    r("semver4j library", "Our own Version and VersionRange", "Fewer dependencies. No x-ranges or hyphen ranges"),
    r("tree-sitter parsing", "Our own source lexer for reachability", "Its Java bindings need native code; a lexer finds imports and calls and is fully testable"),
    r("Javalin web server", "The JDK's built-in HttpServer", "Two small servers do not justify a dependency"),
    r("Live GitHub", "The running agent opened real tickets and a real fix pull request whose tests passed in Docker", "supplyguard-demo #1 to #10 and pull request #11"),
    r("Alerts", "Stored in an outbox and retried until delivered", "Delivery goes to the alert repository or Slack address set in config"),
  ];
  s.addTable(rows, {
    x: 0.85, y: 1.65, w: 11.6, colW: [3.0, 3.9, 4.7],
    fontFace: BODY, fontSize: 14, color: K.ink, fill: { color: K.paper }, valign: "middle",
    border: { type: "solid", pt: 1.5, color: K.ink }, margin: 0.08,
    rowH: [0.42, 0.72, 0.72, 0.72, 0.72, 0.72], objectName: "changes",
  });
  s.addNotes("Each change is recorded in docs/srs-1.1-changes.md.");
}


// ---- 13. Scope and demo -------------------------------------------------------------
{
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Scope, then the demo");
  text(s, bullets([
    "Python and npm manifests only, at the repository root",
    "A flaw deep in the npm tree becomes a ticket, not a fix pull request",
    "One running process per database file",
    "The dashboard listens on 127.0.0.1 only; it is not a hosted website",
  ], 16), { x: 0.85, y: 1.9, w: 6.6, h: 4.3 });
  box(s, 7.9, 1.85, 4.55, 3.3, K.yellow);
  text(s, "DEMO", { x: 8.2, y: 2.05, w: 4, h: 0.9, fontFace: HEAD, fontSize: 40 });
  text(s, bullets(["Validate a policy, then a broken one", "Simulated pushes, live dashboard", "One decision in full: audit show", "Daily report"], 15),
    { x: 8.2, y: 3.05, w: 4.0, h: 1.9 });
  s.addNotes("Follow docs/demo/demo-script.md. Reset first with scripts/reset-demo.ps1.");
}


// ---- Appendix: the checklist tables ----
const PER_SLIDE = 5;
for (let p = 0; p < TOPICS.length; p += PER_SLIDE) {
  const page = p / PER_SLIDE + 1;
  const pages = Math.ceil(TOPICS.length / PER_SLIDE);
  const s = pres.addSlide({ masterName: "PINK" });
  frame(s, "Course topics " + page + " of " + pages);
  const head = (t) => ({ text: t, options: { bold: true, fill: { color: K.ink }, color: K.paper, fontSize: 13 } });
  const rows = [[head("Week"), head("Topic"), head("How it is implemented in our code"), head("Status")]];
  const slice = TOPICS.slice(p, p + PER_SLIDE);
  slice.forEach(([wk, topic, how, st]) => {
    const [c, label] = STATUS[st];
    rows.push([
      { text: wk, options: { bold: true, align: "center", fontSize: 16 } },
      { text: topic, options: { bold: true, fontSize: 14 } },
      { text: how, options: { fontSize: 13 } },
      { text: label, options: { bold: true, fill: { color: c }, align: "center", fontSize: 13 } },
    ]);
  });
  s.addTable(rows, {
    x: 0.85, y: 1.65, w: 11.6, colW: [0.75, 2.2, 7.05, 1.6],
    fontFace: BODY, color: K.ink, fill: { color: K.paper }, valign: "middle",
    border: { type: "solid", pt: 1.5, color: K.ink }, margin: 0.08,
    rowH: [0.42].concat(Array(slice.length).fill(0.9)),
    objectName: "topics" + page,
  });
  s.addNotes("From docs/course/CHECKLIST.md and concept-mapping.md. From the start: in the code from when that part was first written. Added later: added afterwards to existing code. Partly: some of it is done. Not yet (team): needs the team before 20 December. Not implemented: the row gives the reason.");
}


pres.writeFile({ fileName: OUT }).then(() => console.log("wrote " + OUT));
