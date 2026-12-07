package io.supplyguard.core;

public record SendAlert(String findingId, Channel channel) implements Command {
    @Override
    public ActionType type() {
        return ActionType.SEND_ALERT;
    }
}
