package io.supplyguard.policy;

import java.util.HashSet;
import java.util.Set;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.ParseTreeWalker;

/**
 * Collects the alert channels a policy uses. A listener, because it only needs to notice one kind
 * of node and returns nothing per node.
 */
final class ChannelCollector extends PolicyBaseListener {
    private final Set<String> channels = new HashSet<>();

    static Set<String> collect(ParseTree tree) {
        ChannelCollector collector = new ChannelCollector();
        ParseTreeWalker.DEFAULT.walk(collector, tree);
        return Set.copyOf(collector.channels);
    }

    @Override
    public void enterAlertAction(PolicyParser.AlertActionContext ctx) {
        if (ctx.channel != null) {
            channels.add(ctx.channel.getText());
        }
    }
}
