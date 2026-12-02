package ctf.waterchip.firmware.dto;

import java.util.List;

import ctf.waterchip.firmware.Firmware;

public record FirmwareResponse(
        long id,
        String version,
        String compatibleModel,
        boolean deprecated,
        String releaseNotes,
        List<String> supportedModes
) {

    public static FirmwareResponse from(Firmware firmware) {
        return new FirmwareResponse(firmware.id(), firmware.version(), firmware.compatibleModel(),
                firmware.deprecated(), firmware.releaseNotes(), firmware.modes());
    }
}
