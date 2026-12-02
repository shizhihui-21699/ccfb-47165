package rc.tac.prop;

/** 大圆距离与大圆中点。 */
public final class Geo {

    public static final double EARTH_RADIUS_KM = 6371.0088;

    private Geo() {}

    /** Haversine 大圆距离（公里）。 */
    public static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1);
        double p2 = Math.toRadians(lat2);
        double dp = Math.toRadians(lat2 - lat1);
        double dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    /**
     * 大圆路径中点（球面线性插值 0.5），返回 [lat, lon]。
     * 电离层反射点近似取路径中点。
     */
    public static double[] greatCircleMidpoint(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), l1 = Math.toRadians(lon1);
        double p2 = Math.toRadians(lat2), l2 = Math.toRadians(lon2);
        double x1 = Math.cos(p1) * Math.cos(l1), y1 = Math.cos(p1) * Math.sin(l1), z1 = Math.sin(p1);
        double x2 = Math.cos(p2) * Math.cos(l2), y2 = Math.cos(p2) * Math.sin(l2), z2 = Math.sin(p2);
        double x = x1 + x2, y = y1 + y2, z = z1 + z2;
        double lon = Math.atan2(y, x);
        double hyp = Math.sqrt(x * x + y * y);
        double lat = Math.atan2(z, hyp);
        return new double[]{Math.toDegrees(lat), Math.toDegrees(lon)};
    }
}
