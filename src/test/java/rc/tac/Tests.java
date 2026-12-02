package rc.tac;

import rc.tac.agent.Agent;
import rc.tac.agent.RadioTools;
import rc.tac.agent.SimModelServer;
import rc.tac.agent.ToolRegistry;
import rc.tac.core.Band;
import rc.tac.core.DataGenerator;
import rc.tac.core.RadioContext;
import rc.tac.core.SimData;
import rc.tac.core.SolarData;
import rc.tac.core.SolarForecast;
import rc.tac.json.Json;
import rc.tac.plan.MonteCarlo;
import rc.tac.plan.Plan;
import rc.tac.plan.PlanValidator;
import rc.tac.plan.Planner;
import rc.tac.plan.Rules;
import rc.tac.prop.Geo;
import rc.tac.prop.PropagationEngine;
import rc.tac.prop.SolarGeometry;
import rc.tac.report.ReportWriter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 零依赖自检：./test.sh 或 java -cp out rc.tac.Tests。 */
public final class Tests {

    static int passed = 0;
    static int failed = 0;

    public static void main(String[] args) throws Exception {
        Path dataDir = Path.of(System.getenv().getOrDefault("TAC_DATA", "data"));
        DataGenerator.ensure(dataDir, SolarForecast.DEFAULT_NOW);
        SimData data = SimData.load(dataDir, SolarForecast.DEFAULT_NOW);
        PropagationEngine engine = new PropagationEngine(data.solar);
        RadioContext ctx = new RadioContext(data.home, data.regions, data.solar, data.log,
                engine, SolarForecast.DEFAULT_NOW);

        testGeo();
        testSolarGeometry();
        testPropagationPhysics(engine, ctx);
        testSyntheticData(ctx);
        testRulesStateMachine();
        Plan dp = testPlannerAndConstraints(ctx);
        testMonteCarlo(ctx, dp);
        testJson();
        testReportArtifacts(ctx, dp);
        testAgentLoop(ctx);

        System.out.println();
        System.out.println("══════════════════════════════════════");
        System.out.printf("自检结果：%d 通过，%d 失败%n", passed, failed);
        if (failed > 0) System.exit(1);
        System.out.println("全部自检通过 ✅");
    }

    static void check(boolean cond, String msg) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.out.println("  ❌ FAIL: " + msg);
        }
    }

    static void section(String name) {
        System.out.println("── " + name + " ──");
    }

    // ------------------------------------------------------------------

    static void testGeo() {
        section("大圆距离");
        double bjSh = Geo.distanceKm(39.9042, 116.4074, 31.2304, 121.4737);
        check(Math.abs(bjSh - 1068) < 40, "北京-上海 ~1068km，实际 " + bjSh);
        double bjTk = Geo.distanceKm(39.9042, 116.4074, 35.6762, 139.6503);
        check(Math.abs(bjTk - 2100) < 120, "北京-东京 ~2100km，实际 " + bjTk);
        double bjNy = Geo.distanceKm(39.9042, 116.4074, 40.7128, -74.0060);
        check(bjNy > 10500 && bjNy < 11500, "北京-纽约 ~11000km，实际 " + bjNy);
        double[] mid = Geo.greatCircleMidpoint(39.9, 116.4, 50.1, 8.7);
        check(mid[0] > 50 && mid[0] < 62 && mid[1] > 55 && mid[1] < 80,
                "北京-法兰克福大圆中点应在乌拉尔附近，实际 lat=" + mid[0] + " lon=" + mid[1]);
    }

    static void testSolarGeometry() {
        section("太阳位置/晨昏线");
        Instant t0 = SolarForecast.DEFAULT_NOW; // 09:00 UTC = 北京 17:00，接近日落
        double eHome = SolarGeometry.elevationDeg(39.9042, 116.4074, t0);
        check(Math.abs(eHome) < 8, "锚点时刻北京应贴近晨昏线，太阳高度 " + eHome);
        double eFrankfurt = SolarGeometry.elevationDeg(50.1109, 8.6821, t0.plus(Duration.ofMinutes(30)));
        check(eFrankfurt > 8, "09:30 UTC 法兰克福应为白天，高度 " + eFrankfurt);
        double eLa = SolarGeometry.elevationDeg(34.0522, -118.2437, t0);
        check(eLa < -40, "09:00 UTC 洛杉矶应为深夜，高度 " + eLa);
        check(SolarGeometry.terminatorFactor(0) > 0.99, "晨昏线邻近度在高度 0 时≈1");
        check(SolarGeometry.terminatorFactor(-30) < 0.05, "远离晨昏线时邻近度≈0");
    }

    static void testPropagationPhysics(PropagationEngine base, RadioContext ctx) {
        section("传播模型物理性质");
        Instant t0 = SolarForecast.DEFAULT_NOW;
        var sa = ctx.regions().stream().filter(r -> r.id().equals("SA")).findFirst().orElseThrow();

        // MUF 随 SFI 单调上升（同一时刻/路径，替换太阳表）
        SolarData low = new SolarData(List.of(new SolarData.Point(t0, 80, 2)));
        SolarData high = new SolarData(List.of(new SolarData.Point(t0, 160, 2)));
        double mufLow = new PropagationEngine(low).assess(ctx.home(), sa, Band.B20, t0).mufMhz();
        double mufHigh = new PropagationEngine(high).assess(ctx.home(), sa, Band.B20, t0).mufMhz();
        check(mufHigh > mufLow + 3, "SFI 升高 MUF 应显著上升: " + mufLow + " -> " + mufHigh);

        // 长度适配因子
        check(PropagationEngine.lengthSuitability(Band.B20, 17599) == 1.0, "20m 对 17.6kkm 长度适配=1");
        check(PropagationEngine.lengthSuitability(Band.B40, 17599) < 0.05, "40m 对 17.6kkm 超长路径适配≈0");
        check(PropagationEngine.lengthSuitability(Band.B80, 10062) < 0.4, "80m 对 10kkm 适配低");
        check(PropagationEngine.lengthSuitability(Band.B40, 2089) == 1.0, "40m 对 2kkm 短路径适配=1");

        // 锚点时刻的关键窗口判定（与计划故事一致）
        var sa20 = base.assess(ctx.home(), sa, Band.B20, t0);
        check(sa20.rho() >= 0.70, "开场 20m->SA 应开放良好 rho=" + sa20.rho());
        var sa10 = base.assess(ctx.home(), sa, Band.B10, t0);
        check(sa10.rho() == 0.0 && sa10.mufMhz() < Band.B10.freqMhz(), "10m->SA 应被 MUF 关闭 rho=" + sa10.rho());
        var naw = ctx.regions().stream().filter(r -> r.id().equals("NAW")).findFirst().orElseThrow();
        var naw40 = base.assess(ctx.home(), naw, Band.B40, t0);
        check(naw40.rho() >= 0.85, "开场 40m 灰线->NAW 应高可靠 rho=" + naw40.rho());
        var ja = ctx.regions().stream().filter(r -> r.id().equals("JA")).findFirst().orElseThrow();
        var ja40 = base.assess(ctx.home(), ja, Band.B40, t0);
        check(ja40.rho() >= 0.7, "40m->JA 夜间短路径应开放 rho=" + ja40.rho());
        // 输出字段完整
        check(sa20.distanceKm() > 17000 && sa20.mufMhz() > 20 && sa20.reason().contains("km"),
                "路径评估应含距离/MUF/中文理由");
    }

    static void testSyntheticData(RadioContext ctx) {
        section("合成日志与太阳数据");
        check(ctx.log().size() == 149, "日志应有 149 条通联，实际 " + ctx.log().size());
        int mask = ctx.initialMask();
        check(mask == 104, "初始掩码应为 EU/JA/SEA 三位 = 104，实际 " + mask
                + " (popcount=" + Integer.bitCount(mask) + ")");
        var zones = ctx.log().workedZones();
        check(zones.contains(14) && zones.contains(25) && zones.contains(26) && zones.contains(24),
                "日志应含 z14/z25/z26 目标分区与 z24 国内分区");
        for (int z : new int[]{3, 5, 11, 15, 28}) {
            check(!zones.contains(z), "未取得分区 z" + z + " 不应出现在日志中");
        }
        check(ctx.log().last().band() == Band.B40, "最后一条通联应在 40m（锚定当前波段）");
        check(ctx.solar().sfiAt(SolarForecast.DEFAULT_NOW) > 120, "锚点 SFI 应在太阳活动高年区间");
        check(ctx.regions().size() == 8, "应有 8 个目标地区/掩码位");
    }

    static void testRulesStateMachine() {
        section("规则状态机（10 分钟驻留 / 60-20 休息）");
        // 初始状态：当前 40m 已停留足够久、已值机 15 分钟
        Rules.State init = Rules.initialState(Band.B40.ordinal(), 104);
        check(init.run() == Rules.DWELL_SLOTS && init.streak() == 3 && init.mask() == 104, "初始状态");
        check(Rules.legalActions(init, 0, 48).size() >= 7, "初始状态应有休息+6 波段可选");

        // 刚切入 20m 仅 1 槽：不能再切、不能休息，只能继续守 20m
        Rules.State justSwitched = new Rules.State(Band.B20.ordinal(), 1, 4, 0, 104);
        var acts = Rules.legalActions(justSwitched, 5, 48);
        check(!acts.contains(Rules.Act.REST), "驻留未满 10 分钟不允许转休息");
        check(!acts.contains(Rules.Act.onBand(Band.B40.ordinal())), "驻留未满 10 分钟不允许再换波段");
        check(acts.contains(Rules.Act.onBand(Band.B20.ordinal())), "驻留期内允许继续当前波段");

        // 休息未满 20 分钟不能上机
        Rules.State resting3 = new Rules.State(Rules.REST_BAND, 0, 0, 3, 104);
        check(!Rules.legalActions(resting3, 10, 48).contains(Rules.Act.onBand(Band.B20.ordinal())),
                "休息 15 分钟时不能恢复值机");
        Rules.State rested4 = new Rules.State(Rules.REST_BAND, 0, 0, 4, 104);
        check(Rules.legalActions(rested4, 10, 48).contains(Rules.Act.onBand(Band.B20.ordinal())),
                "休息满 20 分钟可恢复");

        // 连续值机满 60 分钟：只能休息
        Rules.State exhausted = new Rules.State(Band.B40.ordinal(), 2, Rules.MAX_OP_STREAK, 0, 104);
        var exActs = Rules.legalActions(exhausted, 20, 48);
        check(exActs.contains(Rules.Act.REST) && exActs.stream().allMatch(Rules.Act::isRest),
                "连续 60 分钟后本槽只能休息");

        // 最后一个槽不允许新切入波段
        Rules.State normal = new Rules.State(Band.B40.ordinal(), 2, 5, 0, 104);
        check(!Rules.legalActions(normal, 47, 48).contains(Rules.Act.onBand(Band.B20.ordinal())),
                "最后一槽不允许切换到新波段（无法完成 10 分钟驻留）");
        check(Rules.legalActions(normal, 47, 48).contains(Rules.Act.onBand(Band.B40.ordinal())),
                "最后一槽允许继续当前波段");

        // streak=11 时切换会撞上 60 分钟强制休息，禁止该切换
        Rules.State nearLimit = new Rules.State(Band.B40.ordinal(), 2, 11, 0, 104);
        check(!Rules.legalActions(nearLimit, 10, 48).contains(Rules.Act.onBand(Band.B20.ordinal())),
                "临近 60 分钟上限的切换应被禁止");
        check(Rules.legalActions(nearLimit, 10, 48).contains(Rules.Act.onBand(Band.B40.ordinal())),
                "临近上限时可继续当前波段");

        // 状态转移：休息 4 槽后重置
        Rules.State s = Rules.nextState(rested4, Rules.Act.onBand(Band.B20.ordinal()), 104);
        check(s.band() == Band.B20.ordinal() && s.run() == 1 && s.streak() == 1 && s.restRun() == 0,
                "休息后上机状态正确重置");
    }

    static Plan testPlannerAndConstraints(RadioContext ctx) {
        section("DP 计划与硬约束");
        Plan dp = Planner.optimize(ctx, 48);
        List<String> violations = PlanValidator.validate(ctx, dp);
        check(violations.isEmpty(), "DP 计划必须通过校验: " + violations);
        check(dp.decisions().size() == 48, "计划 48 槽");
        check(dp.newMultipliers() == 5 && Integer.bitCount(dp.finalMask()) == 8,
                "DP 应拿下全部 5 个新倍数，最终 M=8，实际 new=" + dp.newMultipliers());
        check(dp.switchCount() >= 1, "计划应包含真实换波段，switchCount=" + dp.switchCount());
        check(dp.opMinutes() >= 175, "值机时间应接近上限 180 分钟，实际 " + dp.opMinutes());
        check(dp.restMinutes() >= 60, "休息时间应至少 60 分钟（3 个强制/安排休息块），实际 " + dp.restMinutes());
        check(dp.plannedScore() > 500, "规划目标总分应在数百量级，实际 " + dp.plannedScore());

        // 故事一致性：第一动作是开场 20m 抢 SA 窗口
        var first = dp.first();
        check(first.bandOrdinal() == Band.B20.ordinal() && "SA".equals(first.targetRegionId()),
                "第一槽应为 20m->SA（稀有倍数窗口优先），实际 " + first.bandId() + "->" + first.targetRegionId());

        // 每个波段连续段 >= 2 槽（首段继承计划前驻留除外，校验器已覆盖）
        for (int t = 0; t < 48; t++) {
            check(dp.decisions().get(t).start().equals(
                            SolarForecast.DEFAULT_NOW.plus(Duration.ofMinutes(5L * t))),
                    "槽 " + t + " 时间对齐");
        }

        // 基线也必须合法
        Plan greedy = Planner.greedyQ(ctx, 48);
        check(PlanValidator.isValid(ctx, greedy), "贪心基线也应满足硬约束: " + PlanValidator.validate(ctx, greedy));
        Plan fixed20 = Planner.fixedBand(ctx, 48, Band.B20);
        check(PlanValidator.isValid(ctx, fixed20), "固定 20m 基线应满足硬约束");
        return dp;
    }

    static void testMonteCarlo(RadioContext ctx, Plan dp) {
        section("蒙特卡洛评估与基线对比（固定种子）");
        var dpMc = MonteCarlo.evaluate(ctx, dp, 4000, 47165L);
        var greedyMc = MonteCarlo.evaluate(ctx, Planner.greedyQ(ctx, 48), 4000, 47166L);
        var fixed40Mc = MonteCarlo.evaluate(ctx, Planner.fixedBand(ctx, 48, Band.B40), 4000, 47168L);
        System.out.println("  DP      : " + dpMc.summaryLine());
        System.out.println("  贪心Q   : " + greedyMc.summaryLine());
        System.out.println("  固定40m : " + fixed40Mc.summaryLine());
        check(dpMc.meanScore() > greedyMc.meanScore() * 1.05,
                "DP 期望总分应比即时贪心高 5% 以上: " + dpMc.meanScore() + " vs " + greedyMc.meanScore());
        check(dpMc.meanScore() > fixed40Mc.meanScore() * 1.05,
                "DP 期望总分应比固定 40m 高 5% 以上: " + dpMc.meanScore() + " vs " + fixed40Mc.meanScore());
        check(dpMc.meanNewMultipliers() >= 4.5, "DP 随机执行平均新倍数应接近 5，实际 " + dpMc.meanNewMultipliers());
    }

    static void testJson() {
        section("JSON 工具");
        Map<String, Object> m = Map.of("a", 1, "b", "中文",
                "c", java.util.Arrays.asList(1, 2.5, null));
        String s = Json.write(m);
        Map<String, Object> back = Json.parseObject(s);
        check("中文".equals(back.get("b")), "中文 JSON 往返");
        check(((Number) back.get("a")).intValue() == 1, "整数往返");
        List<?> c = (List<?>) back.get("c");
        check(c.size() == 3 && c.get(2) == null, "数组与 null 往返");
        check(Json.parseObject("{\"x\":{\"y\":[true,false]}}").get("x") instanceof Map, "嵌套解析");
    }

    static void testReportArtifacts(RadioContext ctx, Plan dp) throws Exception {
        section("报告产物");
        Path tmp = Files.createTempDirectory("tac-report-test");
        var mc = MonteCarlo.evaluate(ctx, dp, 300, 1L);
        var rows = List.of(new ReportWriter.EvalRow("DP", dp, mc));
        ReportWriter.writeArtifacts(tmp, ctx, dp, rows);
        check(Files.exists(tmp.resolve("plan.md")), "plan.md 已写出");
        check(Files.exists(tmp.resolve("plan.json")), "plan.json 已写出");
        check(Files.exists(tmp.resolve("plan.csv")), "plan.csv 已写出");
        String md = Files.readString(tmp.resolve("plan.md"));
        check(md.contains("蒙特卡洛") && md.contains("20m") && md.contains("约束"), "plan.md 内容完整");
        String json = Files.readString(tmp.resolve("plan.json"));
        check(Json.parseObject(json).get("constraintsValid").equals(Boolean.TRUE), "plan.json 可解析且约束有效");
    }

    static void testAgentLoop(RadioContext ctx) throws Exception {
        section("Agent + 本机仿真模型服务（HTTP 工具回路）");
        ToolRegistry registry = RadioTools.registry(ctx);
        try (SimModelServer server = SimModelServer.startEphemeral()) {
            check(server.baseUrl().startsWith("http://127.0.0.1:"), "仿真模型服务启动: " + server.baseUrl());
            Agent agent = new Agent(server.baseUrl(), registry, SolarForecast.DEFAULT_NOW);

            Agent.Result r = agent.ask("现在我该去哪个波段？", null);
            String trace = String.join("\n", r.trace());
            check(trace.contains("propagation_overview"), "Agent 调用传播概览工具");
            check(trace.contains("log_query"), "Agent 调用日志查询工具");
            check(trace.contains("propagation_path"), "Agent 调用路径详算工具");
            check(trace.contains("build_schedule"), "Agent 调用计划工具对齐建议");
            check(r.answer().contains("20m") && r.answer().contains("SA"),
                    "最终答案应给出 20m->SA 的明确建议，实际开头: "
                            + r.answer().substring(0, Math.min(80, r.answer().length())));
            check(r.answer().contains("MUF") && r.answer().contains("晨昏"), "答案引用 MUF 与晨昏线依据");

            Agent.Result planR = agent.ask("帮我安排接下来 4 小时的换波段计划", null);
            String planTrace = String.join("\n", planR.trace());
            check(planTrace.contains("build_schedule"), "计划问题触发 build_schedule");
            check(planR.answer().contains("计划") && planR.answer().contains("休息"),
                    "计划答案应包含计划与休息安排");

            // 健康检查端点
            java.net.http.HttpClient hc = java.net.http.HttpClient.newHttpClient();
            var req = java.net.http.HttpRequest.newBuilder(URI(server.baseUrl() + "/healthz")).GET().build();
            var resp = hc.send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
            check(resp.statusCode() == 200 && resp.body().contains("ok"), "healthz 正常");
        }
    }

    static java.net.URI URI(String s) { return java.net.URI.create(s); }
}
