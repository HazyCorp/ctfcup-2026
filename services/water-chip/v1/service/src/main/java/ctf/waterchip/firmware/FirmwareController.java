package ctf.waterchip.firmware;

import java.util.List;

import ctf.waterchip.firmware.dto.FirmwareResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/firmware")
public class FirmwareController {

    private final FirmwareService firmwareService;

    public FirmwareController(FirmwareService firmwareService) {
        this.firmwareService = firmwareService;
    }

    @GetMapping
    public List<FirmwareResponse> list(@RequestParam(required = false) String model,
                                       @RequestParam(required = false) String mode) {
        return firmwareService.list(model, mode);
    }

    @GetMapping("/{firmwareId}")
    public FirmwareResponse get(@PathVariable long firmwareId) {
        return firmwareService.get(firmwareId);
    }
}
