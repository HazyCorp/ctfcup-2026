package ctf.waterchip.operator.dto;

import ctf.waterchip.operator.OperatorService;

public record AuthResponse(OperatorResponse operator, String token) {

    public static AuthResponse from(OperatorService.AuthResult result) {
        return new AuthResponse(OperatorResponse.from(result.operator()), result.token());
    }
}
