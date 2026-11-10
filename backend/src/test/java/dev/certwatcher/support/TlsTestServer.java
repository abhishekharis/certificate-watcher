package dev.certwatcher.support;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.security.KeyStore;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

/** Tiny in-process server on a loopback ephemeral port: either completes TLS handshakes, or accepts and never answers. */
public final class TlsTestServer implements AutoCloseable {

    private final ServerSocket server;
    private final List<java.net.Socket> held = new CopyOnWriteArrayList<>();
    private volatile boolean running = true;

    private TlsTestServer(ServerSocket server, boolean tls) {
        this.server = server;
        Thread.ofVirtual().start(() -> {
            while (running) {
                try {
                    var socket = server.accept();
                    if (tls) {
                        try (SSLSocket ssl = (SSLSocket) socket) {
                            ssl.startHandshake();
                        } catch (IOException ignored) {
                            // client may disconnect right after reading the certificate
                        }
                    } else {
                        held.add(socket); // accept the TCP connection, then say nothing
                    }
                } catch (IOException e) {
                    return;
                }
            }
        });
    }

    public static TlsTestServer serving(KeyStore keyStore) {
        try {
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(keyStore, TestCertificates.PASSWORD);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(kmf.getKeyManagers(), null, null);
            SSLServerSocket socket = (SSLServerSocket) context.getServerSocketFactory()
                    .createServerSocket(0, 50, InetAddress.getLoopbackAddress());
            return new TlsTestServer(socket, true);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static TlsTestServer hanging() {
        try {
            return new TlsTestServer(new ServerSocket(0, 50, InetAddress.getLoopbackAddress()), false);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public int port() {
        return server.getLocalPort();
    }

    @Override
    public void close() throws IOException {
        running = false;
        server.close();
        for (var socket : held) {
            socket.close();
        }
    }
}
