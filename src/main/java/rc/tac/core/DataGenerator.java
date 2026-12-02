package rc.tac.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 合成数据生成器：生成 regions.csv / solar.csv / qso_log.csv。
 * 所有“真实数据”均为本程序编造的仿真数据，但使用固定种子/确定性公式，
 * 任何人重新生成得到完全相同的文件，便于评测复现。
 */
public final class DataGenerator {

    public static final String REGIONS_FILE = "regions.csv";
    public static final String SOLAR_FILE = "solar.csv";
    public static final String LOG_FILE = "qso_log.csv";

    /** 合成竞赛从 NOW 前 4 小时开始（与默认当前时刻配套）。 */
    public static final Duration CONTEST_ELAPSED = Duration.ofHours(4);
    /** 日志最后一条通联距“当前时刻”2 分钟（值机员正在 40m 上）。 */
    public static final Duration LAST_QSO_BEFORE_NOW = Duration.ofMinutes(2);

    private DataGenerator() {}

    /** 若数据文件缺失则生成（运行时自动调用）。 */
    public static void ensure(Path dataDir, Instant now) throws IOException {
        Files.createDirectories(dataDir);
        if (!Files.exists(dataDir.resolve(REGIONS_FILE))) writeRegions(dataDir);
        if (!Files.exists(dataDir.resolve(SOLAR_FILE))) writeSolar(dataDir, now);
        if (!Files.exists(dataDir.resolve(LOG_FILE))) writeLog(dataDir, now);
    }

    /** 强制重新生成全部数据（./run.sh gen-data）。 */
    public static void generateAll(Path dataDir, Instant now) throws IOException {
        Files.createDirectories(dataDir);
        writeRegions(dataDir);
        writeSolar(dataDir, now);
        writeLog(dataDir, now);
    }

    public static void writeRegions(Path dataDir) throws IOException {
        List<String> header = List.of("id", "name_cn", "lat", "lon", "cq_zone", "traffic_weight", "rarity", "kind");
        List<List<String>> rows = new ArrayList<>();
        Station h = TargetRegions.HOME;
        rows.add(List.of(h.callsign(), h.name(), fmt(h.lat()), fmt(h.lon()), "24", "0", "0", "HOME"));
        for (Region r : TargetRegions.ALL) {
            rows.add(List.of(r.id(), r.nameCn(), fmt(r.lat()), fmt(r.lon()),
                    String.valueOf(r.cqZone()), fmt(r.trafficWeight()), fmt(r.rarity()), "TARGET"));
        }
        Csv.write(dataDir.resolve(REGIONS_FILE), header, rows);
    }

    public static void writeSolar(Path dataDir, Instant now) throws IOException {
        Instant from = now.minus(Duration.ofHours(6));
        Instant to = now.plus(Duration.ofHours(5));
        List<String> header = List.of("time_utc", "sfi", "k_index");
        List<List<String>> rows = new ArrayList<>();
        for (Instant t = from; !t.isAfter(to); t = t.plus(Duration.ofMinutes(10))) {
            rows.add(List.of(t.toString(), fmt(SolarForecast.sfiAt(t)),
                    String.valueOf(SolarForecast.kAt(t))));
        }
        Csv.write(dataDir.resolve(SOLAR_FILE), header, rows);
    }

    public static void writeLog(Path dataDir, Instant now) throws IOException {
        Instant start = now.minus(CONTEST_ELAPSED);
        Random rnd = new Random(0x5EED_47165L);

        String[] jaCalls = {"JA1KAB", "JH2XYZ", "JR3PQR", "JE4LMN", "JJ5STU", "JK6VWX", "JL7ABC", "JM8DEF", "JO9GHI", "JP0JKL"};
        String[] seaCalls = {"9V1AAA", "HS1XYZ", "YB2KLM", "9M2ABC", "DU1PQR", "9V2DEF", "HS3KLM"};
        String[] euCalls = {"DL5ABC", "DL9XYZ", "OK1AA", "OM3AB", "HA5KLM", "SP3XYZ", "DL2QRS", "OK2DEF", "SP9ABC"};
        String[] domCalls = {"BA1AA", "BD2BB", "BG3CC", "BH4DD", "BI5EE", "BJ6FF", "BZ8GG", "BA9HH", "BD0II", "BG6KK"};
        String[] modes = {"SSB", "SSB", "SSB", "CW", "CW", "FT8"};

        List<Qso> qsos = new ArrayList<>();
        int targetCount = 148;
        for (int i = 0; i < targetCount; i++) {
            // 时间均匀分布在开场到 now-2min 之间
            long spanSeconds = CONTEST_ELAPSED.minus(LAST_QSO_BEFORE_NOW).toSeconds();
            Instant t = start.plusSeconds((long) (rnd.nextDouble() * spanSeconds));

            Band band = pickBandByTraffic(t, rnd);

            // 已取得倍数的三个方向 + 国内台；未取得的 5 个分区在日志中刻意为 0
            String regionId;
            int zone;
            String callsign;
            double pick = rnd.nextDouble();
            boolean lowBand = band.ordinal() <= Band.B80.ordinal();
            if (pick < (lowBand ? 0.34 : 0.30)) {
                regionId = "JA"; zone = 25; callsign = jaCalls[rnd.nextInt(jaCalls.length)];
            } else if (pick < (lowBand ? 0.52 : 0.46)) {
                regionId = "SEA"; zone = 26; callsign = seaCalls[rnd.nextInt(seaCalls.length)];
            } else if (pick < (lowBand ? 0.62 : 0.78)) {
                regionId = "EU"; zone = 14; callsign = euCalls[rnd.nextInt(euCalls.length)];
            } else {
                regionId = "DOM"; zone = 24; callsign = domCalls[rnd.nextInt(domCalls.length)];
            }
            String mode = modes[rnd.nextInt(modes.length)];
            qsos.add(new Qso("TMP", t, callsign, band, mode, regionId, zone, 1));
        }

        // 强制最后一条：当前时刻前 2 分钟，在 40m 与日本台通联 —— 锚定值机员当前波段
        qsos.add(new Qso("TMP", now.minus(LAST_QSO_BEFORE_NOW), "JA1KAB", Band.B40, "SSB", "JA", 25, 1));

        qsos.sort(java.util.Comparator.comparing(Qso::time));
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < qsos.size(); i++) {
            Qso q = qsos.get(i);
            rows.add(List.of(
                    String.format("Q-%04d", i + 1),
                    q.time().toString(),
                    q.callsign(),
                    q.band().id(),
                    q.mode(),
                    q.regionId(),
                    String.valueOf(q.cqZone()),
                    String.valueOf(q.points())));
        }
        Csv.write(dataDir.resolve(LOG_FILE),
                List.of("qso_id", "time_utc", "callsign", "band", "mode", "region_id", "cq_zone", "points"),
                rows);
    }

    /** 用与规划器一致的活跃度模型按权重抽波段，保证日志波段分布合理。 */
    private static Band pickBandByTraffic(Instant t, Random rnd) {
        double[] w = new double[Band.values().length];
        double sum = 0;
        int hour = java.time.ZonedDateTime.ofInstant(t, java.time.ZoneOffset.UTC).getHour();
        for (Band b : Band.values()) {
            double d = Math.min(Math.abs(hour - b.peakHourUtc()), 24 - Math.abs(hour - b.peakHourUtc()));
            double gauss = Math.exp(-(d * d) / (2 * b.trafficSigmaHours() * b.trafficSigmaHours()));
            double traffic = 0.45 + 0.55 * gauss;
            w[b.ordinal()] = b.rateCeilPerHour() * traffic;
            sum += w[b.ordinal()];
        }
        double x = rnd.nextDouble() * sum;
        for (int i = 0; i < w.length; i++) {
            x -= w[i];
            if (x <= 0) return Band.values()[i];
        }
        return Band.B40;
    }

    private static String fmt(double d) {
        return String.format(java.util.Locale.ROOT, "%.4f", d);
    }
}
