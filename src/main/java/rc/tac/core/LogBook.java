package rc.tac.core;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 竞赛日志：合成通联记录的内存索引，供日志查询工具使用。 */
public final class LogBook {

    private final List<Qso> qsos;

    public LogBook(List<Qso> qsos) {
        this.qsos = new ArrayList<>(qsos);
        this.qsos.sort(Comparator.comparing(Qso::time));
    }

    public List<Qso> all() { return qsos; }

    public int size() { return qsos.size(); }

    public Qso last() {
        return qsos.isEmpty() ? null : qsos.get(qsos.size() - 1);
    }

    /** 日志中出现过的全部竞赛分区编号。 */
    public Set<Integer> workedZones() {
        return qsos.stream().map(Qso::cqZone).collect(Collectors.toSet());
    }

    /** 目标倍数掩码（初始已取得的分区）。 */
    public int initialMask() {
        return TargetRegions.maskFromWorkedZones(workedZones());
    }

    /** 每个分区的通联数与涉及波段。 */
    public Map<Integer, ZoneStat> zoneStats() {
        Map<Integer, ZoneStat> map = new LinkedHashMap<>();
        for (Qso q : qsos) {
            ZoneStat st = map.computeIfAbsent(q.cqZone(), ZoneStat::new);
            st.count++;
            if (!st.bands.contains(q.band())) st.bands.add(q.band());
        }
        return map;
    }

    /** 每个分区的通联数与涉及波段（可变累加器）。 */
    public static final class ZoneStat {
        public final int zone;
        public int count;
        public final List<Band> bands = new ArrayList<>();

        ZoneStat(int zone) { this.zone = zone; }

        public int zone() { return zone; }
        public int count() { return count; }
        public List<Band> bands() { return bands; }
    }

    /** 以 now 为基准、最近 since 时长内各波段通联数。 */
    public Map<Band, Integer> bandCountsSince(Instant now, Duration since) {
        Instant from = now.minus(since);
        Map<Band, Integer> counts = new LinkedHashMap<>();
        for (Band b : Band.values()) counts.put(b, 0);
        for (Qso q : qsos) {
            if (!q.time().isBefore(from) && !q.time().isAfter(now)) {
                counts.merge(q.band(), 1, Integer::sum);
            }
        }
        return counts;
    }

    public List<Qso> recent(int n) {
        int from = Math.max(0, qsos.size() - n);
        return new ArrayList<>(qsos.subList(from, qsos.size()));
    }

    public List<Qso> query(Band band, String regionId, int limit) {
        return qsos.stream()
                .filter(q -> band == null || q.band() == band)
                .filter(q -> regionId == null || regionId.equals(q.regionId()))
                .limit(limit <= 0 ? Integer.MAX_VALUE : limit)
                .collect(Collectors.toList());
    }

    /** 日志里最后一条通联所在波段（用于规划器初始状态）。 */
    public Band currentBandFromLastQso() {
        Qso last = last();
        return last == null ? Band.B40 : last.band();
    }
}
