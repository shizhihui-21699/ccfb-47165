package rc.tac.core;

/**
 * 竞赛常用 HF 波段。频率取各波段常用呼叫频率附近的仿真中心值（MHz）。
 * rateCeil 是该波段在传播良好、竞赛繁忙时，一个熟练台每 5 分钟槽的
 * 期望通联数上限（用于流量模型，数据为仿真设定）。
 */
public enum Band {
    B160("160m", "160米", 1.850, 16),
    B80("80m", "80米", 3.600, 26),
    B40("40m", "40米", 7.100, 34),
    B20("20m", "20米", 14.100, 30),
    B15("15m", "15米", 21.100, 20),
    B10("10m", "10米", 28.100, 12);

    private final String id;
    private final String nameCn;
    private final double freqMhz;
    private final double rateCeilPerHour;

    Band(String id, String nameCn, double freqMhz, double rateCeilPerHour) {
        this.id = id;
        this.nameCn = nameCn;
        this.freqMhz = freqMhz;
        this.rateCeilPerHour = rateCeilPerHour;
    }

    public String id() { return id; }
    public String nameCn() { return nameCn; }
    public double freqMhz() { return freqMhz; }
    public double rateCeilPerHour() { return rateCeilPerHour; }

    /** 容错解析："20m" / "20" / "14.1" / "20米" 都能识别。 */
    public static Band byId(String text) {
        if (text == null) throw new IllegalArgumentException("波段为空");
        String t = text.trim().toLowerCase().replace("米", "m");
        for (Band b : values()) {
            if (t.equals(b.id) || t.equals(b.id.replace("m", "")) || t.equals(b.nameCn)) return b;
        }
        // 按频率匹配
        try {
            double f = Double.parseDouble(t.replace("mhz", "").replace("mhz", "").trim());
            Band best = null;
            double bestDiff = Double.MAX_VALUE;
            for (Band b : values()) {
                double d = Math.abs(b.freqMhz - f);
                if (d < bestDiff) { bestDiff = d; best = b; }
            }
            if (bestDiff < 2.0) return best;
        } catch (NumberFormatException ignored) {
            // 落到下面异常
        }
        throw new IllegalArgumentException("未知波段: " + text);
    }

    /** 该波段的 UTC 小时流量曲线峰值时刻（仿真竞赛活跃度模型）。 */
    public int peakHourUtc() {
        return switch (this) {
            case B160 -> 22;
            case B80 -> 20;
            case B40 -> 13;
            case B20 -> 13;
            case B15 -> 14;
            case B10 -> 15;
        };
    }

    /** 流量曲线宽度（小时，高斯 sigma）。 */
    public double trafficSigmaHours() {
        return switch (this) {
            case B160, B80 -> 6.0;
            case B40 -> 7.0;
            default -> 4.5;
        };
    }
}
