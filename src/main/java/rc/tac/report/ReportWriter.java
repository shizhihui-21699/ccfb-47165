package rc.tac.report;

import rc.tac.core.Band;
import rc.tac.core.RadioContext;
import rc.tac.json.Json;
import rc.tac.plan.MonteCarlo;
import rc.tac.plan.Plan;
import rc.tac.plan.PlanValidator;
import rc.tac.plan.SlotDecision;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 把计划与评估结果输出到控制台和 output/ 目录（Markdown / JSON / CSV）。 */
public final class ReportWriter {

    public record EvalRow(String strategy, Plan plan, MonteCarlo.EvalResult mc) {}

    private ReportWriter() {}

    public static void printConsole(RadioContext ctx, Plan dp, List<EvalRow> rows) {
        System.out.println();
        System.out.println("════════════════════════════════════════════════════════════");
        System.out.println("  业余无线电竞赛战术助手 · 未来 " + (dp.slots() * dp.slotMinutes() / 60)
                + " 小时换波段计划（5 分钟槽 × " + dp.slots() + "）");
        System.out.println("  仿真当前 UTC：" + dp.now() + "   机房：" + ctx.home().callsign()
                + " " + ctx.home().name());
        System.out.println("  当前 SFI=" + fmt0(ctx.solar().sfiAt(dp.now()))
                + "  K=" + ctx.solar().kAt(dp.now()) + "   数据：本地合成");
        System.out.println("════════════════════════════════════════════════════════════");

        List<String> violations = PlanValidator.validate(ctx, dp);
        System.out.println("约束校验：" + (violations.isEmpty() ? "✅ 全部通过（≥10 分钟驻留、60/20 休息）"
                : "❌ " + violations));
        System.out.printf(java.util.Locale.ROOT,
                "规划结果：期望通联 Q≈%.1f | 倍数 M=%d→%d（新 %d）| 目标总分 Q×M≈%.0f | 值机 %d 分钟 / 休息 %d 分钟 / 切换 %d 次%n",
                dp.expectedQ(), Integer.bitCount(dp.initialMask()), Integer.bitCount(dp.finalMask()),
                dp.newMultipliers(), dp.plannedScore(), dp.opMinutes(), dp.restMinutes(), dp.switchCount());

        System.out.println("\n时间线（连续同波段合并为块）：");
        int i = 0;
        List<SlotDecision> ds = dp.decisions();
        while (i < ds.size()) {
            SlotDecision d0 = ds.get(i);
            int j = i;
            String target = d0.targetRegionId();
            double q = 0;
            List<String> bags = new ArrayList<>();
            while (j < ds.size() && ds.get(j).bandOrdinal() == d0.bandOrdinal()) {
                SlotDecision cur = ds.get(j);
                q += cur.expectedQ();
                if (target == null || target.isBlank()) target = cur.targetRegionId();
                if (cur.bagBit() != null) {
                    int bit = cur.bagBit();
                    String rid = bit >= 0 && bit < ctx.regions().size() ? ctx.regions().get(bit).id() : ("bit" + bit);
                    bags.add(rid + "(z" + (bit >= 0 && bit < ctx.regions().size() ? ctx.regions().get(bit).cqZone() : "?") + ")");
                }
                j++;
            }
            String start = clock(d0.start());
            String end = clock(ds.get(j - 1).end());
            if (d0.isRest()) {
                System.out.printf("  %s–%s  ☕ 休息%n", start, end);
            } else {
                String bag = bags.isEmpty() ? "" : "  🎯新倍数: " + String.join("、", bags);
                System.out.printf("  %s–%s  %-4s  → %-4s  期望Q≈%.1f%s%n",
                        start, end, d0.bandId(), target == null ? "-" : target, q, bag);
            }
            i = j;
        }

        System.out.println("\n蒙特卡洛随机执行对比（固定种子）：");
        System.out.printf("  %-22s %8s %8s %10s %10s %10s%n",
                "策略", "期望Q", "新倍数", "期望总分", "中位", "P10");
        for (EvalRow r : rows) {
            MonteCarlo.EvalResult e = r.mc();
            System.out.printf("  %-22s %8.1f %8.2f %10.0f %10.0f %10.0f%n",
                    r.strategy(), e.meanQ(), e.meanNewMultipliers(),
                    e.meanScore(), e.medianScore(), e.p10Score());
        }
        System.out.println("\n详细报告：output/plan.md / plan.json / plan.csv");
        System.out.println("════════════════════════════════════════════════════════════");
    }

    public static void writeArtifacts(Path outDir, RadioContext ctx, Plan dp, List<EvalRow> rows)
            throws IOException {
        Files.createDirectories(outDir);
        writeCsv(outDir.resolve("plan.csv"), dp);
        Files.writeString(outDir.resolve("plan.json"), Json.pretty(planJson(ctx, dp, rows)), StandardCharsets.UTF_8);
        Files.writeString(outDir.resolve("plan.md"), markdown(ctx, dp, rows), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------

    private static void writeCsv(Path file, Plan dp) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("t,start_utc,end_utc,band,action,target_region,expected_q,best_rho,bag_bit,p_bag,note\n");
        for (SlotDecision d : dp.decisions()) {
            sb.append(d.t()).append(',')
              .append(d.start()).append(',')
              .append(d.end()).append(',')
              .append(d.bandId()).append(',')
              .append(d.isRest() ? "REST" : "OPERATE").append(',')
              .append(csv(d.targetRegionId())).append(',')
              .append(d.expectedQ()).append(',')
              .append(d.bestRho()).append(',')
              .append(d.bagBit() == null ? "" : d.bagBit()).append(',')
              .append(d.pBag()).append(',')
              .append(csv(d.note())).append('\n');
        }
        Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
    }

    private static String csv(String s) {
        if (s == null) return "";
        if (s.contains(",") || s.contains("\n")) return '"' + s.replace("\"", "\"\"") + '"';
        return s;
    }

    private static Map<String, Object> planJson(RadioContext ctx, Plan dp, List<EvalRow> rows) {
        List<String> violations = PlanValidator.validate(ctx, dp);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("generatedAt", Instant.now().toString());
        root.put("scenario", "业余无线电俱乐部竞赛战术助手（离线仿真）");
        root.put("nowUtc", dp.now().toString());
        root.put("horizonHours", dp.slots() * dp.slotMinutes() / 60);
        root.put("slotMinutes", dp.slotMinutes());
        root.put("station", Map.of("callsign", ctx.home().callsign(), "name", ctx.home().name(),
                "lat", ctx.home().lat(), "lon", ctx.home().lon()));
        root.put("sfi", ctx.solar().sfiAt(dp.now()));
        root.put("kIndex", ctx.solar().kAt(dp.now()));
        root.put("scoring", Map.of("qsoPoints", 1, "scoreFormula", "QSO_points_total * multiplier",
                "multiplier", "number_of_worked_simulated_cq_zones"));
        root.put("rules", Map.of("minDwellMinutes", 10, "maxContinuousOpMinutes", 60,
                "mandatoryRestMinutes", 20, "singleOperator", true));
        root.put("constraintsValid", violations.isEmpty());
        root.put("violations", violations);
        root.put("summary", Map.of(
                "source", dp.source(),
                "expectedQ", dp.expectedQ(),
                "initialMultiplier", Integer.bitCount(dp.initialMask()),
                "finalMultiplier", Integer.bitCount(dp.finalMask()),
                "newMultipliers", dp.newMultipliers(),
                "plannedScore", dp.plannedScore(),
                "opMinutes", dp.opMinutes(),
                "restMinutes", dp.restMinutes(),
                "switchCount", dp.switchCount()));
        root.put("decisions", dp.decisions().stream().map(d -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("t", d.t());
            m.put("startUtc", d.start().toString());
            m.put("endUtc", d.end().toString());
            m.put("clockUtc", clock(d.start()));
            m.put("band", d.bandId());
            m.put("action", d.isRest() ? "REST" : "OPERATE");
            m.put("targetRegionId", d.targetRegionId());
            m.put("expectedQ", d.expectedQ());
            m.put("bestRho", d.bestRho());
            m.put("bagBit", d.bagBit());
            m.put("pBag", d.pBag());
            m.put("note", d.note());
            return m;
        }).toList());
        root.put("monteCarlo", rows.stream().map(r -> {
            MonteCarlo.EvalResult e = r.mc();
            return Map.of("strategy", r.strategy(), "runs", e.runs(),
                    "meanQ", e.meanQ(), "meanNewMultipliers", e.meanNewMultipliers(),
                    "meanScore", e.meanScore(), "medianScore", e.medianScore(),
                    "p10Score", e.p10Score(), "p90Score", e.p90Score());
        }).toList());
        return root;
    }

    private static String markdown(RadioContext ctx, Plan dp, List<EvalRow> rows) {
        List<String> violations = PlanValidator.validate(ctx, dp);
        StringBuilder md = new StringBuilder();
        md.append("# 未来 ").append(dp.slots() * dp.slotMinutes() / 60).append(" 小时竞赛换波段计划\n\n");
        md.append("> 本报告由 Java 竞赛战术助手离线生成；日志与太阳数据均为程序编造的仿真数据，")
          .append("传播模型为简化教学模型。生成时间：").append(Instant.now()).append("（UTC）。\n\n");

        md.append("## 1. 场景与参数\n\n");
        md.append("| 项 | 值 |\n|---|---|\n");
        md.append("| 仿真当前时刻 | ").append(dp.now()).append(" UTC（北京 ").append(clockBeijing(dp.now()))
          .append("） |\n");
        md.append("| 机房 | ").append(ctx.home().callsign()).append(" ").append(ctx.home().name())
          .append("（").append(ctx.home().lat()).append(", ").append(ctx.home().lon()).append("） |\n");
        md.append("| 太阳通量 SFI | ").append(fmt1(ctx.solar().sfiAt(dp.now()))).append(" |\n");
        md.append("| K 指数 | ").append(ctx.solar().kAt(dp.now())).append(" |\n");
        md.append("| 时间粒度 | ").append(dp.slotMinutes()).append(" 分钟/槽，共 ").append(dp.slots()).append(" 槽 |\n");
        md.append("| 计分 | 每条通联 1 分；总分 = 通联分 × 乘数（已取得模拟分区数） |\n");
        md.append("| 规则 | 换波段后至少停留 10 分钟；单人连续值机 ≤60 分钟，之后强制休息 ≥20 分钟 |\n\n");

        md.append("初始倍数掩码 `").append(dp.initialMask()).append("`（M=")
          .append(Integer.bitCount(dp.initialMask())).append("），已取得分区：");
        List<String> worked = new ArrayList<>();
        for (int i = 0; i < ctx.regions().size(); i++) {
            if ((dp.initialMask() & (1 << i)) != 0) {
                worked.add(ctx.regions().get(i).id() + "(z" + ctx.regions().get(i).cqZone() + ")");
            }
        }
        md.append(String.join("、", worked)).append("；未取得：");
        List<String> unworked = new ArrayList<>();
        for (int i = 0; i < ctx.regions().size(); i++) {
            if ((dp.initialMask() & (1 << i)) == 0) {
                unworked.add(ctx.regions().get(i).id() + "(z" + ctx.regions().get(i).cqZone() + ")");
            }
        }
        md.append(String.join("、", unworked)).append("。\n\n");

        md.append("## 2. 约束校验与优化结果\n\n");
        md.append("- 硬约束校验：").append(violations.isEmpty() ? "**全部通过** ✅" : "**存在违规** ❌ " + violations).append('\n');
        md.append("- 优化方法：5 分钟槽前向动态规划，状态 =（波段, 驻留槽数, 连续值机槽数, 连续休息槽数, 倍数掩码），")
          .append("末端最大化 `期望Q × popcount(掩码)`，按累计 Q 最优剪枝并回溯时刻表。\n");
        md.append("- 规划结果：期望通联 Q≈**").append(dp.expectedQ()).append("**；乘数 M=")
          .append(Integer.bitCount(dp.initialMask())).append("→**").append(Integer.bitCount(dp.finalMask()))
          .append("**（新取得 ").append(dp.newMultipliers()).append(" 个分区）；规划目标总分≈**")
          .append(fmt0(dp.plannedScore())).append("**。\n");
        md.append("- 时间分配：值机 ").append(dp.opMinutes()).append(" 分钟，休息 ").append(dp.restMinutes())
          .append(" 分钟，波段切换 ").append(dp.switchCount()).append(" 次。\n\n");

        md.append("## 3. 时刻表（合并连续同波段块）\n\n");
        md.append("| UTC 时段 | 波段 | 主攻方向 | 期望Q | 备注 |\n|---|---|---|---|---|\n");
        List<SlotDecision> ds = dp.decisions();
        int i = 0;
        while (i < ds.size()) {
            SlotDecision d0 = ds.get(i);
            int j = i;
            double q = 0;
            List<String> bags = new ArrayList<>();
            while (j < ds.size() && ds.get(j).bandOrdinal() == d0.bandOrdinal()) {
                SlotDecision cur = ds.get(j);
                q += cur.expectedQ();
                if (cur.bagBit() != null) {
                    int bit = cur.bagBit();
                    String rid = bit >= 0 && bit < ctx.regions().size()
                            ? ctx.regions().get(bit).id() + "(z" + ctx.regions().get(bit).cqZone() + ")"
                            : "bit" + bit;
                    bags.add(rid);
                }
                j++;
            }
            SlotDecision last = ds.get(j - 1);
            String range = clock(d0.start()) + "–" + clock(last.end());
            if (d0.isRest()) {
                md.append("| ").append(range).append(" | ☕ 休息 | — | 0 | 单人强制休息 |\n");
            } else {
                String note = bags.isEmpty() ? d0.note() : "🎯 判定拿下新分区：" + String.join("、", bags);
                md.append("| ").append(range).append(" | **").append(d0.bandId()).append("** | ")
                  .append(d0.targetRegionId() == null ? "—" : d0.targetRegionId())
                  .append(" | ").append(fmt1(q)).append(" | ").append(note).append(" |\n");
            }
            i = j;
        }
        md.append('\n');

        md.append("## 4. 逐槽明细（5 分钟）\n\n");
        md.append("| t | UTC 起 | 波段 | 目标 | 期望Q | 最佳ρ | 命中新倍数概率 |\n|--:|---|---|---|--:|--:|--:|\n");
        for (SlotDecision d : ds) {
            md.append("| ").append(d.t()).append(" | ").append(clock(d.start())).append(" | ")
              .append(d.bandId()).append(" | ")
              .append(d.targetRegionId() == null ? "—" : d.targetRegionId()).append(" | ")
              .append(fmt2(d.expectedQ())).append(" | ").append(fmt2(d.bestRho())).append(" | ")
              .append(d.isRest() ? "—" : fmt2(d.pBag())).append(" |\n");
        }
        md.append('\n');

        md.append("## 5. 蒙特卡洛随机执行对比（每策略固定种子 ");
        if (!rows.isEmpty()) md.append(rows.get(0).mc().runs());
        md.append(" 次）\n\n");
        md.append("每槽通联数按 Poisson(期望Q) 抽样，新倍数按 pBag  Bernoulli 命中；得分=通联总数×最终乘数。\n\n");
        md.append("| 策略 | 期望Q | 期望新倍数 | 期望总分 | 中位数 | P10 | P90 |\n|---|--:|--:|--:|--:|--:|--:|\n");
        for (EvalRow r : rows) {
            MonteCarlo.EvalResult e = r.mc();
            md.append("| ").append(r.strategy()).append(" | ").append(fmt1(e.meanQ()))
              .append(" | ").append(fmt2(e.meanNewMultipliers()))
              .append(" | **").append(fmt0(e.meanScore())).append("** | ").append(fmt0(e.medianScore()))
              .append(" | ").append(fmt0(e.p10Score())).append(" | ").append(fmt0(e.p90Score())).append(" |\n");
        }
        md.append('\n');

        md.append("## 6. 战术解读\n\n");
        md.append("规划器在传播窗口与倍数价值之间做联合优化：高 SFI 下 MUF 决定高波段能否通远区，")
          .append("大圆距离决定斜投射因子，晨昏线附近的灰线效应增强低波段跨路径传播；")
          .append("新分区一旦在计划窗口内取得，乘数跳升作用于全部通联分，因此 DP 会把部分槽位")
          .append("从高速率但分区已完成的 40m/JA 方向，调拨到正在开窗的未取得分区方向，")
          .append("并用强制休息块把疲劳约束嵌入时刻表。\n\n");
        md.append("复现：`./test.sh` 运行自检；`./run.sh demo` 重新生成问答与本报告；")
          .append("`./run.sh ask \"现在该去哪个波段？\"` 查看模型工具调用过程；")
          .append("`./run.sh serve-model --port 8787` 单独启动仿真模型服务。\n");
        return md.toString();
    }

    private static String clock(Instant t) {
        ZonedDateTime z = ZonedDateTime.ofInstant(t, ZoneOffset.UTC);
        return String.format("%02d:%02d", z.getHour(), z.getMinute());
    }

    private static String clockBeijing(Instant t) {
        ZonedDateTime z = ZonedDateTime.ofInstant(t, ZoneOffset.ofHours(8));
        return String.format("%02d:%02d", z.getHour(), z.getMinute());
    }

    private static String fmt0(double v) { return String.format(java.util.Locale.ROOT, "%.0f", v); }
    private static String fmt1(double v) { return String.format(java.util.Locale.ROOT, "%.1f", v); }
    private static String fmt2(double v) { return String.format(java.util.Locale.ROOT, "%.2f", v); }

    /** 供 Main 在控制台简单列出波段名（避免未使用导入警告）。 */
    public static String bandNames() {
        return String.join("/", java.util.Arrays.stream(Band.values()).map(Band::id).toList());
    }
}
