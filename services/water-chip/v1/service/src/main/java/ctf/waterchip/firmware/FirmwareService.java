package ctf.waterchip.firmware;

import java.util.List;

import ctf.waterchip.chip.ChipModel;
import ctf.waterchip.chip.PurificationMode;
import ctf.waterchip.common.ApiException;
import ctf.waterchip.common.ErrorCodes;
import ctf.waterchip.firmware.dto.FirmwareResponse;
import org.springframework.stereotype.Service;

@Service
public class FirmwareService {

    private final FirmwareRepository firmware;

    public FirmwareService(FirmwareRepository firmware) {
        this.firmware = firmware;
    }

    public List<FirmwareResponse> list(String model, String mode) {
        if (model != null) {
            parseEnum(ChipModel.class, model, "model");
        }
        if (mode != null) {
            parseEnum(PurificationMode.class, mode, "mode");
        }
        return firmware.findAll(model, mode).stream().map(FirmwareResponse::from).toList();
    }

    public FirmwareResponse get(long firmwareId) {
        return FirmwareResponse.from(loadFirmware(firmwareId));
    }

    public Firmware loadFirmware(long firmwareId) {
        return firmware.findById(firmwareId)
                .orElseThrow(() -> ApiException.notFound(ErrorCodes.FIRMWARE_NOT_FOUND,
                        "Firmware was not found"));
    }

    private <E extends Enum<E>> E parseEnum(Class<E> type, String value, String field) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("Unknown " + field + ": " + value);
        }
    }
}
