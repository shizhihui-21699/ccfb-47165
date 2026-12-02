package rc.tac.prop;

/**
 * 单条“波段 × 地区 × 时刻”路径的传播评估结果（全部为仿真模型输出）。
 */
public record PathAssessment(
        String bandId,
        double freqMhz,
        String regionId,
        String regionNameCn,
        int cqZone,
        double distanceKm,
        double sfi,
        int kIndex,
        double foF2Mhz,
        double obliquityFactor,
        double mufMhz,
        double lufMhz,
        double elevHomeDeg,
        double elevRemoteDeg,
        double elevMidDeg,
        String lightHome,
        String lightRemote,
        String lightMid,
        double terminatorFactor,
        boolean nearTerminator,
        boolean crossesTerminator,
        double mufFactor,
        double lufFactor,
        double lightAffinity,
        double lengthFactor,
        double geomagFactor,
        double rho,
        String verdict,
        String reason) {

    /** 给工具/报告用的精简判定等级。 */
    public String openLevel() {
        if (rho >= 0.72) return "GOOD";
        if (rho >= 0.52) return "USABLE";
        if (rho >= 0.32) return "MARGINAL";
        return "CLOSED";
    }
}
