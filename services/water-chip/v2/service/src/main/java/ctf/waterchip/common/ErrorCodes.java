package ctf.waterchip.common;

public final class ErrorCodes {

    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    public static final String UNAUTHORIZED = "UNAUTHORIZED";
    public static final String FORBIDDEN = "FORBIDDEN";
    public static final String OPERATOR_NOT_FOUND = "OPERATOR_NOT_FOUND";
    public static final String CALLSIGN_TAKEN = "CALLSIGN_TAKEN";
    public static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    public static final String STATION_NOT_FOUND = "STATION_NOT_FOUND";
    public static final String CHIP_NOT_FOUND = "CHIP_NOT_FOUND";
    public static final String FIRMWARE_NOT_FOUND = "FIRMWARE_NOT_FOUND";
    public static final String REPORT_NOT_FOUND = "REPORT_NOT_FOUND";
    public static final String INCIDENT_NOT_FOUND = "INCIDENT_NOT_FOUND";
    public static final String INCOMPATIBLE_FIRMWARE = "INCOMPATIBLE_FIRMWARE";
    public static final String INVALID_CHIP_STATE = "INVALID_CHIP_STATE";
    public static final String INVALID_INCIDENT_STATE = "INVALID_INCIDENT_STATE";
    public static final String INVALID_TIME_RANGE = "INVALID_TIME_RANGE";
    public static final String TELEMETRY_UNAVAILABLE = "TELEMETRY_UNAVAILABLE";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";

    private ErrorCodes() {
    }
}
