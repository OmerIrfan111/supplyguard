package io.supplyguard.core;

public record WriteLog(String findingId) implements Command {
    @Override
    public ActionType type() {
        return ActionType.WRITE_LOG;
    }
}
