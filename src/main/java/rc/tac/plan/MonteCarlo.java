package rc.tac.plan;

import rc.tac.core.RadioContext;

import java.util.Arrays;
import java.util.Random;

/**
 * 蒙特卡洛评估：在随机化的真实执行模型下评估一份固定时刻表。
 * <ul>
 *   <li>每槽通联数 ~ Poisson(期望 q)；</li>
 *   <li>每个值机槽按与规划器相同的 pBag 对“当前最有希望的未取得分区”
 *       做 Bernoulli 命中判定，命中则掩码置位；</li>
 *   <li>单次仿真得分 = 通联总数 × 最终倍数（已取得分区数）。</li>
 * </ul>
 * 用于比较 DP 计划与贪心/固定波段基线的期望总分，验证优化确实有效。
 */
public final class MonteCarlo {

    public record EvalResult(
            int runs,
            double meanQ,
            double meanNewMultipliers,
            double meanScore,
            double medianScore,
            double p10Score,
            double p90Score) {

        public String summaryLine() {
            return String.format(java.util.Locale.ROOT,
                    "MC %d 次: 期望通联 %.1f | 期望新倍数 %.2f | 期望总分 %.0f | 中位 %.0f | P10 %.0f / P90 %.0f",
                    runs, meanQ, meanNewMultipliers, meanScore, medianScore, p10Score, p90Score);
        }
    }

    private MonteCarlo() {}

    public static EvalResult evaluate(RadioContext ctx, Plan plan, int runs, long seed) {
        SlotModel model = SlotModel.build(ctx, plan.slots());
        int initMask = plan.initialMask();
        Random rnd = new Random(seed);

        double[] scores = new double[runs];
        double[] qs = new double[runs];
        double[] ks = new double[runs];

        for (int run = 0; run < runs; run++) {
            int mask = initMask;
            double qTotal = 0;
            for (int t = 0; t < plan.slots(); t++) {
                SlotDecision d = plan.decisions().get(t);
                if (d.isRest()) continue;
                int b = d.bandOrdinal();
                double meanQ = model.q(t, b);
                qTotal += poisson(meanQ, rnd);

                // 找当前最有希望的未取得分区
                int bestBit = -1;
                double bestP = 0;
                for (int ri = 0; ri < model.regionCount(); ri++) {
                    if ((mask & (1 << ri)) != 0) continue;
                    double p = model.pBag(t, b, ri);
                    if (p > bestP) { bestP = p; bestBit = ri; }
                }
                if (bestBit >= 0 && rnd.nextDouble() < bestP) {
                    mask |= (1 << bestBit);
                }
            }
            int multiplier = Integer.bitCount(mask);
            qs[run] = qTotal;
            ks[run] = Integer.bitCount(mask) - Integer.bitCount(initMask);
            scores[run] = qTotal * multiplier;
        }

        Arrays.sort(scores);
        double meanScore = Arrays.stream(scores).average().orElse(0);
        double meanQ = Arrays.stream(qs).average().orElse(0);
        double meanK = Arrays.stream(ks).average().orElse(0);
        double median = percentile(scores, 0.5);
        double p10 = percentile(scores, 0.10);
        double p90 = percentile(scores, 0.90);
        return new EvalResult(runs, round2(meanQ), round2(meanK), round1(meanScore),
                round1(median), round1(p10), round1(p90));
    }

    /** Knuth Poisson；lambda 较大时用正态近似。 */
    static int poisson(double lambda, Random rnd) {
        if (lambda <= 0) return 0;
        if (lambda > 30) {
            double g = rnd.nextGaussian() * Math.sqrt(lambda) + lambda;
            return Math.max(0, (int) Math.round(g));
        }
        double l = Math.exp(-lambda);
        int k = 0;
        double p = 1.0;
        do {
            k++;
            p *= rnd.nextDouble();
        } while (p > l);
        return k - 1;
    }

    private static double percentile(double[] sortedAsc, double p) {
        if (sortedAsc.length == 0) return 0;
        double idx = p * (sortedAsc.length - 1);
        int lo = (int) Math.floor(idx);
        int hi = (int) Math.ceil(idx);
        if (lo == hi) return sortedAsc[lo];
        double f = idx - lo;
        return sortedAsc[lo] * (1 - f) + sortedAsc[hi] * f;
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}
