package rc.tac.prop;

import rc.tac.core.Band;
import rc.tac.core.Region;
import rc.tac.core.SolarData;
import rc.tac.core.Station;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 简化但自洽的 HF 传播模型（仿真）：
 * <ol>
 *   <li>由 10.7cm 太阳通量 SFI 与太阳高度估算 F2 层临界频率 foF2；</li>
 *   <li>按大圆距离引入斜投射因子与多跳衰减，得到路径最高可用频率 MUF；</li>
 *   <li>由日照吸收估算最低可用频率 LUF；</li>
 *   <li>用两端/中点太阳高度角判定白天/晨昏线/黑夜，给出波段光照亲和
 *       （低波段受益于灰线，高波段依赖日照与 MUF）；</li>
 *   <li>综合为 0..1 的开放概率 rho 与中文判定。</li>
 * </ol>
 * 这是教学/竞赛战术仿真模型，不是 ITU-R 正式预测；所有输入数据均为本地编造。
 */
public final class PropagationEngine {

    private final SolarData solar;

    public PropagationEngine(SolarData solar) {
        this.solar = solar;
    }

    public SolarData solar() { return solar; }

    /** 评估单条路径。 */
    public PathAssessment assess(Station home, Region r, Band b, Instant t) {
        double sfi = solar.sfiAt(t);
        int k = solar.kAt(t);

        double dist = Geo.distanceKm(home.lat(), home.lon(), r.lat(), r.lon());
        double[] mid = Geo.greatCircleMidpoint(home.lat(), home.lon(), r.lat(), r.lon());

        double elevH = SolarGeometry.elevationDeg(home.lat(), home.lon(), t);
        double elevR = SolarGeometry.elevationDeg(r.lat(), r.lon(), t);
        double elevM = SolarGeometry.elevationDeg(mid[0], mid[1], t);

        // --- F2 临界频率：SFI 基底 + 日照项（取路径上最受日照的控制点）---
        double sunControl = Math.max(Math.max(elevH, elevR), elevM);
        double sunFactor = clamp01((sunControl + 12.0) / 42.0);
        double foF2 = 3.2 + 0.030 * sfi + 3.2 * sunFactor;

        // --- 斜投射因子：路径越长，可用频率相对 foF2 越高（有限截断）---
        double obliquity = clamp(1.0 + dist / 11000.0, 1.0, 2.5);
        int hops = Math.max(1, (int) Math.round(dist / 4200.0));
        double hopPenalty = 1.0 - 0.04 * (hops - 1);
        double muf = foF2 * obliquity * hopPenalty;

        // --- LUF：D 层日照吸收，白天抬升低频下限；太阳活动强时吸收更强 ---
        double dayAbs = clamp01((sunControl + 5.0) / 25.0);
        double activity = clamp01((sfi - 60.0) / 120.0);
        double luf = 1.2 + 4.8 * dayAbs * (0.45 + 0.55 * activity);

        // --- 各因子 ---
        double mufFactor = clamp01(0.5 + (muf - b.freqMhz()) / 3.0);
        double lufFactor = clamp01(0.5 + (b.freqMhz() - luf) / 2.0);
        String regime = lightRegime(elevH, elevR, elevM);
        double affinity = lightAffinity(b, regime);
        double lengthFactor = lengthSuitability(b, dist);
        double geomag = clamp(1.0 - 0.05 * (k - 2), 0.7, 1.0);

        double rho = clamp01(mufFactor * lufFactor * affinity * lengthFactor * geomag);

        double termFactor = Math.max(
                SolarGeometry.terminatorFactor(elevH),
                Math.max(SolarGeometry.terminatorFactor(elevR),
                        SolarGeometry.terminatorFactor(elevM)));
        boolean nearTerm = termFactor > 0.22;
        boolean crosses = (elevH > 0 && elevR < 0) || (elevH < 0 && elevR > 0);

        String lh = SolarGeometry.lightClass(elevH);
        String lr = SolarGeometry.lightClass(elevR);
        String lm = SolarGeometry.lightClass(elevM);

        String verdict = verdictLevel(rho, b, muf, luf);
        String reason = buildReason(b, r, dist, muf, luf, elevH, elevR, elevM, regime,
                nearTerm, crosses, rho);
        if (lengthFactor < 0.9) {
            reason += "；该距离对 " + b.id() + " 偏长，多跳损耗使长度适配因子=" + round2(lengthFactor);
        }

        return new PathAssessment(
                b.id(), b.freqMhz(), r.id(), r.nameCn(), r.cqZone(),
                Math.round(dist), round2(sfi), k,
                round2(foF2), round2(obliquity), round2(muf), round2(luf),
                round1(elevH), round1(elevR), round1(elevM),
                lh, lr, lm, round2(termFactor), nearTerm, crosses,
                round2(mufFactor), round2(lufFactor), round2(affinity), round2(lengthFactor),
                round2(geomag),
                round3(rho), verdict, reason);
    }

    /**
     * 路径长度-波段适配因子：低频波段适合中短路径与灰线，上万公里的多跳
     * 长路径在低波段上损耗/吸收大、可靠性骤降；20m 及以上可覆盖全球。
     * 超过该波段“可靠距离”后在 width 公里内线性衰减到 0。
     */
    public static double lengthSuitability(Band b, double distKm) {
        double dmax;
        double width;
        switch (b) {
            case B160: dmax = 4500;  width = 4000; break;
            case B80:  dmax = 6500;  width = 5000; break;
            case B40:  dmax = 10500; width = 6000; break;
            default:   dmax = 22000; width = 8000; break; // 20/15/10
        }
        return clamp01(1.0 - Math.max(0.0, distKm - dmax) / width);
    }

    /** 某波段对全部目标地区的评估，按 rho 从高到低。 */
    public List<PathAssessment> assessBand(Station home, List<Region> regions, Band b, Instant t) {
        List<PathAssessment> list = new ArrayList<>();
        for (Region r : regions) list.add(assess(home, r, b, t));
        list.sort((x, y) -> Double.compare(y.rho(), x.rho()));
        return list;
    }

    /** 波段综合开放分：按地区竞赛活跃度加权的平均 rho。 */
    public double bandOpenScore(List<PathAssessment> paths, List<Region> regions) {
        double sw = 0, sv = 0;
        for (PathAssessment p : paths) {
            Region r = regions.stream().filter(x -> x.id().equals(p.regionId())).findFirst().orElse(null);
            double w = r == null ? 1.0 : r.trafficWeight();
            sw += w;
            sv += w * p.rho();
        }
        return sw == 0 ? 0 : clamp01(sv / sw);
    }

    // ------------------------------------------------------------------

    /**
     * 路径光照态势：
     * GRAY  = 任一控制点处在晨昏过渡带（太阳高度 -12°..+6°，含灰线）
     * DAY   = 两端都在白天
     * NIGHT = 两端都在黑夜（均低于 -12°）
     * CROSS = 两端昼夜分明、路径跨越晨昏线
     */
    public static String lightRegime(double eH, double eR, double eM) {
        if (inGrayBand(eH) || inGrayBand(eR) || inGrayBand(eM)) return "GRAY";
        if (eH > 0 && eR > 0) return "DAY";
        if (eH < -12 && eR < -12) return "NIGHT";
        return "CROSS";
    }

    private static boolean inGrayBand(double elev) {
        return elev > -12 && elev < 6;
    }

    /** 波段 × 光照态势的传播亲和度表（仿真经验值）。 */
    static double lightAffinity(Band b, String regime) {
        return switch (b) {
            case B160 -> switch (regime) {
                case "DAY" -> 0.12;
                case "GRAY" -> 0.92;
                case "CROSS" -> 0.55;
                default -> 0.95; // NIGHT
            };
            case B80 -> switch (regime) {
                case "DAY" -> 0.30;
                case "GRAY" -> 0.95;
                case "CROSS" -> 0.75;
                default -> 0.95;
            };
            case B40 -> switch (regime) {
                case "DAY" -> 0.80;
                case "GRAY" -> 0.95;
                case "CROSS" -> 0.92;
                default -> 0.88;
            };
            case B20 -> switch (regime) {
                case "DAY" -> 0.95;
                case "GRAY" -> 0.80;
                case "CROSS" -> 0.72;
                default -> 0.32;
            };
            case B15 -> switch (regime) {
                case "DAY" -> 0.90;
                case "GRAY" -> 0.55;
                case "CROSS" -> 0.45;
                default -> 0.12;
            };
            case B10 -> switch (regime) {
                case "DAY" -> 0.78;
                case "GRAY" -> 0.42;
                case "CROSS" -> 0.30;
                default -> 0.08;
            };
        };
    }

    private static String verdictLevel(double rho, Band b, double muf, double luf) {
        if (muf < b.freqMhz() * 0.97) return "CLOSED_MUF";
        if (luf > b.freqMhz() * 1.03) return "ABSORBED_LUF";
        return switch (openLevel(rho)) {
            case "GOOD" -> "OPEN_GOOD";
            case "USABLE" -> "OPEN_USABLE";
            case "MARGINAL" -> "MARGINAL";
            default -> "CLOSED";
        };
    }

    /** 数值 rho -> 等级。 */
    public static String openLevel(double rho) {
        if (rho >= 0.72) return "GOOD";
        if (rho >= 0.52) return "USABLE";
        if (rho >= 0.32) return "MARGINAL";
        return "CLOSED";
    }

    private static String buildReason(Band b, Region r, double dist, double muf, double luf,
                                     double eH, double eR, double eM, String regime,
                                     boolean nearTerm, boolean crosses, double rho) {
        StringBuilder sb = new StringBuilder();
        sb.append("大圆距离 ").append((long) dist).append(" km；")
          .append("模型 MUF≈").append(round1(muf)).append(" MHz、LUF≈").append(round1(luf))
          .append(" MHz，").append(b.id()).append(" 频率 ").append(b.freqMhz()).append(" MHz；")
          .append("两端太阳高度 ").append(round1(eH)).append("°/").append(round1(eR)).append("°")
          .append("（中点 ").append(round1(eM)).append("°），态势=").append(regimeCn(regime));
        if (nearTerm) sb.append("，路径贴近晨昏线（灰线效应）");
        if (crosses) sb.append("，两端分处昼夜");
        sb.append("；综合开放概率 ρ=").append(round2(rho));
        return sb.toString();
    }

    public static String regimeCn(String regime) {
        return switch (regime) {
            case "DAY" -> "全日照";
            case "GRAY" -> "晨昏过渡";
            case "CROSS" -> "跨晨昏线";
            default -> "全黑夜";
        };
    }

    static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
    static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
    static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    static double round3(double v) { return Math.round(v * 1000.0) / 1000.0; }
}
