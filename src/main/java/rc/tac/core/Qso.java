package rc.tac.core;

import java.time.Instant;

/**
 * 一条竞赛通联记录（合成日志）。
 *
 * @param id       记录号
 * @param time     通联时间（UTC）
 * @param callsign 对方呼号（虚构）
 * @param band     波段
 * @param mode     模式 SSB/CW/FT8
 * @param regionId 对应目标地区（国内台为 DOM）
 * @param cqZone   对方所在竞赛分区
 * @param points   本仿真规则下的通联分（每条 1 分）
 */
public record Qso(
        String id,
        Instant time,
        String callsign,
        Band band,
        String mode,
        String regionId,
        int cqZone,
        int points) {
}
