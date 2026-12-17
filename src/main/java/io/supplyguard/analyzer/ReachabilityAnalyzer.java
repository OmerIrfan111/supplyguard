package io.supplyguard.analyzer;

import io.supplyguard.analyzer.SourceLexer.Kind;
import io.supplyguard.analyzer.SourceLexer.Token;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Reachability;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Decides statically whether a project uses the vulnerable functions of a package (FR-8).
 *
 * <p>It tracks how the package is imported (plain, alias, from-import, star, require,
 * destructuring, subpath) and then looks for references to the vulnerable functions through those
 * names. Rules, in order: a reference gives REACHABLE with its location; an import with no
 * published function names gives UNKNOWN; a dynamic import, or {@code getattr} on the module, gives
 * UNKNOWN; an import whose vulnerable functions are never referenced gives NOT_REACHABLE. No import
 * at all gives NOT_REACHABLE too, but only if the package's module name is known; a Python package
 * such as pycryptodome is imported under another name (Crypto), so a guessed name gives UNKNOWN.
 *
 * <p>NOT_REACHABLE only means "this project's own code does not call it". For a transitive
 * dependency another library may still call it; callers must treat that case as UNKNOWN.
 *
 * <p>Replaces the tree-sitter design of the plan: the Java binding of tree-sitter needs the foreign
 * function API, which is final only from Java 22, and the project targets Java 21.
 */
public final class ReachabilityAnalyzer {
    /** Files larger than this are skipped, so a huge generated file cannot stall analysis. */
    static final int MAX_FILE_CHARS = 1_000_000;

    /** Packages whose module has another name. */
    private static final Map<String, String> PYPI_MODULES =
            Map.ofEntries(
                    Map.entry("pyyaml", "yaml"),
                    Map.entry("beautifulsoup4", "bs4"),
                    Map.entry("pillow", "PIL"),
                    Map.entry("scikit-learn", "sklearn"),
                    Map.entry("python-dateutil", "dateutil"),
                    Map.entry("opencv-python", "cv2"),
                    Map.entry("opencv-python-headless", "cv2"),
                    Map.entry("pyjwt", "jwt"),
                    Map.entry("msgpack-python", "msgpack"),
                    Map.entry("pycryptodome", "Crypto"),
                    Map.entry("pycrypto", "Crypto"),
                    Map.entry("pycryptodomex", "Cryptodome"),
                    Map.entry("python-jose", "jose"),
                    Map.entry("pyopenssl", "OpenSSL"),
                    Map.entry("mysqlclient", "MySQLdb"),
                    Map.entry("psycopg2-binary", "psycopg2"),
                    Map.entry("djangorestframework", "rest_framework"),
                    Map.entry("gitpython", "git"));

    /**
     * Common packages whose module is known to have the package's own name. For any other package
     * the module name is a guess, so finding no import of it does not show that it is unused.
     */
    private static final Set<String> PYPI_SAME_NAME =
            Set.of(
                    "aiohttp",
                    "babel",
                    "boto3",
                    "botocore",
                    "certifi",
                    "click",
                    "cryptography",
                    "django",
                    "fastapi",
                    "flask",
                    "httpx",
                    "idna",
                    "jinja2",
                    "lxml",
                    "mako",
                    "markdown",
                    "markupsafe",
                    "numpy",
                    "pandas",
                    "paramiko",
                    "pydantic",
                    "pygments",
                    "pymysql",
                    "requests",
                    "rsa",
                    "scipy",
                    "simplejson",
                    "sqlalchemy",
                    "starlette",
                    "tornado",
                    "ujson",
                    "urllib3",
                    "werkzeug");

    private ReachabilityAnalyzer() {}

    /**
     * The verdict.
     *
     * @param reachability what the analysis concluded
     * @param evidence the first reference found, when reachable
     * @param reason a short plain explanation
     * @param imported whether the project imports the package at all
     */
    public record Result(
            Reachability reachability, List<Evidence> evidence, String reason, boolean imported) {
        /**
         * Validates and copies.
         *
         * @param reachability the verdict
         * @param evidence references found
         * @param reason explanation
         * @param imported whether the package is imported
         * @throws NullPointerException if an argument is null
         * @throws IllegalArgumentException if a reachable verdict has no evidence
         * @requires true
         * @ensures evidence() is an unmodifiable copy
         */
        public Result {
            Objects.requireNonNull(reachability, "reachability");
            evidence = List.copyOf(evidence);
            Objects.requireNonNull(reason, "reason");
            if (reachability == Reachability.REACHABLE && evidence.isEmpty()) {
                throw new IllegalArgumentException("A reachable verdict needs evidence");
            }
        }
    }

    /**
     * Analyses a project's source files.
     *
     * @param ecosystem PYPI reads .py files, NPM reads .js, .mjs, .cjs, .jsx, .ts and .tsx files
     * @param packageName the dependency, as named in the manifest
     * @param functions vulnerable function names from the advisory, possibly empty
     * @param files file contents by path; other file types are ignored
     * @return the verdict
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures nothing is executed; the same input always gives the same result
     */
    public static Result analyze(
            Ecosystem ecosystem,
            String packageName,
            Set<String> functions,
            Map<String, String> files) {
        Objects.requireNonNull(ecosystem, "ecosystem");
        Objects.requireNonNull(packageName, "packageName");
        Objects.requireNonNull(functions, "functions");
        Scan scan =
                new Scan(Set.copyOf(functions), ecosystem == Ecosystem.NPM || known(packageName));
        for (var file : new TreeMap<>(files).entrySet()) {
            String path = file.getKey();
            String text = file.getValue();
            if (text == null || text.length() > MAX_FILE_CHARS || !relevant(ecosystem, path)) {
                continue;
            }
            if (ecosystem == Ecosystem.PYPI) {
                scan.python(path, SourceLexer.python(text), pythonModule(packageName));
            } else {
                scan.javascript(path, SourceLexer.javascript(text), packageName);
            }
        }
        return scan.verdict();
    }

    private static boolean relevant(Ecosystem ecosystem, String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.contains("node_modules/") || p.contains("site-packages/")) {
            return false;
        }
        if (ecosystem == Ecosystem.PYPI) {
            return p.endsWith(".py");
        }
        return p.endsWith(".js")
                || p.endsWith(".mjs")
                || p.endsWith(".cjs")
                || p.endsWith(".jsx")
                || p.endsWith(".ts")
                || p.endsWith(".tsx");
    }

    private static String pypiKey(String packageName) {
        return packageName.toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static boolean known(String packageName) {
        String key = pypiKey(packageName);
        return PYPI_MODULES.containsKey(key) || PYPI_SAME_NAME.contains(key);
    }

    static String pythonModule(String packageName) {
        String key = pypiKey(packageName);
        return PYPI_MODULES.getOrDefault(key, key.replace('-', '_').replace('.', '_'));
    }

    /** Accumulates bindings and references over all files. */
    private static final class Scan {
        private final Set<String> functions;
        private final boolean moduleKnown;
        private boolean imported;
        private Optional<Evidence> reference = Optional.empty();
        private Optional<Evidence> dynamic = Optional.empty();
        private boolean reflective;

        Scan(Set<String> functions, boolean moduleKnown) {
            this.functions = functions;
            this.moduleKnown = moduleKnown;
        }

        void python(String path, List<Token> tokens, String module) {
            Set<String> namespaces = new HashSet<>();
            Set<String> direct = new HashSet<>();
            boolean star = false;
            List<List<Token>> statements = split(tokens);
            List<Token> code = new ArrayList<>();
            for (List<Token> s : statements) {
                if (s.isEmpty()) {
                    continue;
                }
                String first = s.get(0).text();
                if (s.get(0).kind() == Kind.IDENT && first.equals("import")) {
                    for (List<Token> part : commaParts(s.subList(1, s.size()))) {
                        String name = dotted(part);
                        if (matches(name, module)) {
                            imported = true;
                            namespaces.add(alias(part).orElse(name.split("\\.")[0]));
                        }
                    }
                    continue;
                }
                if (s.get(0).kind() == Kind.IDENT && first.equals("from")) {
                    int imp = indexOf(s, "import");
                    if (imp > 0 && matches(dotted(s.subList(1, imp)), module)) {
                        imported = true;
                        List<Token> names = s.subList(imp + 1, s.size());
                        if (!names.isEmpty() && names.get(0).text().equals("*")) {
                            star = true;
                        }
                        for (List<Token> part : commaParts(names)) {
                            List<Token> idents =
                                    part.stream().filter(t -> t.kind() == Kind.IDENT).toList();
                            if (idents.isEmpty()) {
                                continue;
                            }
                            String name = idents.get(0).text();
                            String bound = alias(part).orElse(name);
                            if (functions.contains(name)) {
                                direct.add(bound);
                            }
                            namespaces.add(bound);
                        }
                    }
                    continue;
                }
                code.addAll(s);
            }
            for (int i = 0; i < code.size(); i++) {
                Token t = code.get(i);
                if (t.kind() != Kind.IDENT) {
                    continue;
                }
                boolean afterDot = i > 0 && code.get(i - 1).text().equals(".");
                if (!afterDot
                        && (t.text().equals("__import__") || t.text().equals("import_module"))) {
                    dynamic = dynamic.or(() -> Optional.of(new Evidence(path, t.line())));
                }
                if (afterDot && t.text().equals("import_module")) {
                    dynamic = dynamic.or(() -> Optional.of(new Evidence(path, t.line())));
                }
                if (afterDot) {
                    continue;
                }
                if (t.text().equals("getattr")
                        && i + 2 < code.size()
                        && namespaces.contains(code.get(i + 2).text())) {
                    reflective = true;
                }
                if (namespaces.contains(t.text()) && chainHits(code, i)) {
                    found(path, t.line());
                } else if (direct.contains(t.text())) {
                    found(path, t.line());
                } else if (star
                        && functions.contains(t.text())
                        && !(i > 0 && code.get(i - 1).text().equals("def"))) {
                    found(path, t.line());
                }
            }
        }

        void javascript(String path, List<Token> code, String pkg) {
            Set<String> namespaces = new HashSet<>();
            Set<String> direct = new HashSet<>();
            for (int i = 0; i < code.size(); i++) {
                Token t = code.get(i);
                if (t.kind() != Kind.IDENT) {
                    continue;
                }
                boolean afterDot = i > 0 && code.get(i - 1).text().equals(".");
                if (afterDot) {
                    continue;
                }
                if (t.text().equals("import")
                        && i + 1 < code.size()
                        && code.get(i + 1).text().equals("(")) {
                    dynamic = dynamic.or(() -> Optional.of(new Evidence(path, t.line())));
                } else if (t.text().equals("import")) {
                    esImport(code, i, pkg, namespaces, direct);
                } else if (t.text().equals("require")
                        && i + 2 < code.size()
                        && code.get(i + 1).text().equals("(")) {
                    Token arg = code.get(i + 2);
                    if (arg.kind() != Kind.STRING) {
                        dynamic = dynamic.or(() -> Optional.of(new Evidence(path, t.line())));
                    } else {
                        Optional<String> sub = subpath(arg.text(), pkg);
                        if (sub.isPresent()) {
                            imported = true;
                            requireBinding(path, code, i, sub.get(), namespaces, direct);
                        }
                    }
                }
            }
            for (int i = 0; i < code.size(); i++) {
                Token t = code.get(i);
                if (t.kind() != Kind.IDENT || (i > 0 && code.get(i - 1).text().equals("."))) {
                    continue;
                }
                boolean declaration =
                        i + 1 < code.size()
                                && (code.get(i + 1).text().equals("=")
                                        && !(i + 2 < code.size()
                                                && code.get(i + 2).text().equals("=")));
                if (namespaces.contains(t.text()) && chainHits(code, i)) {
                    found(path, t.line());
                } else if (direct.contains(t.text())
                        && !declaration
                        && !insideImportList(code, i)) {
                    found(path, t.line());
                }
            }
        }

        private void esImport(
                List<Token> code, int at, String pkg, Set<String> namespaces, Set<String> direct) {
            int from = -1;
            int end = Math.min(code.size(), at + 200);
            for (int j = at + 1; j < end; j++) {
                Token tj = code.get(j);
                if (tj.kind() == Kind.STRING) {
                    from = j;
                    break;
                }
                if (tj.text().equals(";")) {
                    return;
                }
            }
            if (from < 0) {
                return;
            }
            Optional<String> sub = subpath(code.get(from).text(), pkg);
            if (sub.isEmpty()) {
                return;
            }
            imported = true;
            List<Token> clause = code.subList(at + 1, from);
            boolean inBraces = false;
            for (int j = 0; j < clause.size(); j++) {
                Token c = clause.get(j);
                String s = c.text();
                if (s.equals("{")) {
                    inBraces = true;
                } else if (s.equals("}")) {
                    inBraces = false;
                } else if (s.equals("*")
                        && j + 2 < clause.size()
                        && clause.get(j + 1).text().equals("as")) {
                    namespaces.add(clause.get(j + 2).text());
                    j += 2;
                } else if (c.kind() == Kind.IDENT
                        && !s.equals("from")
                        && !s.equals("type")
                        && !s.equals("as")) {
                    String bound = s;
                    if (j + 2 < clause.size() && clause.get(j + 1).text().equals("as")) {
                        bound = clause.get(j + 2).text();
                        j += 2;
                    }
                    if (inBraces) {
                        if (functions.contains(s)) {
                            direct.add(bound);
                        }
                        namespaces.add(bound);
                    } else {
                        bindDefault(bound, sub.get(), namespaces, direct);
                    }
                }
            }
        }

        private void requireBinding(
                String path,
                List<Token> code,
                int at,
                String sub,
                Set<String> namespaces,
                Set<String> direct) {
            int close = at + 3;
            if (close + 2 < code.size()
                    && code.get(close).text().equals(")")
                    && code.get(close + 1).text().equals(".")
                    && functions.contains(code.get(close + 2).text())) {
                found(path, code.get(close + 2).line());
            }
            if (at >= 2 && code.get(at - 1).text().equals("=")) {
                Token target = code.get(at - 2);
                if (target.kind() == Kind.IDENT) {
                    bindDefault(target.text(), sub, namespaces, direct);
                } else if (target.text().equals("}")) {
                    int open = at - 2;
                    while (open > 0 && !code.get(open).text().equals("{")) {
                        open--;
                    }
                    List<Token> inner = code.subList(open + 1, at - 2);
                    for (List<Token> part : commaParts(inner)) {
                        List<Token> idents =
                                part.stream().filter(t -> t.kind() == Kind.IDENT).toList();
                        if (idents.isEmpty()) {
                            continue;
                        }
                        String name = idents.get(0).text();
                        String bound = idents.get(idents.size() - 1).text();
                        if (functions.contains(name)) {
                            direct.add(bound);
                        }
                        namespaces.add(bound);
                    }
                }
            }
        }

        private void bindDefault(
                String bound, String sub, Set<String> namespaces, Set<String> direct) {
            String last = sub.isEmpty() ? "" : sub.substring(sub.lastIndexOf('/') + 1);
            if (!last.isEmpty() && functions.contains(last)) {
                direct.add(bound);
            } else {
                namespaces.add(bound);
            }
        }

        private static boolean insideImportList(List<Token> code, int i) {
            for (int j = i - 1; j >= 0 && j >= i - 50; j--) {
                String s = code.get(j).text();
                if (s.equals("}") || s.equals(";") || s.equals(")")) {
                    return false;
                }
                if (s.equals("{")) {
                    return j > 0
                            && (code.get(j - 1).text().equals("import")
                                    || code.get(j - 1).text().equals(",")
                                    || code.get(j - 1).text().equals("const")
                                    || code.get(j - 1).text().equals("let")
                                    || code.get(j - 1).text().equals("var"));
                }
            }
            return false;
        }

        private boolean chainHits(List<Token> code, int i) {
            int j = i + 1;
            while (j + 1 < code.size()
                    && code.get(j).text().equals(".")
                    && code.get(j + 1).kind() == Kind.IDENT) {
                if (functions.contains(code.get(j + 1).text())) {
                    return true;
                }
                j += 2;
            }
            return false;
        }

        private void found(String path, int line) {
            if (reference.isEmpty()) {
                reference = Optional.of(new Evidence(path, line));
            }
        }

        Result verdict() {
            if (reference.isPresent()) {
                Evidence e = reference.get();
                return new Result(
                        Reachability.REACHABLE,
                        List.of(e),
                        "A vulnerable function is used at " + e.file() + " line " + e.line(),
                        true);
            }
            if (imported && functions.isEmpty()) {
                return new Result(
                        Reachability.UNKNOWN,
                        List.of(),
                        "The package is imported, but the advisory names no functions",
                        true);
            }
            if (dynamic.isPresent()) {
                return new Result(
                        Reachability.UNKNOWN,
                        List.of(),
                        "A dynamic import at "
                                + dynamic.get().file()
                                + " line "
                                + dynamic.get().line()
                                + " cannot be resolved statically",
                        imported);
            }
            if (reflective) {
                return new Result(
                        Reachability.UNKNOWN,
                        List.of(),
                        "The module is accessed through getattr",
                        true);
            }
            if (imported) {
                return new Result(
                        Reachability.NOT_REACHABLE,
                        List.of(),
                        "The package is imported but its vulnerable functions are never referenced",
                        true);
            }
            if (!moduleKnown) {
                return new Result(
                        Reachability.UNKNOWN,
                        List.of(),
                        "No import was found, but the package may be imported under another name",
                        false);
            }
            return new Result(
                    Reachability.NOT_REACHABLE,
                    List.of(),
                    "The package is never imported by the project's code",
                    false);
        }
    }

    private static boolean matches(String dottedName, String module) {
        return dottedName.equals(module) || dottedName.startsWith(module + ".");
    }

    private static Optional<String> subpath(String spec, String pkg) {
        if (spec.equals(pkg)) {
            return Optional.of("");
        }
        if (spec.startsWith(pkg + "/")) {
            return Optional.of(spec.substring(pkg.length() + 1));
        }
        return Optional.empty();
    }

    private static List<List<Token>> split(List<Token> tokens) {
        List<List<Token>> out = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        for (Token t : tokens) {
            if (t.kind() == Kind.NEWLINE || t.text().equals(";")) {
                out.add(current);
                current = new ArrayList<>();
            } else {
                current.add(t);
            }
        }
        out.add(current);
        return out;
    }

    private static List<List<Token>> commaParts(List<Token> tokens) {
        List<List<Token>> parts = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        for (Token t : tokens) {
            if (t.text().equals(",")) {
                parts.add(current);
                current = new ArrayList<>();
            } else if (!t.text().equals("(") && !t.text().equals(")")) {
                current.add(t);
            }
        }
        parts.add(current);
        return parts;
    }

    private static String dotted(List<Token> tokens) {
        StringBuilder sb = new StringBuilder();
        for (Token t : tokens) {
            if (t.kind() == Kind.IDENT && t.text().equals("as")) {
                break;
            }
            if (t.kind() == Kind.IDENT || t.text().equals(".")) {
                sb.append(t.text());
            }
        }
        return sb.toString();
    }

    private static Optional<String> alias(List<Token> part) {
        for (int i = 0; i + 1 < part.size(); i++) {
            if (part.get(i).kind() == Kind.IDENT && part.get(i).text().equals("as")) {
                return Optional.of(part.get(i + 1).text());
            }
        }
        return Optional.empty();
    }

    private static int indexOf(List<Token> s, String word) {
        for (int i = 0; i < s.size(); i++) {
            if (s.get(i).kind() == Kind.IDENT && s.get(i).text().equals(word)) {
                return i;
            }
        }
        return -1;
    }
}
