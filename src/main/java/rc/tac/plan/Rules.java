package rc.tac.plan;

/**
 * 竞赛规则与调度状态机（时间粒度 5 分钟）。
 *
 * 规则（本仿真竞赛设定，与题述一致）：
 * <ul>
 *   <li>换波段后至少停留 10 分钟 = 同一波段至少连续占用 {@value #DWELL_SLOTS} 个 5 分钟槽；
 *       因此在一个槽内不切换，且刚切入新波段后的第一个槽结束前不允许再切；</li>
 *   <li>单人类别：连续值机最多 60 分钟 = {@value #MAX_OP_STREAK} 个槽；
 *       之后必须休息至少 20 分钟 = {@value #MIN_REST_SLOTS} 个连续休息槽
 *       （休息期间不发射、不计通联）。</li>
 * </ul>
 */
public final class Rules {

    public static final int SLOT_MINUTES = 5;
    public static final int DWELL_SLOTS = 10 / SLOT_MINUTES;     // 2
    public static final int MAX_OP_STREAK = 60 / SLOT_MINUTES;   // 12
    public static final int MIN_REST_SLOTS = 20 / SLOT_MINUTES; // 4
    public static final int REST_BAND = -1;

    private Rules() {}

    /**
     * DP 状态（每个槽边界）。
     *
     * @param band     上一槽波段 ordinal；{@link #REST_BAND} 表示休息
     * @param run      当前波段已连续占用的槽数（截断到 {@link #DWELL_SLOTS}）；休息时 0
     * @param streak   当前连续值机槽数（跨波段累计，截断到 {@link #MAX_OP_STREAK}）；休息时 0
     * @param restRun  当前连续休息槽数（截断到 {@link #MIN_REST_SLOTS}）；值机时 0
     * @param mask     已取得倍数分区掩码（bit i 对应 regions.get(i)）
     */
    public record State(int band, int run, int streak, int restRun, int mask) {}

    /** 一个槽的动作：在某波段值机，或休息。 */
    public record Act(int band) {
        public static final Act REST = new Act(REST_BAND);
        public static Act onBand(int bandOrdinal) { return new Act(bandOrdinal); }
        public boolean isRest() { return band == REST_BAND; }
    }

    /** 初始状态：当前已在日志最后通联波段上停留了足够久（满足换频驻留），
     *  已连续值机约 15 分钟（3 槽）。 */
    public static State initialState(int currentBandOrdinal, int mask) {
        return new State(currentBandOrdinal, DWELL_SLOTS, 3, 0, mask);
    }

    /** 列出从给定状态、第 t 槽（共 slots 槽）出发本槽所有合法动作。 */
    public static java.util.List<Act> legalActions(State s, int t, int slots) {
        java.util.List<Act> acts = new java.util.ArrayList<>();
        int bandCount = rc.tac.core.Band.values().length;

        // 休息：休息中可继续休息；值机中只有当前波段已连续停留满 10 分钟（run>=2）
        // 才允许转休息——否则上一次换波段的 10 分钟驻留会被休息打断。
        if (s.band() == REST_BAND || s.run() >= DWELL_SLOTS) {
            acts.add(Act.REST);
        }

        for (int b = 0; b < bandCount; b++) {
            if (s.band() == REST_BAND) {
                // 正在休息：必须休满 20 分钟才能重新上机；新波段要在时域内完成驻留
                if (s.restRun() >= MIN_REST_SLOTS && t < slots - 1) {
                    acts.add(Act.onBand(b));
                }
            } else {
                // 正在值机：连续 60 分钟后必须休息
                if (s.streak() >= MAX_OP_STREAK) continue;
                boolean switching = (b != s.band());
                // 换波段：原波段必须已停留至少 10 分钟
                if (switching && s.run() < DWELL_SLOTS) continue;
                // 切换到不同波段时，新波段要在规划时域内完成至少 10 分钟驻留
                if (switching && t >= slots - 1) continue;
                // 若本槽切换会使连续值机达到 60 分钟上限，则下一槽被迫休息，
                // 新波段无法凑满 10 分钟——该切换在可行计划中禁止。
                if (switching && s.streak() >= MAX_OP_STREAK - 1) continue;
                acts.add(Act.onBand(b));
            }
        }
        return acts;
    }

    /** 应用动作得到下一槽边界状态（mask 由规划器的倍数转移决定后传入）。 */
    public static State nextState(State s, Act a, int newMask) {
        if (a.isRest()) {
            int restRun = (s.band() == REST_BAND) ? Math.min(MIN_REST_SLOTS, s.restRun() + 1) : 1;
            return new State(REST_BAND, 0, 0, restRun, newMask);
        }
        int b = a.band();
        int run;
        int streak;
        if (s.band() == REST_BAND) {
            run = 1;                       // 切入新波段，驻留计时从 1 开始
            streak = 1;                    // 休息后连续值机重新计
        } else {
            run = (b == s.band()) ? Math.min(DWELL_SLOTS, s.run() + 1) : 1;
            streak = Math.min(MAX_OP_STREAK, s.streak() + 1);
        }
        return new State(b, run, streak, 0, newMask);
    }
}
