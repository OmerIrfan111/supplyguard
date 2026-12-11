package io.supplyguard.actions;

import io.supplyguard.analyzer.RequirementsParser;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Changes one dependency's version in a manifest, touching only the needed characters (FR-14).
 * Everything else, including comments, markers, extras, order and formatting, stays as it was.
 * Stateless, therefore thread-safe.
 */
public final class DependencyEditor {
    private static final Pattern REQ_LINE =
            Pattern.compile(
                    "^(?<name>[A-Za-z0-9][A-Za-z0-9._-]{0,200})(?<extras>\\[[^\\]]{0,200}\\])?\\s{0,20}"
                            + "(?<op>==|>=|~=|===)\\s{0,20}(?<ver>[A-Za-z0-9.!+*_-]{1,64})");
    private static final String SECTIONS =
            "dependencies|devDependencies|optionalDependencies|peerDependencies";

    private DependencyEditor() {}

    /**
     * Sets a package's version in requirements.txt.
     *
     * @param text file content
     * @param name package name, compared after PEP 503 normalisation
     * @param version the new version
     * @return the edited text, or empty if no line pins or bounds the package with ==, ===, &gt;=
     *     or ~=
     * @requires no argument is null
     * @ensures only the version characters of matching lines change
     */
    public static Optional<String> editRequirements(String text, String name, String version) {
        String wanted = RequirementsParser.normalise(name);
        String[] lines = text.split("\n", -1);
        boolean changed = false;
        for (int i = 0; i < lines.length; i++) {
            Matcher m = REQ_LINE.matcher(lines[i]);
            if (m.find() && RequirementsParser.normalise(m.group("name")).equals(wanted)) {
                lines[i] =
                        lines[i].substring(0, m.start("ver"))
                                + version
                                + lines[i].substring(m.end("ver"));
                changed = true;
            }
        }
        return changed ? Optional.of(String.join("\n", lines)) : Optional.empty();
    }

    /**
     * Sets a package's version in package.json, keeping a leading ^, ~, = or &gt;= operator.
     *
     * @param text file content
     * @param name exact package name
     * @param version the new version
     * @return the edited text, or empty if no dependency section names the package with a plain
     *     version
     * @requires no argument is null
     * @ensures only the version characters change
     */
    public static Optional<String> editPackageJson(String text, String name, String version) {
        Matcher section =
                Pattern.compile("\"(?:" + SECTIONS + ")\"\\s*:\\s*\\{([^{}]*)\\}").matcher(text);
        Pattern entry =
                Pattern.compile(
                        "\""
                                + Pattern.quote(name)
                                + "\"\\s*:\\s*\"(?<prefix>\\^|~|=|>=)?(?<ver>\\d[0-9A-Za-z.+-]{0,63})\"");
        StringBuilder out = new StringBuilder();
        int last = 0;
        boolean changed = false;
        while (section.find()) {
            Matcher m = entry.matcher(text);
            m.region(section.start(1), section.end(1));
            while (m.find()) {
                out.append(text, last, m.start("ver")).append(version);
                last = m.end("ver");
                changed = true;
            }
        }
        if (!changed) {
            return Optional.empty();
        }
        out.append(text.substring(last));
        return Optional.of(out.toString());
    }
}
