package rc.tac.agent;

import rc.tac.json.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 仿真“模型”的答案合成：把工具返回的 JSON 结果组织成中文战术建议。
 * 真实部署时这一层由本地大模型（Ollama 等）承担；离线评测由本确定性合成器
 * 保证回答始终引用真实工具算出的数值。
 */
public final class AnswerComposer {

    private AnswerComposer() {}

    public static String compose(String question, List<ToolResult> results) {
        boolean planIntent = question != null &&
                (question.contains("计划") || question.contains("安排") || question.contains("排班")
                        || question.contains("时刻表") || question.contains("时间表")
                        || question.contains("接下来") || question.contains("未来")
                        || question.contains("几小时"));

        if (planIntent) return composePlan(results);
        if (question != null && (question.contains("你好") || question.trim().equalsIgnoreCase("hi")
                || question.trim().equalsIgnoreCase("hello"))) {
            return "你好，我是俱乐部的离线竞赛战术助手（本机仿真模型驱动，无需互联网）。"
                    + "你可以问我“现在该去哪个波段？”，我会调用传播计算与日志查询工具给出建议；"
                    + "也可以让我“排一下接下来 4 小时的换波段计划”。";
        }
        return composeAdvice(results);
    }

    // ------------------------------------------------------------------
    // “现在去哪个波段”的建议
    // ------------------------------------------------------------------

    private static String composeAdvice(List<ToolResult> results) {
        Map<String, Object> ov = findJson(results, "propagation_overview");
        Map<String, Object> mult = findLogMultipliers(results);
        Map<String, Object> rates = findLogView(results, "band_rates");
        Map<String, Object> sch = findJson(results, "build_schedule");
        List<Map<String, Object>> paths = findAllJson(results, "propagation_path");
        if (paths.isEmpty()) {
            return "工具结果不足，无法给出建议（仿真模型流程异常）。";
        }

        // 结论以全局规划的第一动作为准；若该波段/地区恰有路径详算结果则引用它，
        // 否则退回模型即时排序的第一候选。
        Map<String, Object> primary = paths.get(0);
        Map<String, Object> scheduleFirst = null;
        if (sch != null && sch.get("firstAction") instanceof Map<?, ?> fa) {
            scheduleFirst = (Map<String, Object>) fa;
            String fb = Json.str(scheduleFirst, "band", "");
            String fr = Json.str(scheduleFirst, "targetRegionId", "");
            for (Map<String, Object> p : paths) {
                if (Json.str(p, "band", "").equalsIgnoreCase(fb)
                        && Json.str(p, "regionId", "").equalsIgnoreCase(fr)) {
                    primary = p;
                    break;
                }
            }
        }
        final Map<String, Object> primaryFinal = primary;
        Map<String, Object> second = null;
        for (Map<String, Object> p : paths) {
            if (p != primaryFinal) { second = p; break; }
        }

        String band = Json.str(primary, "band", "?");
        String region = Json.str(primary, "regionId", "?");
        String regionName = Json.str(primary, "regionName", region);
        int zone = Json.integer(primary, "cqZone", -1);
        double rho = Json.num(primary, "rho", 0);
        double muf = Json.num(primary, "mufMhz", 0);
        double luf = Json.num(primary, "lufMhz", 0);
        double freq = Json.num(primary, "freqMhz", 0);
        double dist = Json.num(primary, "distanceKm", 0);
        double sfi = Json.num(primary, "sfi", 0);
        int k = Json.integer(primary, "kIndex", 0);
        double eH = Json.num(primary, "elevHomeDeg", 0);
        double eR = Json.num(primary, "elevRemoteDeg", 0);
        double eM = Json.num(primary, "elevMidDeg", 0);
        boolean nearTerm = Boolean.TRUE.equals(primary.get("nearTerminator"));
        boolean cross = Boolean.TRUE.equals(primary.get("crossesTerminator"));

        int m0 = mult == null ? 0 : Json.integer(mult, "initialMultiplier", 0);
        int totalQso = mult == null ? 0 : Json.integer(mult, "totalQso", 0);
        List<String> workedTargetDesc = new ArrayList<>();
        List<String> unworked = new ArrayList<>();
        if (mult != null) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> targets = (List<Map<String, Object>>) mult.get("targetMultipliers");
            if (targets != null) {
                for (Map<String, Object> t : targets) {
                    String desc = Json.str(t, "regionId", "?") + "(z" + Json.str(t, "cqZone", "?") + ")";
                    if (Boolean.TRUE.equals(t.get("worked"))) workedTargetDesc.add(desc);
                    else unworked.add(Json.str(t, "regionId", "?") + "(" + Json.str(t, "nameCn", "")
                            + ",分区" + Json.str(t, "cqZone", "?") + ")");
                }
            }
        }
        boolean primaryZoneUnworked = unworked.stream().anyMatch(u -> u.startsWith(region + "("));

        StringBuilder sb = new StringBuilder();
        sb.append("## 结论：现在切到 **").append(band).append("**（").append(f1(freq))
          .append(" MHz），优先守听/呼叫 **").append(regionName).append("（").append(region)
          .append("，模拟分区 ").append(zone).append("）** 方向。\n\n");

        sb.append("### 传播计算依据（工具实测输出）\n");
        sb.append("- 当前太阳通量 SFI=").append(f0(sfi)).append("、K 指数=").append(k)
          .append("；北京机房到 ").append(regionName).append(" 的大圆距离约 ")
          .append(f0(dist)).append(" km。\n");
        sb.append("- 由 SFI 与路径几何算出该路径 MUF≈").append(f1(muf))
          .append(" MHz、LUF≈").append(f1(luf)).append(" MHz；").append(band)
          .append(" 频率 ").append(f1(freq)).append(" MHz ")
          .append(muf >= freq ? "低于 MUF，频率在可用窗口内" : "已高于 MUF，当前不可用")
          .append("。\n");
        sb.append("- 太阳高度角：本方 ").append(f1(eH)).append("°、对方 ").append(f1(eR))
          .append("°、路径中点 ").append(f1(eM)).append("°；")
          .append(nearTerm ? "路径贴近晨昏线，存在灰线传播增强；" : "")
          .append(cross ? "两端分处昼夜，跨晨昏线路径；" : "")
          .append("综合开放概率 ρ=").append(f2(rho)).append("（").append(levelCn(rho))
          .append("）。\n");
        sb.append("- 工具判定：`").append(Json.str(primary, "verdict", "")).append("`。\n\n");

        sb.append("### 日志与倍数账\n");
        sb.append("- 本地日志共 ").append(totalQso).append(" 条合成通联；计入计分的已取得目标分区 ")
          .append(m0).append(" 个：").append(String.join("、", workedTargetDesc))
          .append("（日志中另有国内同分区 z24 通联，不计为远程倍数），当前乘数 M=").append(m0).append("。\n");
        sb.append("- 尚未取得的新倍数方向：").append(String.join("；", unworked)).append("。\n");
        if (primaryZoneUnworked) {
            double p5 = Math.min(0.85, rho * 0.80);
            sb.append("- **").append(region).append(" 分区 ").append(zone)
              .append(" 正是未取得倍数**：按规划模型，在该波段专注呼叫一个 5 分钟槽的命中概率约 ")
              .append(f2(p5)).append("；一旦拿下，乘数 ").append(m0).append("→").append(m0 + 1)
              .append("，最终总分 = 通联分 × 乘数，当前日志里的 ").append(totalQso)
              .append(" 条通联以及之后的新增通联全部被放大。\n");
            sb.append("- 对比：在已饱和的 JA/SEA 等方向多打 3~5 个通联只多 3~5 分；"
              + "而一个新倍数对整场数百个通联分的放大通常远超这个数——这就是“新倍数比多几个通联更值钱”。\n\n");
        } else {
            sb.append("- 该方向分区已在日志中取得，本波段当前主要价值是高通过率的通联量；"
              + "新倍数机会见未取得方向，应在其传播窗口打开时优先切换。\n\n");
        }

        if (rates != null) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> brs = (List<Map<String, Object>>) rates.get("bandRates");
            if (brs != null) {
                List<Map<String, Object>> top = brs.stream()
                        .sorted((a, b) -> Double.compare(Json.num(b, "qsoPerHour", 0), Json.num(a, "qsoPerHour", 0)))
                        .limit(3).toList();
                sb.append("### 近 6 小时日志速率\n");
                for (Map<String, Object> r : top) {
                    sb.append("- ").append(Json.str(r, "band", "?")).append("：")
                      .append(Json.num(r, "qsoPerHour", 0)).append(" 通联/小时（")
                      .append(Json.integer(r, "qsoCount", 0)).append(" 条）\n");
                }
                sb.append('\n');
            }
        }

        if (second != null) {
            sb.append("**备选方向**：").append(Json.str(second, "band", "?")).append(" → ")
              .append(Json.str(second, "regionName", Json.str(second, "regionId", "?")))
              .append("（ρ=").append(f2(Json.num(second, "rho", 0))).append("，MUF ")
              .append(f1(Json.num(second, "mufMhz", 0))).append(" MHz）。\n\n");
        }

        sb.append("### 规则提醒与后续\n");
        sb.append("- 换波段后至少停留 10 分钟：系统按 5 分钟槽建模，同一波段至少连续 2 槽，校验器会逐段检查。\n");
        sb.append("- 单人类别强制休息：连续值机满 60 分钟后必须休息至少 20 分钟，DP 已把休息块排进时刻表。\n");
        if (sch != null) {
            sb.append("- 规划工具给出的未来 ").append(Json.integer(sch, "horizonHours", 4))
              .append(" 小时全局最优时刻表：约束校验=")
              .append(Boolean.TRUE.equals(sch.get("constraintsValid")) ? "全部通过" : "有违规")
              .append("，预期 Q≈").append(f1(Json.num(sch, "expectedQ", 0)))
              .append("，乘数 ").append(Json.integer(sch, "initialMultiplier", 0))
              .append("→").append(Json.integer(sch, "finalMultiplier", 0))
              .append("，目标总分≈").append(f0(Json.num(sch, "plannedScore", 0))).append("。\n");
            if (scheduleFirst != null) {
                sb.append("- 计划第一槽（").append(Json.str(scheduleFirst, "clockUtc", ""))
                  .append(" UTC）正是上述动作；随后按传播窗口切回 40m 灰线方向连拿其余分区，")
                  .append("完整逐槽安排见 `output/plan.md`（`./run.sh plan` 重新生成）。\n");
            }
        } else {
            sb.append("- 未来 4 小时的最优换波段计划（含各新倍数窗口与休息安排）可用 `./run.sh plan` 生成，"
              + "报告写入 `output/plan.md` / `output/plan.json`。\n");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // 计划问题的回答
    // ------------------------------------------------------------------

    private static String composePlan(List<ToolResult> results) {
        Map<String, Object> sch = findJson(results, "build_schedule");
        if (sch == null) return "计划工具未返回结果。";
        int hours = Json.integer(sch, "horizonHours", 4);
        int slots = Json.integer(sch, "slots", 48);
        int m0 = Json.integer(sch, "initialMultiplier", 0);
        int m1 = Json.integer(sch, "finalMultiplier", 0);
        double q = Json.num(sch, "expectedQ", 0);
        double score = Json.num(sch, "plannedScore", 0);
        long opMin = Json.integer(sch, "opMinutes", 0);
        long restMin = Json.integer(sch, "restMinutes", 0);
        int switches = Json.integer(sch, "switchCount", 0);
        boolean valid = Boolean.TRUE.equals(sch.get("constraintsValid"));

        StringBuilder sb = new StringBuilder();
        sb.append("## 未来 ").append(hours).append(" 小时换波段计划（DP 最优，5 分钟槽，共 ").append(slots).append(" 槽）\n\n");
        sb.append("- 约束校验：").append(valid ? "**全部通过**（10 分钟驻留、60/20 休息规则）" : "存在违规");
        @SuppressWarnings("unchecked")
        List<Object> violations = (List<Object>) sch.getOrDefault("violations", List.of());
        if (!violations.isEmpty()) sb.append("：").append(violations);
        sb.append('\n');
        sb.append("- 预期通联总量 Q≈").append(f1(q)).append("；倍数 M：").append(m0).append("→").append(m1)
          .append("（新取得 ").append(m1 - m0).append(" 个分区）；规划目标总分 Q×M≈**").append(f0(score)).append("**。\n");
        sb.append("- 值机 ").append(opMin).append(" 分钟、休息 ").append(restMin)
          .append(" 分钟、波段切换 ").append(switches).append(" 次。\n\n");
        sb.append("### 时刻表块\n");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> timeline = (List<Map<String, Object>>) sch.get("timeline");
        if (timeline != null) {
            int i = 0;
            while (i < timeline.size()) {
                Map<String, Object> d0 = timeline.get(i);
                String band = Json.str(d0, "band", "?");
                int j = i;
                String target = Json.str(d0, "targetRegionId", "");
                while (j + 1 < timeline.size()
                        && Json.str(timeline.get(j + 1), "band", "").equals(band)) {
                    j++;
                    String t = Json.str(timeline.get(j), "targetRegionId", "");
                    if (!t.isBlank() && (target == null || target.isBlank())) target = t;
                }
                String start = Json.str(d0, "clockUtc", "");
                String end = Json.str(timeline.get(j), "endClockUtc", "");
                if ("REST".equals(band)) {
                    sb.append("- `").append(start).append("–").append(end).append("` 休息\n");
                } else {
                    sb.append("- `").append(start).append("–").append(end).append("` **").append(band)
                      .append("**").append(target != null && !target.isBlank() ? " → " + target : "")
                      .append('\n');
                }
                i = j + 1;
            }
        }
        sb.append("\n完整逐槽明细与蒙特卡洛基线对比见 `output/plan.md`。\n");
        return sb.toString();
    }

    // ------------------------------------------------------------------

    private static Map<String, Object> findJson(List<ToolResult> results, String name) {
        for (ToolResult r : results) {
            if (r.name().equals(name)) {
                try { return Json.parseObject(r.content()); } catch (Exception ignored) {}
            }
        }
        return null;
    }

    private static Map<String, Object> findLogMultipliers(List<ToolResult> results) {
        return findLogView(results, "multipliers");
    }

    private static Map<String, Object> findLogView(List<ToolResult> results, String view) {
        for (ToolResult r : results) {
            if (!"log_query".equals(r.name())) continue;
            try {
                Map<String, Object> m = Json.parseObject(r.content());
                if (view.equals(m.get("view"))) return m;
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static List<Map<String, Object>> findAllJson(List<ToolResult> results, String name) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ToolResult r : results) {
            if (r.name().equals(name)) {
                try { out.add(Json.parseObject(r.content())); } catch (Exception ignored) {}
            }
        }
        return out;
    }

    private static String levelCn(double rho) {
        if (rho >= 0.72) return "开放良好";
        if (rho >= 0.52) return "开放可用";
        if (rho >= 0.32) return "边际不稳定";
        return "基本关闭";
    }

    private static String f0(double v) { return String.format(java.util.Locale.ROOT, "%.0f", v); }
    private static String f1(double v) { return String.format(java.util.Locale.ROOT, "%.1f", v); }
    private static String f2(double v) { return String.format(java.util.Locale.ROOT, "%.2f", v); }

    /** 供大脑排序候选时使用：未取得分区集合。 */
    @SuppressWarnings("unchecked")
    public static Set<Integer> unworkedZones(Map<String, Object> multipliersJson) {
        java.util.Set<Integer> set = new java.util.HashSet<>();
        if (multipliersJson == null) return set;
        Object t = multipliersJson.get("targetMultipliers");
        if (t instanceof List<?> list) {
            for (Object o : list) {
                Map<String, Object> m = (Map<String, Object>) o;
                if (!Boolean.TRUE.equals(m.get("worked"))) set.add(Json.integer(m, "cqZone", -1));
            }
        }
        return set;
    }

    static Map<String, Object> kv(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    static List<Map<String, Object>> listOf(Map<String, Object>... maps) {
        return new ArrayList<>(List.of(maps));
    }

    static String joinCandidates(List<String> c) { return String.join(", ", c); }
}
