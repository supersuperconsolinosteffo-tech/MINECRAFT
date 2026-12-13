package dev.maceroulette.network;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Wire encoder for the standard BungeeCord Connect subchannel (UTF-8 strings prefixed by length). */
public final class ProxyMessageCodec {
    private ProxyMessageCodec() {
    }

    public static byte[] connect(String destination) {
        if (!ProxyServerName.isValid(destination)) {
            throw new IllegalArgumentException("Invalid proxy server label");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                out.writeUTF("Connect");
                out.writeUTF(destination);
            }
            return bytes.toByteArray();
        } catch (IOException impossibleForMemoryStream) {
            throw new IllegalStateException("Could not encode proxy transfer", impossibleForMemoryStream);
        }
    }
}
