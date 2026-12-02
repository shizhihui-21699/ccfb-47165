package rc.tac.core;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** 太阳数据时间表（SFI / K 指数），支持按时刻线性插值。 */
public final class SolarData {

    public record Point(Instant time, double sfi, int k) {}

    private final List<Point> points;

    public SolarData(List<Point> points) {
        this.points = new ArrayList<>(points);
        this.points.sort((a, b) -> a.time().compareTo(b.time()));
    }

    public List<Point> points() { return points; }

    public double sfiAt(Instant t) {
        if (points.isEmpty()) return SolarForecast.sfiAt(t);
        if (!t.isAfter(points.get(0).time())) return points.get(0).sfi();
        Point last = points.get(points.size() - 1);
        if (!t.isBefore(last.time())) return last.sfi();
        for (int i = 0; i < points.size() - 1; i++) {
            Point a = points.get(i);
            Point b = points.get(i + 1);
            if (!t.isBefore(a.time()) && !t.isAfter(b.time())) {
                double f = (double) (t.toEpochMilli() - a.time().toEpochMilli())
                        / (b.time().toEpochMilli() - a.time().toEpochMilli());
                return a.sfi() + (b.sfi() - a.sfi()) * f;
            }
        }
        return last.sfi();
    }

    public int kAt(Instant t) {
        if (points.isEmpty()) return SolarForecast.kAt(t);
        // K 指数按最近整点/观测点取值
        Point best = points.get(0);
        long bestDiff = Long.MAX_VALUE;
        for (Point p : points) {
            long d = Math.abs(p.time().toEpochMilli() - t.toEpochMilli());
            if (d < bestDiff) { bestDiff = d; best = p; }
        }
        return best.k();
    }

    public Instant firstTime() { return points.get(0).time(); }
    public Instant lastTime() { return points.get(points.size() - 1).time(); }

    /** 用确定性预报公式生成一张 10 分钟间隔的表。 */
    public static SolarData generated(Instant from, Instant to, java.time.Duration step) {
        List<Point> ps = new ArrayList<>();
        for (Instant t = from; !t.isAfter(to); t = t.plus(step)) {
            ps.add(new Point(t, SolarForecast.sfiAt(t), SolarForecast.kAt(t)));
        }
        return new SolarData(ps);
    }
}
