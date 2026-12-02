package rc.tac.core;

import rc.tac.prop.PropagationEngine;

import java.time.Instant;
import java.util.List;

/** 一次战术决策所用的全部只读上下文。 */
public record RadioContext(
        Station home,
        List<Region> regions,
        SolarData solar,
        LogBook log,
        PropagationEngine engine,
        Instant now) {

    /** 目标分区 -> 掩码 bit（按 regions 顺序）。 */
    public int initialMask() {
        return TargetRegions.maskFromWorkedZones(log.workedZones(), regions);
    }
}
