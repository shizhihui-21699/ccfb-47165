package rc.tac.plan;

import java.time.Instant;

/** 一个 5 分钟调度槽的决策。 */
public record SlotDecision(
        int t,
        Instant start,
        Instant end,
        int bandOrdinal,      // -1 表示休息
        String bandId,        // "20m" 或 "REST"
        String targetRegionId,// 建议主攻地区（倍数机会或最佳通联方向）
        double expectedQ,     // 本槽期望通联数
        double bestRho,       // 本波段本槽最佳路径开放概率
        Integer bagBit,       // 规划模型判定本槽可拿下的倍数掩码 bit（可空）
        double pBag,          // 该倍数命中概率
        String note) {

    public boolean isRest() { return bandOrdinal < 0; }
}
