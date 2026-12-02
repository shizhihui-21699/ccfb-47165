package rc.tac.agent;

import rc.tac.json.Json;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本机仿真“模型”的推理大脑。
 *
 * <p>它模拟一个会使用工具的对话模型：根据对话历史决定下一批 tool_calls
 * （先传播概览 → 并行查日志倍数与速率 → 对排名前二的候选路径做详算 →
 * 最后用 {@link AnswerComposer} 生成中文回答）。决策完全确定性、可复现，
 * 但协议与真实 OpenAI 兼容服务一致（chat.completions + tools/tool_calls），
 * 因此把 {@code MODEL_URL} 指向本机 Ollama/vLLM 等服务即可替换该仿真大脑。</p>
 */
public final class MockModelBrain {

    private final AtomicInteger callSeq = new AtomicInteger();

    /** 返回 assistant 消息（要么含 tool_calls，要么含最终 content）。 */
    public Map<String, Object> respond(List<Map<String, Object>> messages) {
        Map<String, String> callNameById = new HashMap<>();
        for (Map<String, Object> m : messages) {
            Object tcs = m.get("tool_calls");
            if (tcs instanceof List<?> list) {
                for (Object o : list) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> tc = (Map<String, Object>) o;
                    Object fnObj = tc.get("function");
                    if (fnObj instanceof Map<?, ?> fn) {
                        callNameById.put(String.valueOf(tc.get("id")), String.valueOf(fn.get("name")));
                    }
                }
            }
        }

        List<ToolResult> results = new ArrayList<>();
        for (Map<String, Object> m : messages) {
            if ("tool".equals(m.get("role"))) {
                String id = String.valueOf(m.get("tool_call_id"));
                results.add(new ToolResult(callNameById.getOrDefault(id, "?"),
                        String.valueOf(m.getOrDefault("content", ""))));
            }
        }

        String question = firstUserText(messages);
        boolean planIntent = isPlanQuestion(question);

        if (planIntent) {
            boolean scheduleDone = results.stream().anyMatch(r -> "build_schedule".equals(r.name()));
            if (!scheduleDone) {
                return toolCallMessage(List.of(new CallSpec("build_schedule", Map.of("hours", 4))));
            }
            return finalMessage(AnswerComposer.compose(question, results));
        }

        long overviewCount = results.stream().filter(r -> "propagation_overview".equals(r.name())).count();
        long logCount = results.stream().filter(r -> "log_query".equals(r.name())).count();
        long pathCount = results.stream().filter(r -> "propagation_path".equals(r.name())).count();
        long scheduleCount = results.stream().filter(r -> "build_schedule".equals(r.name())).count();

        if (overviewCount == 0) {
            return toolCallMessage(List.of(new CallSpec("propagation_overview", new LinkedHashMap<>())));
        }
        if (logCount < 2) {
            return toolCallMessage(List.of(
                    new CallSpec("log_query", kv("view", "multipliers")),
                    new CallSpec("log_query", kv("view", "band_rates", "sinceHours", 6))));
        }
        if (pathCount == 0) {
            List<CallSpec> paths = rankCandidates(results);
            if (paths.isEmpty()) {
                return finalMessage(AnswerComposer.compose(question, results));
            }
            return toolCallMessage(paths);
        }
        // 证据齐备后，再调用规划工具得到全局最优时刻表，让“现在的建议”与计划第一动作对齐
        if (scheduleCount == 0) {
            return toolCallMessage(List.of(new CallSpec("build_schedule", Map.of("hours", 4))));
        }
        return finalMessage(AnswerComposer.compose(question, results));
    }

    // ------------------------------------------------------------------

    private record CallSpec(String name, Map<String, Object> args) {}

    private Map<String, Object> toolCallMessage(List<CallSpec> calls) {
        List<Map<String, Object>> toolCalls = new ArrayList<>();
        for (CallSpec c : calls) {
            Map<String, Object> fn = new LinkedHashMap<>();
            fn.put("name", c.name());
            fn.put("arguments", Json.write(c.args()));
            Map<String, Object> tc = new LinkedHashMap<>();
            tc.put("id", "call_sim_" + callSeq.incrementAndGet() + "_" + System.nanoTime() % 100000);
            tc.put("type", "function");
            tc.put("function", fn);
            toolCalls.add(tc);
        }
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", "assistant");
        msg.put("content", null);
        msg.put("tool_calls", toolCalls);
        return msg;
    }

    private Map<String, Object> finalMessage(String content) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", "assistant");
        msg.put("content", content);
        return msg;
    }

    /** 用概览 + 日志倍数结果给候选波段/地区打分，取前两个不同波段做路径详算。 */
    @SuppressWarnings("unchecked")
    private List<CallSpec> rankCandidates(List<ToolResult> results) {
        Map<String, Object> ov = null;
        Map<String, Object> mult = null;
        for (ToolResult r : results) {
            try {
                if ("propagation_overview".equals(r.name()) && ov == null) {
                    ov = Json.parseObject(r.content());
                }
                if ("log_query".equals(r.name()) && mult == null) {
                    Map<String, Object> m = Json.parseObject(r.content());
                    if ("multipliers".equals(m.get("view"))) mult = m;
                }
            } catch (Exception ignored) {
                // 工具结果应为合法 JSON；忽略解析失败
            }
        }
        if (ov == null) return List.of();
        Set<Integer> unworkedZones = AnswerComposer.unworkedZones(mult);

        List<double[]> scored = new ArrayList<>(); // {score, bandIndex?}
        List<String[]> refs = new ArrayList<>();  // {bandId, regionId}
        Object bandsObj = ov.get("bands");
        if (!(bandsObj instanceof List<?> bands)) return List.of();
        for (Object bo : bands) {
            Map<String, Object> band = (Map<String, Object>) bo;
            String bandId = Json.str(band, "band", "?");
            double openScore = Json.num(band, "openScore", 0);
            Object pathsObj = band.get("paths");
            if (!(pathsObj instanceof List<?> paths) || paths.isEmpty()) continue;
            Map<String, Object> best = (Map<String, Object>) paths.get(0); // 引擎已按 rho 排序
            double rho = Json.num(best, "rho", 0);
            int zone = Json.integer(best, "cqZone", -1);
            String regionId = Json.str(best, "regionId", "?");
            // 仿真模型的排序准则：传播开放度为主，未取得倍数加成，再叠加波段综合分
            double score = rho + (unworkedZones.contains(zone) ? 0.45 : 0.0) + 0.05 * openScore;
            scored.add(new double[]{score});
            refs.add(new String[]{bandId, regionId});
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < scored.size(); i++) order.add(i);
        order.sort((a, b) -> Double.compare(scored.get(b)[0], scored.get(a)[0]));

        List<CallSpec> out = new ArrayList<>();
        Set<String> usedBands = new java.util.HashSet<>();
        for (int idx : order) {
            String[] ref = refs.get(idx);
            if (!usedBands.add(ref[0])) continue;
            out.add(new CallSpec("propagation_path", kv("band", ref[0], "regionId", ref[1])));
            if (out.size() >= 2) break;
        }
        return out;
    }

    private static String firstUserText(List<Map<String, Object>> messages) {
        for (Map<String, Object> m : messages) {
            if ("user".equals(m.get("role"))) return String.valueOf(m.getOrDefault("content", ""));
        }
        return "";
    }

    private static boolean isPlanQuestion(String q) {
        if (q == null) return false;
        return q.contains("计划") || q.contains("安排") || q.contains("排班")
                || q.contains("时刻表") || q.contains("时间表")
                || (q.contains("接下来") && (q.contains("小时") || q.contains("几")))
                || q.contains("未来几个小时");
    }

    private static Map<String, Object> kv(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }
}
