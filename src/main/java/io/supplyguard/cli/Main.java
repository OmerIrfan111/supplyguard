package io.supplyguard.cli;

import java.io.PrintWriter;
import java.util.Map;

public final class Main {
    private Main() {}

    public static int execute(
            String[] args,
            Map<String, String> env,
            PrintWriter out,
            PrintWriter err,
            CommandRunner runner) {
        throw new UnsupportedOperationException();
    }
}
