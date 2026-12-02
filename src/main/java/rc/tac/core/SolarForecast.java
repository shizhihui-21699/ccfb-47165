package rc.tac.core;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/**
 * 合成太阳活动预报：10.7cm 太阳通量 SFI 与 K 指数的确定性时间序列。
 * 数据完全为仿真编造（机房无互联网，无法取真实预报），但变化形态参考
 * 太阳活动高年的典型区间（SFI 120~160，K 2~4）。
 */
public final class SolarForecast {

    /** 仿真竞赛的“当前时刻”（UTC）：北京 17:00 傍晚，未来 4 小时横跨
     *  午后→入夜、欧洲午后、北美凌晨→早晨与太平洋晨昏，波段窗口变化丰富。
     *  所有合成数据围绕它锚定。 */
    public static final Instant DEFAULT_NOW = Instant.parse("2026-12-05T09:00:00Z");

    private SolarForecast() {}

    /** 以默认锚点时刻为第 0 点的 SFI 曲线（线性+周期+确定性微噪声）。 */
    public static double sfiAt(Instant t) {
        double hours = Duration.between(DEFAULT_NOW, t).toSeconds() / 3600.0;
        double base = 138.0
                + 7.0 * Math.sin(hours / 3.1)
                + 3.2 * Math.sin(hours / 1.15 + 1.7)
                + 1.6 * pseudoNoise((int) Math.round(hours * 6));
        return clamp(base, 105, 175);
    }

    /** K 指数（地磁扰动），整数 1..5，缓慢变化。 */
    public static int kAt(Instant t) {
        double hours = Duration.between(DEFAULT_NOW, t).toSeconds() / 3600.0;
        int idx = (int) Math.floor(hours * 2);
        int k = 2 + (int) (pseudoNoise(idx) * 1.6) + (Math.sin(hours * 0.7) > 0.55 ? 1 : 0);
        return Math.max(1, Math.min(5, k));
    }

    /** 确定性伪噪声 [-1,1]，不使用随机种子，保证每次运行数据一致。 */
    static double pseudoNoise(int i) {
        double x = Math.sin(i * 12.9898 + 78.233) * 43758.5453;
        return (x - Math.floor(x)) * 2.0 - 1.0;
    }

    static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** 供数据生成器使用的 UTC 时间标签。 */
    public static String utcLabel(Instant t) {
        return ZonedDateTime.ofInstant(t, ZoneOffset.UTC).toLocalDateTime()
                .toString().replace('T', ' ');
    }
}
