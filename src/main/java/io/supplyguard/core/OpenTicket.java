package io.supplyguard.core;

public record OpenTicket(String findingId) implements Command {
    @Override
    public ActionType type() {
        return ActionType.OPEN_TICKET;
    }
}
