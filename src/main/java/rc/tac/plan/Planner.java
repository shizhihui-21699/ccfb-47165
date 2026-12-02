package rc.tac.plan;

import rc.tac.core.Band;
import rc.tac.core.RadioContext;
import rc.tac.core.Region;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 换波段计划优化器。
 *
 * <p>决策粒度 5 分钟，规划时域默认 4 小时（48 槽）。状态为
 * {@link Rules.State}：当前波段/驻留槽数、连续值机槽数、连续休息槽数、
 * 已取得倍数分区掩码。动作是“某波段值机”或“休息”，合法性由
 * {@link Rules} 强制执行 10 分钟驻留与 60/20 分钟休息规则。</p>
 *
 * <p>目标函数：最终总分 = 期望通联总数 Q × 最终乘数 M（M = 已取得分区数，
 * 含计划中新拿下的倍数）。我们用确定性等价处理倍数命中：某槽专注攻某个
 * 未取得分区、其单槽命中概率 ≥ {@link SlotModel#BAG_FLIP} 时，规划模型
 * 视该倍数在本槽取得（掩码置位）；真实随机效果交由 {@link MonteCarlo} 评估。
 * DP 按状态保留累计 Q 最大的路径（同一状态下未来转移只依赖状态，Q 越大越优），
 * 末端取 Q·popcount(mask) 最大者并回溯得到时刻表。</p>
 */
public final class Planner {

    private Planner() {}

    /** 倍数转移结果。 */
    public record MaskOut(int mask, String targetRegionId, Integer bagBit, double pBag) {}

    /** DP 节点。 */
    private static final class Node {
        final Rules.State state;
        final double qSum;
        final Rules.State prev;
        final Rules.Act act;
        final MaskOut mo;

        Node(Rules.State state, double qSum, Rules.State prev, Rules.Act act, MaskOut mo) {
            this.state = state;
            this.qSum = qSum;
            this.prev = prev;
            this.act = act;
            this.mo = mo;
        }

        Rules.State state() { return state; }
    }

    /** 运行 DP 求最优计划。 */
    public static Plan optimize(RadioContext ctx, int slots) {
        SlotModel model = SlotModel.build(ctx, slots);
        int initMask = ctx.initialMask();
        int curBand = ctx.log().currentBandFromLastQso().ordinal();
        Rules.State init = Rules.initialState(curBand, initMask);

        List<Map<Rules.State, Node>> layers = new ArrayList<>();
        Map<Rules.State, Node> layer0 = new HashMap<>();
        layer0.put(init, new Node(init, 0.0, null, null, null));
        layers.add(layer0);

        Map<Rules.State, Node> cur = layer0;
        for (int t = 0; t < slots; t++) {
            Map<Rules.State, Node> nxt = new HashMap<>();
            for (Node node : cur.values()) {
                for (Rules.Act act : Rules.legalActions(node.state(), t, slots)) {
                    MaskOut mo = transition(model, ctx.regions(), t, act, node.state().mask());
                    Rules.State ns = Rules.nextState(node.state(), act, mo.mask());
                    double reward = act.isRest() ? 0.0 : model.q(t, act.band());
                    double nq = node.qSum + reward;
                    Node old = nxt.get(ns);
                    if (old == null || nq > old.qSum) {
                        nxt.put(ns, new Node(ns, nq, node.state(), act, mo));
                    }
                }
            }
            layers.add(nxt);
            cur = nxt;
        }

        Node best = null;
        double bestScore = -1;
        for (Node n : cur.values()) {
            double score = n.qSum * Integer.bitCount(n.state().mask());
            if (score > bestScore) { bestScore = score; best = n; }
        }
        if (best == null) throw new IllegalStateException("DP 无可行计划");

        // 回溯
        List<SlotDecision> decisions = new ArrayList<>(slots);
        Node node = best;
        for (int t = slots - 1; t >= 0; t--) {
            SlotDecision d = toDecision(ctx.now(), model, t, node.act, node.mo,
                    node.act.isRest() ? 0 : model.q(t, node.act.band()));
            decisions.add(d);
            node = layers.get(t).get(node.prev);
        }
        java.util.Collections.reverse(decisions);

        int finalMask = best.state().mask();
        return assemble(ctx, slots, decisions, initMask, finalMask, "DP 倍数感知最优");
    }

    /** 基线 1：每槽选择即时期望通联数最高的合法动作（完全无视新倍数）。 */
    public static Plan greedyQ(RadioContext ctx, int slots) {
        SlotModel model = SlotModel.build(ctx, slots);
        int initMask = ctx.initialMask();
        Rules.State s = Rules.initialState(ctx.log().currentBandFromLastQso().ordinal(), initMask);
        int mask = initMask;
        List<SlotDecision> ds = new ArrayList<>();
        for (int t = 0; t < slots; t++) {
            Rules.Act chosen = null;
            double bestQ = -1;
            for (Rules.Act act : Rules.legalActions(s, t, slots)) {
                double q = act.isRest() ? 0 : model.q(t, act.band());
                if (q > bestQ) { bestQ = q; chosen = act; }
            }
            MaskOut mo = transition(model, ctx.regions(), t, chosen, mask);
            mask = mo.mask();
            ds.add(toDecision(ctx.now(), model, t, chosen, mo, bestQ));
            s = Rules.nextState(s, chosen, mask);
        }
        return assemble(ctx, slots, ds, initMask, mask, "基线·即时速率贪心");
    }

    /** 基线 2：固定守在某个波段（规则约束下被迫休息）。 */
    public static Plan fixedBand(RadioContext ctx, int slots, Band fixed) {
        SlotModel model = SlotModel.build(ctx, slots);
        int initMask = ctx.initialMask();
        Rules.State s = Rules.initialState(ctx.log().currentBandFromLastQso().ordinal(), initMask);
        int mask = initMask;
        List<SlotDecision> ds = new ArrayList<>();
        for (int t = 0; t < slots; t++) {
            Rules.Act want = Rules.Act.onBand(fixed.ordinal());
            Rules.Act chosen = Rules.legalActions(s, t, slots).contains(want) ? want : Rules.Act.REST;
            double q = chosen.isRest() ? 0 : model.q(t, chosen.band());
            MaskOut mo = transition(model, ctx.regions(), t, chosen, mask);
            mask = mo.mask();
            ds.add(toDecision(ctx.now(), model, t, chosen, mo, q));
            s = Rules.nextState(s, chosen, mask);
        }
        return assemble(ctx, slots, ds, initMask, mask, "基线·固定 " + fixed.id());
    }

    // ------------------------------------------------------------------

    /** 槽内倍数转移：选当前命中概率最高的未取得分区，达到翻转阈值则置位。 */
    static MaskOut transition(SlotModel model, List<Region> regions, int t, Rules.Act act, int mask) {
        if (act.isRest()) return new MaskOut(mask, null, null, 0.0);
        int b = act.band();
        int rCount = regions.size();

        int bestBit = -1;
        double bestP = -1;
        int bestRhoRegion = 0;
        double bestRho = -1;
        for (int ri = 0; ri < rCount; ri++) {
            double rho = model.rho(t, b, ri);
            if (rho > bestRho) { bestRho = rho; bestRhoRegion = ri; }
            if ((mask & (1 << ri)) == 0) {
                double p = model.pBag(t, b, ri);
                if (p > bestP) { bestP = p; bestBit = ri; }
            }
        }

        if (bestBit >= 0 && bestP >= SlotModel.BAG_FLIP) {
            int newMask = mask | (1 << bestBit);
            return new MaskOut(newMask, regions.get(bestBit).id(), bestBit, round3(bestP));
        }
        String target;
        if (bestBit >= 0 && bestP >= SlotModel.MIN_FOCUS) {
            target = regions.get(bestBit).id();
        } else {
            target = regions.get(bestRhoRegion).id();
        }
        return new MaskOut(mask, target, null, bestBit >= 0 ? round3(bestP) : 0.0);
    }

    private static SlotDecision toDecision(Instant now, SlotModel model, int t,
                                           Rules.Act act, MaskOut mo, double qReward) {
        Instant start = now.plus(Duration.ofMinutes((long) t * Rules.SLOT_MINUTES));
        Instant end = start.plus(Duration.ofMinutes(Rules.SLOT_MINUTES));
        boolean rest = act.isRest();
        String bandId = rest ? "REST" : Band.values()[act.band()].id();
        double bestRho = rest ? 0 : model.bestRho(t, act.band());
        String note;
        if (rest) {
            note = "强制/安排休息（单人规则：连续值机 60 分钟后至少休息 20 分钟）";
        } else if (mo.bagBit() != null) {
            Region r = null;
            note = "主攻新倍数分区 " + mo.targetRegionId() + "（单槽命中概率 " + mo.pBag() + "，规划判定可拿下）";
        } else {
            note = "主攻 " + mo.targetRegionId() + " 方向，按传播开放度取舍";
        }
        return new SlotDecision(t, start, end, act.band(), bandId, mo.targetRegionId(),
                round2(qReward), round3(bestRho), mo.bagBit(), mo.pBag(), note);
    }

    private static Plan assemble(RadioContext ctx, int slots, List<SlotDecision> ds,
                                 int initMask, int finalMask, String source) {
        double q = ds.stream().mapToDouble(SlotDecision::expectedQ).sum();
        long opMin = ds.stream().filter(d -> !d.isRest()).count() * Rules.SLOT_MINUTES;
        long restMin = (long) slots * Rules.SLOT_MINUTES - opMin;
        int switches = 0;
        for (int i = 1; i < ds.size(); i++) {
            SlotDecision a = ds.get(i - 1);
            SlotDecision b = ds.get(i);
            if (!a.isRest() && !b.isRest() && a.bandOrdinal() != b.bandOrdinal()) switches++;
        }
        int mult = Integer.bitCount(finalMask);
        return new Plan(ctx.now(), slots, Rules.SLOT_MINUTES, initMask, List.copyOf(ds),
                round2(q), finalMask, round2(q * mult),
                mult - Integer.bitCount(initMask), opMin, restMin, switches, source);
    }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static double round3(double v) { return Math.round(v * 1000.0) / 1000.0; }
}
