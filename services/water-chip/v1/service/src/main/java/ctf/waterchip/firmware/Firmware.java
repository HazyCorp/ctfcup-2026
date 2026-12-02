package ctf.waterchip.firmware;

import java.util.List;

public record Firmware(
        long id,
        String version,
        String compatibleModel,
        boolean deprecated,
        String releaseNotes,
        List<String> modes
) {
}
