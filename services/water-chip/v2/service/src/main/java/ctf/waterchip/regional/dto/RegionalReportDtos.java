package ctf.waterchip.regional.dto;

import java.time.OffsetDateTime;
import java.util.List;

import ctf.waterchip.regional.RegionalReport;
import ctf.waterchip.regional.RegionalReportRow;

public final class RegionalReportDtos {

    private RegionalReportDtos() {
    }

    public record Summary(
            long id,
            long sourceStationId,
            String region,
            OffsetDateTime createdAt
    ) {

        public static Summary from(RegionalReport report) {
            return new Summary(report.id(), report.sourceStationId(), report.region(),
                    report.createdAt());
        }
    }

    public record SummaryList(List<Summary> reports) {
    }

    public record Row(
            String stationName,
            String chipSerial,
            String settlement,
            String comment,
            double turbidity
    ) {

        public static Row from(RegionalReportRow row) {
            return new Row(row.stationName(), row.chipSerial(), row.settlement(), row.comment(),
                    row.turbidity());
        }
    }

    public record FullReport(
            long id,
            long sourceStationId,
            String region,
            List<Row> rows,
            OffsetDateTime createdAt
    ) {
    }
}
