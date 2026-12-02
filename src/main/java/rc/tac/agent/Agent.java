package rc.tac.agent;

import rc.tac.json.Json;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Agent 客户端：按 OpenAI 工具调用协议与模型服务交互，
 * 收到 tool_calls 后在本地执行 {@link ToolRegistry} 中的真实工具，
 * 把结果作为 role=tool 消息回灌，直到模型给出最终回答。
 */
public final class Agent {

    public record Result(String answer, List<String> trace) {}

    private final String baseUrl;
    private final ToolRegistry tools;
    private final Instant now;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public Agent(String baseUrl, ToolRegistry tools, Instant now) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.tools = tools;
        this.now = now;
    }

    public Result ask(String question, Consumer<String> log) throws Exception {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt()));
        messages.add(Map.of("role", "user", "content", question));

        List<String> trace = new ArrayList<>();
        for (int iter = 0; iter < 10; iter++) {
            Map<String, Object> req = new java.util.LinkedHashMap<>();
            req.put("model", SimModelServer.MODEL_NAME);
            req.put("messages", messages);
            req.put("tools", tools.schemas());
            req.put("temperature", 0.2);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/v1/chat/completions"))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .timeout(Duration.ofSeconds(30))
                    .POST(HttpRequest.BodyPublishers.ofString(Json.write(req), StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() != 200) {
                throw new IllegalStateException("模型服务返回 HTTP " + resp.statusCode() + ": "
                        + resp.body().substring(0, Math.min(500, resp.body().length())));
            }

            Map<String, Object> response = Json.parseObject(resp.body());
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
            @SuppressWarnings("unchecked")
            Map<String, Object> message = (Map<String, Object>) choices.get(0).get("message");
            messages.add(message);

            Object toolCallsObj = message.get("tool_calls");
            if (!(toolCallsObj instanceof List<?> toolCalls) || toolCalls.isEmpty()) {
                String answer = String.valueOf(message.getOrDefault("content", ""));
                return new Result(answer, trace);
            }

            for (Object tcObj : toolCalls) {
                @SuppressWarnings("unchecked")
                Map<String, Object> tc = (Map<String, Object>) tcObj;
                @SuppressWarnings("unchecked")
                Map<String, Object> fn = (Map<String, Object>) tc.get("function");
                String name = String.valueOf(fn.get("name"));
                String argsStr = String.valueOf(fn.getOrDefault("arguments", "{}"));
                trace.add("CALL " + name + " " + argsStr);
                if (log != null) log.accept("  🔧 [模型调用工具] " + name + "  参数: " + argsStr);

                Map<String, Object> args;
                try {
                    args = argsStr == null || argsStr.isBlank() ? Map.of() : Json.parseObject(argsStr);
                } catch (Exception e) {
                    args = Map.of();
                }
                String result = tools.call(name, args);
                trace.add("RESULT " + name + " " + result);
                if (log != null) log.accept("     ↳ [工具返回] " + abbreviate(result, 480));

                Map<String, Object> toolMsg = new java.util.LinkedHashMap<>();
                toolMsg.put("role", "tool");
                toolMsg.put("tool_call_id", tc.get("id"));
                toolMsg.put("name", name);
                toolMsg.put("content", result);
                messages.add(toolMsg);
            }
        }
        throw new IllegalStateException("Agent 超过最大工具轮数（10）仍未给出最终回答");
    }

    private String systemPrompt() {
        return """
                你是“北京 B7HQ 业余无线电俱乐部”的竞赛战术助手，运行在无互联网的俱乐部机房，
                由本机仿真模型服务驱动。你的职责是回答值机员“现在该去哪个波段”，并在需要时
                排出未来几小时的换波段计划。

                你必须通过调用提供的工具获取事实，不要凭空编造传播数据或日志：
                - propagation_overview：各波段对各地区的传播概览（SFI→MUF、大圆距离、晨昏线、rho）；
                - propagation_path：指定波段/地区的详细传播计算；
                - log_query：本地合成竞赛日志（已取得倍数分区、各波段速率、最近通联）；
                - build_schedule：满足 10 分钟驻留与单人强制休息规则的最优时刻表。

                计分规则（本仿真竞赛）：每条通联 1 分，总分 = 通联分 × 乘数；乘数 = 已取得的
                竞赛分区数（含计划中新拿下的分区）。一个新倍数会放大全部通联分，通常比多打
                几个普通通联更有价值，因此选波段要同时看传播窗口和未取得倍数方向。

                回答使用中文，结论先行，给出具体波段/频率/目标地区和关键数字依据，
                并提醒 10 分钟驻留与 60/20 分钟强制休息规则。当前仿真时间（UTC）：%s。
                """.formatted(now);
    }

    static String abbreviate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + " …（共 " + s.length() + " 字符）";
    }
}
