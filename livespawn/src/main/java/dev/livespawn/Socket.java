package dev.livespawn;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** WebSocket local que se reconecta solo. */
public final class Socket implements WebSocket.Listener {
    private final String label;
    private final URI uri;
    private final String hello;
    private final Consumer<String> onMessage;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final StringBuilder buffer = new StringBuilder();
    private ScheduledExecutorService timer;
    private volatile WebSocket ws;
    private volatile boolean connecting;

    public Socket(String label, String url, String hello, Consumer<String> onMessage) {
        this.label = label;
        this.uri = URI.create(url);
        this.hello = hello;
        this.onMessage = onMessage;
    }

    public synchronized void start() {
        timer = Executors.newSingleThreadScheduledExecutor();
        timer.scheduleWithFixedDelay(this::connect, 0, 5, TimeUnit.SECONDS);
    }

    public synchronized void stop() {
        if (timer != null) timer.shutdownNow();
        if (ws != null) ws.abort();
        ws = null;
    }

    public boolean connected() {
        return ws != null;
    }

    private void connect() {
        if (ws != null || connecting) return;
        connecting = true;
        ScheduledExecutorService owner = timer;
        client.newWebSocketBuilder().buildAsync(uri, this).whenComplete((socket, error) -> {
            synchronized (this) {
                connecting = false;
                if (error != null) return;
                if (owner != timer || owner.isShutdown()) { socket.abort(); return; }
                ws = socket;
                LiveSpawn.LOG.info("Conectado a {}", label);
                if (hello != null) socket.sendText(hello, true);
            }
        });
    }

    @Override
    public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
        buffer.append(data);
        if (last) {
            String text = buffer.toString();
            buffer.setLength(0);
            try {
                onMessage.accept(text);
            } catch (Exception e) {
                LiveSpawn.LOG.warn("Mensaje de {} no entendido: {}", label, text, e);
            }
        }
        socket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
        ws = null;
        return null;
    }

    @Override
    public void onError(WebSocket socket, Throwable error) {
        ws = null;
    }
}
