package rc.tac.plan;

import rc.tac.core.Band;
import rc.tac.core.RadioContext;
import rc.tac.core.Region;
import rc.tac.prop.PathAssessment;
import rc.tac.prop.PropagationEngine;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/**
 * 把传播引擎的逐路径评估展开成规划用的三维数组：
 * <pre>
 *   rho[t][b][r]   第 t 槽、波段 b、地区 r 的开放概率
 *   q[t][b]        第 t 槽在波段 b 上的期望通联数（5 分钟）
 *   pBag[t][b][r]  第 t 槽在波段 b 上专注攻 r 方向新倍数的单槽命中概率
 * </pre>
 */
public final class SlotModel {

    /** 专注呼叫一个未取得分区时，单槽命中概率 = rho * FOCUS（仿真经验系数）。 */
    public static final double FOCUS = 0.80;
    /** 规划确定性等价：单槽命中概率达到该值即视为本槽拿下该倍数。 */
    public static final double BAG_FLIP = 0.55;
    /** 低于该概率的方向不列为“主攻倍数目标”。 */
    public static final double MIN_FOCUS = 0.12;

    private final int slots;
    private final Duration slot;
    private final Instant now;
    private final int regionCount;
    private final double[][][] rho;
    private final double[][] q;
    private final double[][][] pBag;
    private final PathAssessment[][][] assess;

    private SlotModel(RadioContext ctx, int slots) {
        this.slots = slots;
        this.slot = Duration.ofMinutes(Rules.SLOT_MINUTES);
        this.now = ctx.now();
        this.regionCount = ctx.regions().size();
        int bandCount = Band.values().length;
        this.rho = new double[slots][bandCount][regionCount];
        this.q = new double[slots][bandCount];
        this.pBag = new double[slots][bandCount][regionCount];
        this.assess = new PathAssessment[slots][bandCount][regionCount];

        PropagationEngine engine = ctx.engine();
        double slotHours = Rules.SLOT_MINUTES / 60.0;

        for (int t = 0; t < slots; t++) {
            Instant mid = now.plus(slot.multipliedBy(t).plus(slot.dividedBy(2)));
            for (Band b : Band.values()) {
                int bi = b.ordinal();
                double weightedRho = 0;
                double weightSum = 0;
                double bestRho = 0;
                for (int ri = 0; ri < regionCount; ri++) {
                    Region r = ctx.regions().get(ri);
                    PathAssessment pa = engine.assess(ctx.home(), r, b, mid);
                    assess[t][bi][ri] = pa;
                    rho[t][bi][ri] = pa.rho();
                    weightedRho += pa.rho() * r.trafficWeight();
                    weightSum += r.trafficWeight();
                    bestRho = Math.max(bestRho, pa.rho());
                    pBag[t][bi][ri] = Math.min(0.85, pa.rho() * FOCUS);
                }
                double openWeighted = weightSum == 0 ? 0 : weightedRho / weightSum;
                double traffic = trafficFactor(b, mid);
                q[t][bi] = slotHours * b.rateCeilPerHour() * traffic * openWeighted;
            }
        }
    }

    public static SlotModel build(RadioContext ctx, int slots) {
        return new SlotModel(ctx, slots);
    }

    public int slots() { return slots; }
    public Instant now() { return now; }
    public Duration slotDuration() { return slot; }
    public int regionCount() { return regionCount; }

    public double rho(int t, int band, int region) { return rho[t][band][region]; }
    public double q(int t, int band) { return q[t][band]; }
    public double pBag(int t, int band, int region) { return pBag[t][band][region]; }
    public PathAssessment assessment(int t, int band, int region) { return assess[t][band][region]; }

    /** 某槽某波段的最佳 rho（跨地区）。 */
    public double bestRho(int t, int band) {
        double m = 0;
        for (int r = 0; r < regionCount; r++) m = Math.max(m, rho[t][band][r]);
        return m;
    }

    /**
     * 竞赛活跃度时间曲线：以波段峰值 UTC 小时为中心的高斯曲线，
     * 叠加 0.45 底噪（竞赛期间总有台在工作）。
     */
    public static double trafficFactor(Band b, Instant t) {
        ZonedDateTime z = ZonedDateTime.ofInstant(t, ZoneOffset.UTC);
        double hour = z.getHour() + z.getMinute() / 60.0;
        double peak = b.peakHourUtc();
        double d = Math.abs(hour - peak);
        d = Math.min(d, 24 - d); // 跨午夜
        double sigma = b.trafficSigmaHours();
        double gauss = Math.exp(-(d * d) / (2 * sigma * sigma));
        return 0.45 + 0.55 * gauss;
    }
}
