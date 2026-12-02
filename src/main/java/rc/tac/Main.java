package rc.tac;

import rc.tac.agent.Agent;
import rc.tac.agent.RadioTools;
import rc.tac.agent.SimModelServer;
import rc.tac.agent.ToolRegistry;
import rc.tac.core.Band;
import rc.tac.core.RadioContext;
import rc.tac.core.SimData;
import rc.tac.core.SolarForecast;
import rc.tac.core.DataGenerator;
import rc.tac.plan.MonteCarlo;
import rc.tac.plan.Plan;
import rc.tac.plan.PlanValidator;
import rc.tac.plan.Planner;
import rc.tac.prop.PathAssessment;
import rc.tac.prop.PropagationEngine;
import rc.tac.report.ReportWriter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 业余无线电俱乐部竞赛战术助手 —— 命令行入口。
 *
 * <pre>
 *   ./run.sh demo                         完整演示：模型工具问答 + 4h 计划 + MC 对比 + 报告
 *   ./run.sh ask ["问题"]                  启动本机仿真模型服务并跑工具调用 Agent
 *   ./run.sh plan [--hours 4] [--mc 12000] 只生成换波段计划与报告
 *   ./run.sh prop                          打印传播评估矩阵（诊断/调参）
 *   ./run.sh serve-model [--port 8787]     独立运行仿真模型 HTTP 服务
 *   ./run.sh gen-data                      重新编造并写出 data/ 下的 CSV 数据
 * </pre>
 */
public final class Main {

    private static final String DEFAULT_QUESTION =
            "现在我该去哪个波段？请调用传播计算和日志查询工具，结合各方向能否通联、"
                    + "太阳通量 MUF、大圆距离、晨昏线情况和未取得的倍数分区给出明确建议。";

    public static void main(String[] args) throws Exception {
        Options opt = Options.parse(args);
        String cmd = opt.positional.isEmpty() ? "demo" : opt.positional.get(0);
        String dataDir = opt.opts.getOrDefault("data", "data");
        Instant now = Instant.parse(opt.opts.getOrDefault("now", SolarForecast.DEFAULT_NOW.toString()));

        switch (cmd) {
            case "gen-data" -> {
                Path dir = Path.of(dataDir);
                DataGenerator.generateAll(dir, now);
                System.out.println("已生成合成数据到 " + dir.toAbsolutePath()
                        + "：regions.csv / solar.csv / qso_log.csv");
            }
            case "serve-model" -> {
                int port = Integer.parseInt(opt.opts.getOrDefault("port", "8787"));
                try (SimModelServer server = SimModelServer.start(port)) {
                    System.out.println("仿真模型服务已启动（离线、OpenAI 兼容）：" + server.baseUrl());
                    System.out.println("健康检查: curl -s " + server.baseUrl() + "/healthz");
                    System.out.println("按 Ctrl+C 停止。");
                    Runtime.getRuntime().addShutdownHook(new Thread(server::close));
                    server.await();
                }
            }
            case "prop" -> runProp(dataDir, now, opt);
            case "ask" -> runAsk(dataDir, now, opt, questionFrom(opt), true);
            case "plan" -> runPlan(dataDir, now, opt);
            case "demo" -> {
                runAsk(dataDir, now, opt, DEFAULT_QUESTION, true);
                System.out.println("\n");
                runPlan(dataDir, now, opt);
            }
            case "help", "-h", "--help" -> usage();
            default -> {
                System.err.println("未知命令: " + cmd);
                usage();
                System.exit(2);
            }
        }
    }

    // ------------------------------------------------------------------

    private static RadioContext loadContext(String dataDir, Instant now) throws Exception {
        SimData data = SimData.load(Path.of(dataDir), now);
        PropagationEngine engine = new PropagationEngine(data.solar);
        return new RadioContext(data.home, data.regions, data.solar, data.log, engine, now);
    }

    private static String questionFrom(Options opt) {
        if (opt.positional.size() <= 1) return DEFAULT_QUESTION;
        return String.join(" ", opt.positional.subList(1, opt.positional.size()));
    }

    private static void runAsk(String dataDir, Instant now, Options opt, String question, boolean writeAdvice)
            throws Exception {
        RadioContext ctx = loadContext(dataDir, now);
        ToolRegistry registry = RadioTools.registry(ctx);

        String modelUrl = opt.opts.get("model-url");
        if (modelUrl == null) modelUrl = System.getenv().getOrDefault("TAC_MODEL_URL",
                System.getenv().get("MODEL_URL"));

        SimModelServer embedded = null;
        Agent agent;
        if (modelUrl != null && !modelUrl.isBlank()) {
            System.out.println("使用外部模型服务: " + modelUrl);
            agent = new Agent(modelUrl, registry, now);
        } else {
            embedded = SimModelServer.startEphemeral();
            System.out.println("已启动本机仿真模型服务（loopback）: " + embedded.baseUrl()
                    + "  模型=" + SimModelServer.MODEL_NAME);
            agent = new Agent(embedded.baseUrl(), registry, now);
        }

        try {
            System.out.println("值机员提问: " + question);
            System.out.println("------------------------------------------------------------");
            Agent.Result result = agent.ask(question, line -> System.out.println(line));
            System.out.println("------------------------------------------------------------");
            System.out.println(result.answer());

            if (writeAdvice || opt.opts.containsKey("save-advice")) {
                Path out = Path.of(opt.opts.getOrDefault("out", "output"));
                Files.createDirectories(out);
                Path f = out.resolve("current_advice.md");
                Files.writeString(f, "# 战术助手当前建议\n\n> 问题：" + question + "\n\n" + result.answer(),
                        java.nio.charset.StandardCharsets.UTF_8);
                System.out.println("\n建议已保存: " + f.toAbsolutePath());
            }
        } finally {
            if (embedded != null) embedded.close();
        }
    }

    private static void runPlan(String dataDir, Instant now, Options opt) throws Exception {
        RadioContext ctx = loadContext(dataDir, now);
        int hours = Integer.parseInt(opt.opts.getOrDefault("hours", "4"));
        int slots = hours * 12;
        int mcRuns = Integer.parseInt(opt.opts.getOrDefault("mc", "12000"));
        long seed = Long.parseLong(opt.opts.getOrDefault("seed", "47165"));
        Path outDir = Path.of(opt.opts.getOrDefault("out", "output"));

        Plan dp = Planner.optimize(ctx, slots);
        List<String> violations = PlanValidator.validate(ctx, dp);
        if (!violations.isEmpty()) {
            System.err.println("⚠ DP 计划未通过约束校验: " + violations);
        }
        Plan greedy = Planner.greedyQ(ctx, slots);
        Plan fixed20 = Planner.fixedBand(ctx, slots, Band.B20);
        Plan fixed40 = Planner.fixedBand(ctx, slots, Band.B40);

        List<ReportWriter.EvalRow> rows = new ArrayList<>();
        rows.add(new ReportWriter.EvalRow("DP 倍数感知(本方案)", dp,
                MonteCarlo.evaluate(ctx, dp, mcRuns, seed)));
        rows.add(new ReportWriter.EvalRow("贪心·即时期望Q", greedy,
                MonteCarlo.evaluate(ctx, greedy, mcRuns, seed + 1)));
        rows.add(new ReportWriter.EvalRow("固定 20m", fixed20,
                MonteCarlo.evaluate(ctx, fixed20, mcRuns, seed + 2)));
        rows.add(new ReportWriter.EvalRow("固定 40m", fixed40,
                MonteCarlo.evaluate(ctx, fixed40, mcRuns, seed + 3)));

        ReportWriter.printConsole(ctx, dp, rows);
        ReportWriter.writeArtifacts(outDir, ctx, dp, rows);
        System.out.println("报告已写出: " + outDir.toAbsolutePath()
                + "（plan.md / plan.json / plan.csv）");
    }

    private static void runProp(String dataDir, Instant now, Options opt) throws Exception {
        RadioContext ctx = loadContext(dataDir, now);
        int hours = Integer.parseInt(opt.opts.getOrDefault("hours", "4"));
        System.out.println("传播矩阵诊断（时刻为槽中点；每波段列出 rho 最高的地区）");
        System.out.println("now=" + now + " SFI=" + ctx.solar().sfiAt(now) + " K=" + ctx.solar().kAt(now));
        for (int t = 0; t <= hours * 12; t += 6) {
            Instant mid = now.plusSeconds((long) (t + 0.5) * 300);
            System.out.printf(java.util.Locale.ROOT, "── t=%2d  %s UTC  SFI=%.1f K=%d%n",
                    t, mid, ctx.solar().sfiAt(mid), ctx.solar().kAt(mid));
            for (Band b : Band.values()) {
                List<PathAssessment> ps = ctx.engine().assessBand(ctx.home(), ctx.regions(), b, mid);
                PathAssessment best = ps.get(0);
                System.out.printf(java.util.Locale.ROOT,
                        "   %-4s f=%5.2f  best=%-4s z%-2d d=%6.0fkm MUF=%5.1f LUF=%4.1f "
                                + "elev=%5.1f/%5.1f/%5.1f regime=%-6s rho=%.2f %s%n",
                        b.id(), b.freqMhz(), best.regionId(), best.cqZone(), best.distanceKm(),
                        best.mufMhz(), best.lufMhz(), best.elevHomeDeg(), best.elevRemoteDeg(),
                        best.elevMidDeg(),
                        rc.tac.prop.PropagationEngine.regimeCn(
                                rc.tac.prop.PropagationEngine.lightRegime(
                                        best.elevHomeDeg(), best.elevRemoteDeg(), best.elevMidDeg())),
                        best.rho(), best.verdict());
            }
        }
    }

    private static void usage() {
        System.out.println("""
                用法: ./run.sh <命令> [选项]

                命令:
                  demo                 完整演示（默认）：模型工具问答 + 4h 计划 + MC 对比 + 报告
                  ask ["问题"]          运行 Agent 问答（内嵌本机仿真模型服务，或用 --model-url）
                  plan                 生成换波段计划与 output/ 报告
                  prop                 打印传播评估矩阵（诊断）
                  serve-model          单独启动仿真模型 HTTP 服务（默认端口 8787）
                  gen-data             重新生成 data/*.csv 合成数据
                  test (用 ./test.sh)  运行自检

                通用选项:
                  --now <ISO-UTC>     仿真当前时刻（默认 2026-12-05T12:00:00Z）
                  --data <目录>        数据目录（默认 data）
                  --hours <n>          规划小时数（默认 4）
                  --mc <n>             蒙特卡洛次数（默认 12000）
                  --out <目录>         报告输出目录（默认 output）
                  --port <n>           serve-model 端口（默认 8787）
                  --model-url <url>    外部 OpenAI 兼容模型服务（也可用环境变量 MODEL_URL）
                """);
    }

    /** 极简命令行解析：位置参数 + --key value / --key=value。 */
    record Options(List<String> positional, Map<String, String> opts) {
        static Options parse(String[] args) {
            List<String> pos = new ArrayList<>();
            Map<String, String> opts = new HashMap<>();
            for (int i = 0; i < args.length; i++) {
                String a = args[i];
                if (a.startsWith("--")) {
                    String key = a.substring(2);
                    String val;
                    int eq = key.indexOf('=');
                    if (eq >= 0) {
                        val = key.substring(eq + 1);
                        key = key.substring(0, eq);
                    } else if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                        val = args[++i];
                    } else {
                        val = "true";
                    }
                    opts.put(key, val);
                } else if (a.startsWith("-") && a.length() > 1) {
                    opts.put(a.substring(1), "true");
                } else {
                    pos.add(a);
                }
            }
            return new Options(pos, opts);
        }
    }
}
