package rc.tac.plan;

import rc.tac.core.Band;
import rc.tac.core.RadioContext;

import java.util.ArrayList;
import java.util.List;

/**
 * 对生成的计划做硬约束校验：槽位连续、10 分钟换频驻留、
 * 60 分钟连续值机上限、休息块至少 20 分钟（末尾未完成的休息块除外）。
 */
public final class PlanValidator {

    private PlanValidator() {}

    public static List<String> validate(RadioContext ctx, Plan plan) {
        List<String> errors = new ArrayList<>();
        List<SlotDecision> ds = plan.decisions();

        if (ds.size() != plan.slots()) {
            errors.add("槽位数不符: " + ds.size() + " != " + plan.slots());
        }
        for (int t = 0; t < ds.size(); t++) {
            SlotDecision d = ds.get(t);
            if (d.t() != t) errors.add("槽序号不连续 at " + t);
            if (t > 0) {
                SlotDecision p = ds.get(t - 1);
                if (!d.start().equals(p.end())) errors.add("槽时间不连续 at " + t);
            }
        }

        // 用规则状态机重放，确认每个动作合法
        int initMask = plan.initialMask();
        Rules.State s = Rules.initialState(ctx.log().currentBandFromLastQso().ordinal(), initMask);
        for (int t = 0; t < ds.size(); t++) {
            SlotDecision d = ds.get(t);
            Rules.Act act = new Rules.Act(d.bandOrdinal());
            if (!Rules.legalActions(s, t, ds.size()).contains(act)) {
                errors.add("槽 " + d.t() + "（" + d.start() + "）动作非法: " + d.bandId()
                        + "，当前状态 band=" + s.band() + " run=" + s.run()
                        + " streak=" + s.streak() + " restRun=" + s.restRun());
            }
            s = Rules.nextState(s, act, s.mask()); // 掩码不影响物理合法性
        }

        // 显式检查波段连续段长度（计划内的首个波段可能继承计划前的驻留时间）
        int initBand = ctx.log().currentBandFromLastQso().ordinal();
        int i = 0;
        while (i < ds.size()) {
            int b = ds.get(i).bandOrdinal();
            int j = i;
            while (j < ds.size() && ds.get(j).bandOrdinal() == b) j++;
            int len = j - i;
            if (b >= 0) {
                boolean isFirstRunAndInitialBand = (i == 0 && b == initBand);
                int required = isFirstRunAndInitialBand ? 1 : Rules.DWELL_SLOTS;
                if (len < required) {
                    errors.add("波段 " + Band.values()[b].id() + " 在槽 " + i + " 起仅停留 "
                            + (len * Rules.SLOT_MINUTES) + " 分钟，短于 10 分钟要求");
                }
            } else {
                // 休息块：若后面还有值机，则该休息块必须 >= 20 分钟
                if (j < ds.size() && len < Rules.MIN_REST_SLOTS) {
                    errors.add("休息块在槽 " + i + " 仅 " + (len * Rules.SLOT_MINUTES)
                            + " 分钟，短于强制 20 分钟");
                }
            }
            i = j;
        }
        return errors;
    }

    public static boolean isValid(RadioContext ctx, Plan plan) {
        return validate(ctx, plan).isEmpty();
    }
}
