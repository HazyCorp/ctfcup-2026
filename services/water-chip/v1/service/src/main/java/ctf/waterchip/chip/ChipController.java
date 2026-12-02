package ctf.waterchip.chip;

import java.util.List;

import ctf.waterchip.chip.dto.AssignFirmwareRequest;
import ctf.waterchip.chip.dto.ChipViews;
import ctf.waterchip.chip.dto.CreateChipRequest;
import ctf.waterchip.chip.dto.InstallChipRequest;
import ctf.waterchip.chip.dto.UpdateChipRequest;
import ctf.waterchip.common.ApiException;
import ctf.waterchip.operator.CurrentOperator;
import ctf.waterchip.operator.Operator;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/chips")
public class ChipController {

    private final ChipService chipService;

    public ChipController(ChipService chipService) {
        this.chipService = chipService;
    }

    @PostMapping
    public ResponseEntity<ChipViews.Maintenance> create(@CurrentOperator Operator operator,
                                                        @Valid @RequestBody CreateChipRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(chipService.create(operator, request));
    }

    @GetMapping
    public List<ChipViews.Summary> listOwn(@CurrentOperator Operator operator) {
        return chipService.listOwn(operator);
    }

    @GetMapping("/{chipId}")
    public Object view(@CurrentOperator Operator operator, @PathVariable long chipId,
                       @RequestParam(defaultValue = "summary") String view) {
        return switch (view) {
            case "summary" -> chipService.summaryView(chipId);
            case "technical" -> chipService.technicalView(chipId);
            case "maintenance" -> chipService.maintenanceView(chipId, operator);
            default -> throw ApiException.badRequest("Unknown view: " + view);
        };
    }

    @PatchMapping("/{chipId}")
    public ChipViews.Technical patch(@CurrentOperator Operator operator, @PathVariable long chipId,
                                     @Valid @RequestBody UpdateChipRequest request) {
        return chipService.patch(chipId, operator, request);
    }

    @PostMapping("/{chipId}/firmware")
    public ChipViews.Technical assignFirmware(@CurrentOperator Operator operator,
                                              @PathVariable long chipId,
                                              @Valid @RequestBody AssignFirmwareRequest request) {
        return chipService.assignFirmware(chipId, operator, request);
    }

    @PostMapping("/{chipId}/install")
    public ChipViews.Technical install(@CurrentOperator Operator operator, @PathVariable long chipId,
                                       @Valid @RequestBody InstallChipRequest request) {
        return chipService.install(chipId, operator, request);
    }

    @PostMapping("/{chipId}/activate")
    public ChipViews.Technical activate(@CurrentOperator Operator operator, @PathVariable long chipId) {
        return chipService.activate(chipId, operator);
    }

    @PostMapping("/{chipId}/maintenance")
    public ChipViews.Technical toMaintenance(@CurrentOperator Operator operator, @PathVariable long chipId) {
        return chipService.toMaintenance(chipId, operator);
    }

    @PostMapping("/{chipId}/decommission")
    public ChipViews.Technical decommission(@CurrentOperator Operator operator, @PathVariable long chipId) {
        return chipService.decommission(chipId, operator);
    }
}
