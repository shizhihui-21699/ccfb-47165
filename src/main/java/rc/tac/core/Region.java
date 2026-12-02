package rc.tac.core;

/**
 * 目标地区（一个竞赛倍数分区对应的典型地理路径端点）。
 *
 * @param id            地区标识，如 UK / NAE
 * @param nameCn        中文名
 * @param lat           典型台站纬度
 * @param lon           典型台站经度
 * @param cqZone        仿真竞赛使用的分区编号（倍数实体；编号为仿真简化设定）
 * @param trafficWeight 该地区竞赛活跃度权重（影响波段总期望速率）
 * @param rarity        稀有度 0..1（越稀有的分区，单次命中概率越低、战略价值越高）
 */
public record Region(
        String id,
        String nameCn,
        double lat,
        double lon,
        int cqZone,
        double trafficWeight,
        double rarity) {
}
