package rc.tac.core;

/** 本方/对方台站的地理坐标。 */
public record Station(String callsign, String name, double lat, double lon) {
}
