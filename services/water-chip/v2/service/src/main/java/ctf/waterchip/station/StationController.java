package ctf.waterchip.station;

import java.util.List;

import ctf.waterchip.operator.CurrentOperator;
import ctf.waterchip.operator.Operator;
import ctf.waterchip.station.dto.CreateStationRequest;
import ctf.waterchip.station.dto.PatchStationRequest;
import ctf.waterchip.station.dto.StationCardResponse;
import ctf.waterchip.station.dto.StationResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stations")
public class StationController {

    private final StationService stationService;

    public StationController(StationService stationService) {
        this.stationService = stationService;
    }

    @PostMapping
    public ResponseEntity<StationResponse> create(@CurrentOperator Operator operator,
                                                  @Valid @RequestBody CreateStationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(stationService.create(operator, request));
    }

    @GetMapping
    public List<StationResponse> list() {
        return stationService.list();
    }

    @GetMapping("/{stationId}")
    public StationCardResponse card(@PathVariable long stationId) {
        return stationService.card(stationId);
    }

    @PatchMapping("/{stationId}")
    public StationResponse patch(@CurrentOperator Operator operator, @PathVariable long stationId,
                                 @Valid @RequestBody PatchStationRequest request) {
        return stationService.patch(stationId, operator, request);
    }
}
