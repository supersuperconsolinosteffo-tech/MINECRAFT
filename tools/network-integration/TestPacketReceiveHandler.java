package dev.maceroulette.networktest;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import java.util.function.Consumer;

/** Test-only Netty tap placed immediately before Paper's packet_handler. */
final class TestPacketReceiveHandler extends ChannelInboundHandlerAdapter {
    private final Consumer<Object> observer;

    TestPacketReceiveHandler(Consumer<Object> observer) {
        this.observer = observer;
    }

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
        try {
            observer.accept(message);
        } catch (Throwable diagnosticFailure) {
            // Diagnostics must never alter packet delivery or disconnect the test player.
        }
        // Observation only: pass the original decoded packet to Paper unchanged.
        context.fireChannelRead(message);
    }
}
