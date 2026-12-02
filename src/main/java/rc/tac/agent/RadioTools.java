package rc.tac.agent;

import rc.tac.core.Band;
import rc.tac.core.Qso;
import rc.tac.core.RadioContext;
import rc.tac.core.Region;
import rc.tac.json.Json;
import rc.tac.plan.Plan;
import rc.tac.plan.PlanValidator;
import rc.tac.plan.Planner;
import rc.tac.plan.SlotDecision;
import rc.tac.prop.PathAssessment;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 注册战术助手可用的全部工具（工具背后是真实的传播引擎与日志/规划器）。 */
public final class RadioTools {

    private RadioTools() {}

    public static ToolRegistry registry(RadioContext ctx) {
        ToolRegistry reg = new ToolRegistry();
        reg.register(new OverviewTool(ctx));
        reg.register(new PathTool(ctx));
        reg.register(new LogQueryTool(ctx));
        reg.register(new ScheduleTool(ctx));
        return reg;
    }

    // --------------------------------------------------------------- helpers

    static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    static String clock(Instant t) {
        ZonedDateTime z = ZonedDateTime.ofInstant(t, ZoneOffset.UTC);
        return String.format("%02d:%02d", z.getHour(), z.getMinute());
    }

    static Instant timeArg(Map<String, Object> args, RadioContext ctx) {
        Object at = args.get("at");
        if (at instanceof String s && !s.isBlank()) {
            try { return Instant.parse(s.trim()); } catch (Exception e) {
                throw new IllegalArgumentException("at 需为 ISO-8601 UTC 时间，如 2026-12-05T12:00:00Z");
            }
        }
        return ctx.now();
    }

    static Map<String, Object> assessmentMap(PathAssessment p) {
        return map(
                "band", p.bandId(), "freqMhz", p.freqMhz(),
                "regionId", p.regionId(), "regionName", p.regionNameCn(), "cqZone", p.cqZone(),
                "distanceKm", p.distanceKm(),
                "sfi", p.sfi(), "kIndex", p.kIndex(),
                "foF2Mhz", p.foF2Mhz(), "obliquityFactor", p.obliquityFactor(),
                "mufMhz", p.mufMhz(), "lufMhz", p.lufMhz(),
                "elevHomeDeg", p.elevHomeDeg(), "elevRemoteDeg", p.elevRemoteDeg(), "elevMidDeg", p.elevMidDeg(),
                "lightHome", p.lightHome(), "lightRemote", p.lightRemote(), "lightMid", p.lightMid(),
                "terminatorFactor", p.terminatorFactor(), "nearTerminator", p.nearTerminator(),
                "crossesTerminator", p.crossesTerminator(),
                "mufFactor", p.mufFactor(), "lufFactor", p.lufFactor(),
                "lightAffinity", p.lightAffinity(), "lengthFactor", p.lengthFactor(),
                "geomagFactor", p.geomagFactor(),
                "rho", p.rho(), "level", p.openLevel(), "verdict", p.verdict(), "reason", p.reason());
    }

    static Map<String, Object> qsoMap(Qso q) {
        return map("qsoId", q.id(), "timeUtc", q.time().toString(), "clockUtc", clock(q.time()),
                "callsign", q.callsign(), "band", q.band().id(), "mode", q.mode(),
                "regionId", q.regionId(), "cqZone", q.cqZone(), "points", q.points());
    }

    static Map<String, Object> decisionMap(SlotDecision d) {
        return map("t", d.t(), "timeUtc", d.start().toString(), "clockUtc", clock(d.start()),
                "endClockUtc", clock(d.end()),
                "band", d.bandId(), "bandOrdinal", d.bandOrdinal(),
                "targetRegionId", d.targetRegionId(),
                "expectedQ", d.expectedQ(), "bestRho", d.bestRho(),
                "bagBit", d.bagBit(), "pBag", d.pBag(), "note", d.note());
    }

    static Region regionById(RadioContext ctx, String id) {
        return ctx.regions().stream().filter(r -> r.id().equalsIgnoreCase(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知地区: " + id
                        + "，可选: " + ctx.regions().stream().map(Region::id).toList()));
    }

    // --------------------------------------------------------------- tools

    static final class OverviewTool implements Tool {
        private final RadioContext ctx;
        OverviewTool(RadioContext ctx) { this.ctx = ctx; }
        @Override public String name() { return "propagation_overview"; }
        @Override public String description() {
            return "查询某时刻（默认比赛当前时刻）全部 HF 波段对各目标地区的传播概览："
                    + "太阳通量 SFI、MUF/LUF、大圆距离、两端晨昏线位置、开放概率 rho 与最佳方向。"
                    + "回答“现在该去哪个波段”时首先调用。";
        }
        @Override public Map<String, Object> parametersSchema() {
            return map("type", "object",
                    "properties", map("at", map("type", "string",
                            "description", "ISO-8601 UTC 时间，省略则用仿真当前时刻")),
                    "required", List.of());
        }
        @Override public String run(Map<String, Object> args) {
            Instant t = timeArg(args, ctx);
            List<Map<String, Object>> bands = new ArrayList<>();
            for (Band b : Band.values()) {
                List<PathAssessment> ps = ctx.engine().assessBand(ctx.home(), ctx.regions(), b, t);
                PathAssessment best = ps.get(0);
                double openScore = ctx.engine().bandOpenScore(ps, ctx.regions());
                List<Map<String, Object>> paths = new ArrayList<>();
                for (PathAssessment p : ps) paths.add(assessmentMap(p));
                bands.add(map(
                        "band", b.id(), "nameCn", b.nameCn(), "freqMhz", b.freqMhz(),
                        "openScore", Math.round(openScore * 1000) / 1000.0,
                        "bestRegionId", best.regionId(), "bestRegionName", best.regionNameCn(),
                        "bestCqZone", best.cqZone(), "bestRho", best.rho(),
                        "bestLevel", best.openLevel(), "bestVerdict", best.verdict(),
                        "bestMufMhz", best.mufMhz(), "bestLufMhz", best.lufMhz(),
                        "bestDistanceKm", best.distanceKm(),
                        "paths", paths));
            }
            return Json.write(map(
                    "tool", name(),
                    "nowUtc", ctx.now().toString(),
                    "queryTimeUtc", t.toString(),
                    "sfi", ctx.solar().sfiAt(t), "kIndex", ctx.solar().kAt(t),
                    "home", map("callsign", ctx.home().callsign(), "name", ctx.home().name(),
                            "lat", ctx.home().lat(), "lon", ctx.home().lon()),
                    "bands", bands,
                    "usageHint", "rho 为 0..1 开放概率；请再调用 log_query 获取已取得倍数分区，"
                            + "优先选择 rho 高且最佳方向对应未取得分区的波段。"));
        }
    }

    static final class PathTool implements Tool {
        private final RadioContext ctx;
        PathTool(RadioContext ctx) { this.ctx = ctx; }
        @Override public String name() { return "propagation_path"; }
        @Override public String description() {
            return "计算指定“波段 × 地区 × 时刻”路径的详细传播参数：SFI 推算 MUF、"
                    + "大圆距离、两端与中点太阳高度角/晨昏线邻近度、各因子与综合开放概率。";
        }
        @Override public Map<String, Object> parametersSchema() {
            return map("type", "object",
                    "properties", map(
                            "band", map("type", "string", "description", "波段，如 20m / 40m / 15m"),
                            "regionId", map("type", "string", "description",
                                    "地区标识：NAW,NAE,SA,EU,UK,JA,SEA,OC"),
                            "at", map("type", "string", "description", "ISO-8601 UTC，省略为当前时刻")),
                    "required", List.of("band", "regionId"));
        }
        @Override public String run(Map<String, Object> args) {
            Band b = Band.byId(Json.str(args, "band", ""));
            Region r = regionById(ctx, Json.str(args, "regionId", ""));
            Instant t = timeArg(args, ctx);
            PathAssessment p = ctx.engine().assess(ctx.home(), r, b, t);
            Map<String, Object> out = assessmentMap(p);
            out.put("tool", name());
            out.put("queryTimeUtc", t.toString());
            return Json.write(out);
        }
    }

    static final class LogQueryTool implements Tool {
        private final RadioContext ctx;
        LogQueryTool(RadioContext ctx) { this.ctx = ctx; }
        @Override public String name() { return "log_query"; }
        @Override public String description() {
            return "查询本地竞赛日志（离线合成数据）。view 可选："
                    + "multipliers=已取得/未取得倍数分区与每分区通联数；"
                    + "band_rates=最近若干小时各波段通联速率；"
                    + "recent=最近通联；qso=按波段/地区过滤。";
        }
        @Override public Map<String, Object> parametersSchema() {
            return map("type", "object",
                    "properties", map(
                            "view", map("type", "string", "enum", List.of("multipliers", "band_rates", "recent", "qso"),
                                    "description", "查询视图，默认 multipliers"),
                            "sinceHours", map("type", "number", "description", "band_rates 的回看小时数，默认 6"),
                            "limit", map("type", "integer", "description", "recent/qso 返回条数，默认 10"),
                            "band", map("type", "string", "description", "qso 过滤波段，如 40m"),
                            "regionId", map("type", "string", "description", "qso 过滤地区")),
                    "required", List.of());
        }
        @Override public String run(Map<String, Object> args) {
            String view = Json.str(args, "view", "multipliers");
            return switch (view) {
                case "multipliers" -> multipliers();
                case "band_rates" -> bandRates(Json.num(args, "sinceHours", 6));
                case "recent" -> recent(Json.integer(args, "limit", 10));
                case "qso" -> qsoFilter(args);
                default -> throw new IllegalArgumentException("未知 view: " + view);
            };
        }

        private String multipliers() {
            var stats = ctx.log().zoneStats();
            List<Map<String, Object>> zones = new ArrayList<>();
            for (var e : stats.entrySet()) {
                Region r = ctx.regions().stream().filter(x -> x.cqZone() == e.getKey()).findFirst().orElse(null);
                zones.add(map("cqZone", e.getKey(),
                        "regionId", r == null ? "DOM/OTHER" : r.id(),
                        "regionName", r == null ? "国内/其他" : r.nameCn(),
                        "qsoCount", e.getValue().count(),
                        "bands", e.getValue().bands().stream().map(Band::id).toList()));
            }
            List<Map<String, Object>> targets = new ArrayList<>();
            int mask = ctx.initialMask();
            List<String> unworked = new ArrayList<>();
            for (int i = 0; i < ctx.regions().size(); i++) {
                Region r = ctx.regions().get(i);
                boolean worked = (mask & (1 << i)) != 0;
                if (!worked) unworked.add(r.id());
                targets.add(map("bit", i, "regionId", r.id(), "nameCn", r.nameCn(),
                        "cqZone", r.cqZone(), "worked", worked,
                        "rarity", r.rarity(), "trafficWeight", r.trafficWeight()));
            }
            Qso last = ctx.log().last();
            return Json.write(map(
                    "tool", "log_query", "view", "multipliers",
                    "totalQso", ctx.log().size(),
                    "workedZoneCount", Integer.bitCount(mask),
                    "initialMultiplier", Integer.bitCount(mask),
                    "initialMaskBits", mask,
                    "workedZones", stats.keySet().stream().sorted().toList(),
                    "zoneStats", zones,
                    "targetMultipliers", targets,
                    "unworkedRegionIds", unworked,
                    "lastQso", last == null ? null : qsoMap(last)));
        }

        private String bandRates(double sinceHours) {
            var counts = ctx.log().bandCountsSince(ctx.now(), java.time.Duration.ofMinutes((long) (sinceHours * 60)));
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Band b : Band.values()) {
                int c = counts.getOrDefault(b, 0);
                rows.add(map("band", b.id(), "qsoCount", c,
                        "qsoPerHour", Math.round(c / sinceHours * 10) / 10.0));
            }
            return Json.write(map("tool", "log_query", "view", "band_rates",
                    "sinceHours", sinceHours, "referenceTimeUtc", ctx.now().toString(),
                    "bandRates", rows));
        }

        private String recent(int limit) {
            List<Map<String, Object>> qs = ctx.log().recent(limit).stream().map(RadioTools::qsoMap).toList();
            return Json.write(map("tool", "log_query", "view", "recent", "count", qs.size(), "qsos", qs));
        }

        private String qsoFilter(Map<String, Object> args) {
            Band b = args.get("band") == null ? null : Band.byId(Json.str(args, "band", ""));
            String region = args.get("regionId") == null ? null : Json.str(args, "regionId", null);
            int limit = Json.integer(args, "limit", 50);
            List<Map<String, Object>> qs = ctx.log().query(b, region, limit).stream()
                    .map(RadioTools::qsoMap).toList();
            return Json.write(map("tool", "log_query", "view", "qso", "count", qs.size(), "qsos", qs));
        }
    }

    static final class ScheduleTool implements Tool {
        private final RadioContext ctx;
        ScheduleTool(RadioContext ctx) { this.ctx = ctx; }
        @Override public String name() { return "build_schedule"; }
        @Override public String description() {
            return "在接下来若干小时内运行约束优化 DP，生成换波段+强制休息时刻表，"
                    + "目标是预期总分（通联数×倍数）最高。规则：换波段后至少停留 10 分钟；"
                    + "单人每连续值机 60 分钟强制休息 20 分钟。当操作员要求排计划/安排接下来几小时时调用。";
        }
        @Override public Map<String, Object> parametersSchema() {
            return map("type", "object",
                    "properties", map("hours", map("type", "integer",
                            "description", "规划小时数，1..8，默认 4")),
                    "required", List.of());
        }
        @Override public String run(Map<String, Object> args) {
            int hours = Math.max(1, Math.min(8, Json.integer(args, "hours", 4)));
            int slots = hours * 12; // 5 分钟槽
            Plan plan = Planner.optimize(ctx, slots);
            List<String> violations = PlanValidator.validate(ctx, plan);
            List<Map<String, Object>> timeline = plan.decisions().stream().map(RadioTools::decisionMap).toList();
            return Json.write(map(
                    "tool", name(),
                    "horizonHours", hours,
                    "slotMinutes", plan.slotMinutes(),
                    "slots", plan.slots(),
                    "constraintsValid", violations.isEmpty(),
                    "violations", violations,
                    "initialMultiplier", Integer.bitCount(plan.initialMask()),
                    "finalMultiplier", Integer.bitCount(plan.finalMask()),
                    "newMultipliers", plan.newMultipliers(),
                    "expectedQ", plan.expectedQ(),
                    "plannedScore", plan.plannedScore(),
                    "opMinutes", plan.opMinutes(),
                    "restMinutes", plan.restMinutes(),
                    "switchCount", plan.switchCount(),
                    "firstAction", decisionMap(plan.first()),
                    "timeline", timeline));
        }
    }
}
