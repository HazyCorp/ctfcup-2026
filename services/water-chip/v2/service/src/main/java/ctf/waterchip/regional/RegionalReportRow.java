package ctf.waterchip.regional;

public record RegionalReportRow(
        String stationName,
        String chipSerial,
        String settlement,
        String comment,
        double turbidity
) {
}
