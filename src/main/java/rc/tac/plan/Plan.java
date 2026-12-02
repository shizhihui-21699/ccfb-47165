package rc.tac.plan;

import java.time.Instant;
import java.util.List;

/** 一份完整的换波段/休息计划。 */
public record Plan(
        Instant now,
        int slots,
        int slotMinutes,
        int initialMask,
        List<SlotDecision> decisions,
        double expectedQ,        // 规划模型下的期望通联总数（各槽速率之和）
        int finalMask,           // 规划确定性倍数转移后的掩码
        double plannedScore,     // expectedQ * popcount(finalMask)
        int newMultipliers,
        long opMinutes,
        long restMinutes,
        int switchCount,
        String source) {

    /** 0-based 第一槽决策（“现在该去哪个波段”的规划答案）。 */
    public SlotDecision first() {
        return decisions.get(0);
    }
}
