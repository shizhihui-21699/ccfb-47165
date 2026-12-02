package rc.tac.core;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 从 data/ 目录加载合成数据；若太阳表不覆盖规划窗口则用确定性公式在内存补表。 */
public final class SimData {

    public final Station home;
    public final List<Region> regions;
    public final SolarData solar;
    public final LogBook log;

    private SimData(Station home, List<Region> regions, SolarData solar, LogBook log) {
        this.home = home;
        this.regions = regions;
        this.solar = solar;
        this.log = log;
    }

    public static SimData load(Path dataDir, Instant now) throws IOException {
        DataGenerator.ensure(dataDir, now);

        // regions.csv
        List<String[]> rrows = Csv.read(dataDir.resolve(DataGenerator.REGIONS_FILE));
        Map<String, Integer> rhead = headerIndex(rrows.get(0));
        Station home = TargetRegions.HOME;
        List<Region> regions = new ArrayList<>();
        for (int i = 1; i < rrows.size(); i++) {
            String[] r = rrows.get(i);
            String kind = get(r, rhead, "kind");
            if ("HOME".equals(kind)) {
                home = new Station(get(r, rhead, "id"), get(r, rhead, "name_cn"),
                        Double.parseDouble(get(r, rhead, "lat")), Double.parseDouble(get(r, rhead, "lon")));
            } else {
                regions.add(new Region(
                        get(r, rhead, "id"), get(r, rhead, "name_cn"),
                        Double.parseDouble(get(r, rhead, "lat")), Double.parseDouble(get(r, rhead, "lon")),
                        Integer.parseInt(get(r, rhead, "cq_zone")),
                        Double.parseDouble(get(r, rhead, "traffic_weight")),
                        Double.parseDouble(get(r, rhead, "rarity"))));
            }
        }
        // 始终以代码中的标准 8 分区顺序作为掩码位序（CSV 由同一常量生成）
        if (regions.size() != TargetRegions.ALL.size()) regions = new ArrayList<>(TargetRegions.ALL);

        // solar.csv
        List<String[]> srows = Csv.read(dataDir.resolve(DataGenerator.SOLAR_FILE));
        Map<String, Integer> shead = headerIndex(srows.get(0));
        List<SolarData.Point> points = new ArrayList<>();
        for (int i = 1; i < srows.size(); i++) {
            String[] r = srows.get(i);
            points.add(new SolarData.Point(
                    Instant.parse(get(r, shead, "time_utc")),
                    Double.parseDouble(get(r, shead, "sfi")),
                    Integer.parseInt(get(r, shead, "k_index"))));
        }
        SolarData solar = new SolarData(points);
        Instant horizonEnd = now.plus(Duration.ofHours(4));
        if (now.isBefore(solar.firstTime()) || horizonEnd.isAfter(solar.lastTime())) {
            solar = SolarData.generated(now.minus(Duration.ofHours(2)), now.plus(Duration.ofHours(5)),
                    Duration.ofMinutes(10));
        }

        // qso_log.csv
        List<String[]> lrows = Csv.read(dataDir.resolve(DataGenerator.LOG_FILE));
        Map<String, Integer> lhead = headerIndex(lrows.get(0));
        List<Qso> qsos = new ArrayList<>();
        for (int i = 1; i < lrows.size(); i++) {
            String[] r = lrows.get(i);
            qsos.add(new Qso(
                    get(r, lhead, "qso_id"),
                    Instant.parse(get(r, lhead, "time_utc")),
                    get(r, lhead, "callsign"),
                    Band.byId(get(r, lhead, "band")),
                    get(r, lhead, "mode"),
                    get(r, lhead, "region_id"),
                    Integer.parseInt(get(r, lhead, "cq_zone")),
                    Integer.parseInt(get(r, lhead, "points"))));
        }
        LogBook log = new LogBook(qsos);

        return new SimData(home, regions, solar, log);
    }

    private static Map<String, Integer> headerIndex(String[] header) {
        Map<String, Integer> idx = new HashMap<>();
        for (int i = 0; i < header.length; i++) idx.put(header[i].trim(), i);
        return idx;
    }

    private static String get(String[] row, Map<String, Integer> head, String col) {
        Integer i = head.get(col);
        if (i == null || i >= row.length) throw new IllegalArgumentException("CSV 缺少列 " + col);
        return row[i].trim();
    }
}
