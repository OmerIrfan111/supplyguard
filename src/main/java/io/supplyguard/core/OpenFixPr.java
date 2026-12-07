package io.supplyguard.core;

public record OpenFixPr(String findingId) implements Command {
    @Override
    public ActionType type() {
        return ActionType.OPEN_FIX_PR;
    }
}
