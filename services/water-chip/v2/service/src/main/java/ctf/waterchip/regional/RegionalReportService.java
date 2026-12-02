package ctf.waterchip.regional;

import java.util.List;

import ctf.waterchip.common.AccessService;
import ctf.waterchip.common.ApiException;
import ctf.waterchip.common.ErrorCodes;
import ctf.waterchip.operator.Operator;
import ctf.waterchip.regional.dto.RegionalReportDtos;
import ctf.waterchip.station.Station;
import ctf.waterchip.station.StationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegionalReportService {

    private static final String REPORT_NOT_FOUND_MESSAGE = "Regional report was not found";

    private final StationRepository stations;
    private final RegionalReportRepository reports;
    private final AccessService access;

    public RegionalReportService(StationRepository stations, RegionalReportRepository reports,
                                 AccessService access) {
        this.stations = stations;
        this.reports = reports;
        this.access = access;
    }

    @Transactional
    public RegionalReportDtos.FullReport create(Operator operator, long stationId) {
        Station station = stations.findById(stationId)
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.STATION_NOT_FOUND,
                        "Station was not found"));
        access.requireOwnership(station.ownerId(), operator, ErrorCodes.STATION_NOT_FOUND,
                "Station was not found");

        List<RegionalReportRow> rows = reports.collectRows(operator.id(), station.region());
        RegionalReport report = reports.insertReport(operator.id(), station.id(), station.region());
        reports.insertRows(report.id(), rows);
        return toFull(report, rows);
    }

    public RegionalReportDtos.SummaryList list(Operator operator) {
        return new RegionalReportDtos.SummaryList(
                reports.findByOwner(operator.id()).stream()
                        .map(RegionalReportDtos.Summary::from).toList());
    }

    public RegionalReportDtos.FullReport get(Operator operator, long reportId) {
        RegionalReport report = reports.findReportById(reportId)
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.REPORT_NOT_FOUND,
                        REPORT_NOT_FOUND_MESSAGE));
        access.requireOwnership(report.ownerId(), operator, ErrorCodes.REPORT_NOT_FOUND,
                REPORT_NOT_FOUND_MESSAGE);
        return toFull(report, reports.findRows(report.id()));
    }

    private RegionalReportDtos.FullReport toFull(RegionalReport report,
                                                 List<RegionalReportRow> rows) {
        return new RegionalReportDtos.FullReport(report.id(), report.sourceStationId(),
                report.region(), rows.stream().map(RegionalReportDtos.Row::from).toList(),
                report.createdAt());
    }
}
