package rc.tac.prop;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/**
 * 简化太阳位置/晨昏线计算（NOAA 太阳方位算法的精简版）。
 * 用于判断路径两端与反射点是白天、晨昏蒙影还是黑夜，
 * 以及距晨昏线（太阳高度角 0°）的远近。
 */
public final class SolarGeometry {

    private SolarGeometry() {}

    /** 太阳高度角（度）：正值在地平线上，0 即晨昏线，负值为夜。 */
    public static double elevationDeg(double latDeg, double lonDeg, Instant t) {
        ZonedDateTime z = ZonedDateTime.ofInstant(t, ZoneOffset.UTC);
        int dayOfYear = z.getDayOfYear();
        double hourUtc = z.getHour() + z.getMinute() / 60.0 + z.getSecond() / 3600.0;

        // 年角 γ（弧度）
        double gamma = 2 * Math.PI / 365.0 * (dayOfYear - 1 + (hourUtc - 12) / 24.0);

        // 均时差（分钟）
        double eqTime = 229.18 * (0.000075
                + 0.001868 * Math.cos(gamma)
                - 0.032077 * Math.sin(gamma)
                - 0.014615 * Math.cos(2 * gamma)
                - 0.040849 * Math.sin(2 * gamma));

        // 太阳赤纬（弧度，多项式近似）
        double decl = 0.006918
                - 0.399912 * Math.cos(gamma) + 0.070257 * Math.sin(gamma)
                - 0.006758 * Math.cos(2 * gamma) + 0.000907 * Math.sin(2 * gamma)
                - 0.002697 * Math.cos(3 * gamma) + 0.001480 * Math.sin(3 * gamma);

        // 真太阳时（分钟）与时角（度）
        double trueSolarTimeMin = hourUtc * 60 + eqTime + 4.0 * lonDeg;
        double hourAngleDeg = trueSolarTimeMin / 4.0 - 180.0;

        double phi = Math.toRadians(latDeg);
        double h = Math.toRadians(hourAngleDeg);
        double cosZenith = Math.sin(phi) * Math.sin(decl)
                + Math.cos(phi) * Math.cos(decl) * Math.cos(h);
        cosZenith = Math.max(-1, Math.min(1, cosZenith));
        return Math.toDegrees(Math.asin(cosZenith));
    }

    /** 光照分类。 */
    public static String lightClass(double elevDeg) {
        if (elevDeg > 0) return "DAY";
        if (elevDeg > -6) return "CIVIL_TWILIGHT";   // 民用晨昏蒙影
        if (elevDeg > -12) return "NAUTICAL_TWILIGHT";
        return "NIGHT";
    }

    public static String lightClassCn(double elevDeg) {
        return switch (lightClass(elevDeg)) {
            case "DAY" -> "白天";
            case "CIVIL_TWILIGHT" -> "晨昏线附近";
            case "NAUTICAL_TWILIGHT" -> "朦胧夜";
            default -> "黑夜";
        };
    }

    /**
     * 晨昏线邻近度 0..1：太阳高度角越接近 0 越大，7° 尺度衰减。
     * 灰线（gray line）传播对低波段有显著增强。
     */
    public static double terminatorFactor(double elevDeg) {
        return Math.exp(-(elevDeg * elevDeg) / (2 * 7.0 * 7.0));
    }

    /** 是否处于灰线窗口（|太阳高度角| < 6°）。 */
    public static boolean nearGrayline(double elevDeg) {
        return Math.abs(elevDeg) < 6.0;
    }
}
