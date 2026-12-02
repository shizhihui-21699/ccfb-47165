package rc.tac.agent;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import rc.tac.json.Json;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

/**
 * 本机仿真模型服务：一个极简的 OpenAI Chat Completions 兼容 HTTP 服务，
 * 由 {@link MockModelBrain} 充当“模型”。俱乐部机房无互联网，
 * 战术助手通过 loopback HTTP 调用它完成工具调用闭环。
 *
 * <p>独立运行：{@code ./run.sh serve-model --port 8787}，然后可用 curl 验证：
 * <pre>
 * curl -s localhost:8787/v1/chat/completions -H 'Content-Type: application/json' \
 *   -d '{"messages":[{"role":"user","content":"现在该去哪个波段？"}],"tools":[]}'
 * </pre>
 * 助手主程序在 {@code ask/demo} 时也会在随机端口内嵌启动本服务。</p>
 */
public final class SimModelServer implements AutoCloseable {

    public static final String MODEL_NAME = "local-sim-radio-assistant-1";

    private final HttpServer server;
    private final MockModelBrain brain = new MockModelBrain();
    private final CountDownLatch alive = new CountDownLatch(1);

    private SimModelServer(HttpServer server) {
        this.server = server;
    }

    public static SimModelServer start(int port) throws IOException {
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        SimModelServer self = new SimModelServer(http);
        http.createContext("/v1/chat/completions", self::handleChat);
        http.createContext("/healthz", self::handleHealth);
        http.setExecutor(Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "sim-model-http");
            t.setDaemon(true);
            return t;
        }));
        http.start();
        return self;
    }

    public static SimModelServer startEphemeral() throws IOException {
        return start(0);
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** 阻塞直到进程被中断（独立 serve-model 用法）。 */
    public void await() throws InterruptedException {
        alive.await();
    }

    @Override
    public void close() {
        server.stop(0);
        alive.countDown();
    }

    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void handleChat(HttpExchange ex) throws IOException {
        try {
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                sendJson(ex, 405, Map.of("error", "仅支持 POST"));
                return;
            }
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, Object> req = Json.parseObject(body);
            Object messagesObj = req.get("messages");
            if (!(messagesObj instanceof List<?> messagesList)) {
                sendJson(ex, 400, Map.of("error", "缺少 messages 数组"));
                return;
            }
            List<Map<String, Object>> messages = new java.util.ArrayList<>();
            for (Object o : messagesList) messages.add((Map<String, Object>) o);

            Map<String, Object> message = brain.respond(messages);
            boolean hasToolCalls = message.get("tool_calls") instanceof List<?> l && !l.isEmpty();

            Map<String, Object> choice = new LinkedHashMap<>();
            choice.put("index", 0);
            choice.put("message", message);
            choice.put("finish_reason", hasToolCalls ? "tool_calls" : "stop");

            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("id", "chatcmpl-sim-" + Instant.now().toEpochMilli());
            resp.put("object", "chat.completion");
            resp.put("created", Instant.now().getEpochSecond());
            resp.put("model", MODEL_NAME);
            resp.put("choices", List.of(choice));
            resp.put("usage", Map.of("prompt_tokens", 0, "completion_tokens", 0, "total_tokens", 0));
            sendJson(ex, 200, resp);
        } catch (Exception e) {
            sendJson(ex, 500, Map.of("error", Map.of("message", String.valueOf(e.getMessage()))));
        }
    }

    private void handleHealth(HttpExchange ex) throws IOException {
        sendJson(ex, 200, Map.of(
                "status", "ok",
                "service", "local-sim-radio-model",
                "model", MODEL_NAME,
                "offline", true));
    }

    private void sendJson(HttpExchange ex, int code, Object payload) throws IOException {
        byte[] b = Json.write(payload).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(b);
        }
    }
}
