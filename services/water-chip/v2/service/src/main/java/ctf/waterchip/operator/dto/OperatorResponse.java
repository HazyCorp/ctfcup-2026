package ctf.waterchip.operator.dto;

import java.time.OffsetDateTime;

import ctf.waterchip.operator.Operator;

public record OperatorResponse(long id, String callsign, OffsetDateTime createdAt) {

    public static OperatorResponse from(Operator operator) {
        return new OperatorResponse(operator.id(), operator.callsign(), operator.createdAt());
    }
}
