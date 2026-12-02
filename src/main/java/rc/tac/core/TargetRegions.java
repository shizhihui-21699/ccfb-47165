package rc.tac.core;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 俱乐部机房（本方台站）与仿真中的 8 个倍数分区目标。 */
public final class TargetRegions {

    /** 俱乐部机房：北京（合成设定，呼号 B7HQ 为虚构）。 */
    public static final Station HOME = new Station("B7HQ", "北京·俱乐部机房", 39.9042, 116.4074);

    /**
     * 倍数分区列表。列表下标即 DP 掩码的 bit 位（mask bit i 对应 ALL.get(i)）。
     * 其中 z14(EU)、z25(JA)、z26(SEA) 已在开场后的日志中取得；
     * z3/z5/z11/z15/z28 尚未取得，是未来 4 小时的新倍数机会。
     */
    public static final List<Region> ALL = List.of(
            new Region("NAW", "北美西岸·洛杉矶", 34.0522, -118.2437, 3, 1.00, 0.85),
            new Region("NAE", "北美东岸·纽约", 40.7128, -74.0060, 5, 1.20, 0.70),
            new Region("SA",  "南美·圣保罗",   -23.5505, -46.6333, 11, 0.50, 0.95),
            new Region("EU",  "中欧·法兰克福",  50.1109,   8.6821, 14, 1.30, 0.35),
            new Region("UK",  "英国·伦敦",      51.5074,  -0.1278, 15, 0.90, 0.60),
            new Region("JA",  "日本·东京",      35.6762, 139.6503, 25, 1.20, 0.25),
            new Region("SEA", "东南亚·新加坡",    1.3521, 103.8198, 26, 0.70, 0.45),
            new Region("OC",  "大洋洲·悉尼",   -33.8688, 151.2093, 28, 0.60, 0.90)
    );

    private static final Map<String, Region> BY_ID = new LinkedHashMap<>();
    private static final Map<Integer, Integer> ZONE_TO_BIT = new LinkedHashMap<>();
    static {
        for (int i = 0; i < ALL.size(); i++) {
            Region r = ALL.get(i);
            BY_ID.put(r.id(), r);
            ZONE_TO_BIT.put(r.cqZone(), i);
        }
    }

    private TargetRegions() {}

    public static Region byId(String id) {
        Region r = BY_ID.get(id);
        if (r == null) throw new IllegalArgumentException("未知地区: " + id);
        return r;
    }

    public static Map<String, Region> byIdMap() {
        return BY_ID;
    }

    /** 分区编号 -> 掩码 bit；非目标分区返回 -1。 */
    public static int bitOfZone(int cqZone) {
        Integer b = ZONE_TO_BIT.get(cqZone);
        return b == null ? -1 : b;
    }

    /** 初始已取得倍数掩码：由日志中出现过的目标分区决定（使用标准 8 分区顺序）。 */
    public static int maskFromWorkedZones(java.util.Set<Integer> workedZones) {
        return maskFromWorkedZones(workedZones, ALL);
    }

    /** 按给定地区列表顺序（即掩码 bit 位序）计算掩码。 */
    public static int maskFromWorkedZones(java.util.Set<Integer> workedZones, List<Region> regions) {
        int mask = 0;
        for (int bit = 0; bit < regions.size(); bit++) {
            if (workedZones.contains(regions.get(bit).cqZone())) mask |= (1 << bit);
        }
        return mask;
    }
}
