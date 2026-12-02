package ctf.waterchip.operator;

import ctf.waterchip.operator.dto.AuthResponse;
import ctf.waterchip.operator.dto.LoginRequest;
import ctf.waterchip.operator.dto.OperatorResponse;
import ctf.waterchip.operator.dto.RegisterRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/operators")
public class OperatorController {

    private final OperatorService operatorService;
    private final SessionService sessionService;

    public OperatorController(OperatorService operatorService, SessionService sessionService) {
        this.operatorService = operatorService;
        this.sessionService = sessionService;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        OperatorService.AuthResult result = operatorService.register(request.callsign(), request.password());
        return ResponseEntity.status(HttpStatus.CREATED).body(AuthResponse.from(result));
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return AuthResponse.from(operatorService.login(request.callsign(), request.password()));
    }

    @GetMapping("/me")
    public OperatorResponse me(@CurrentOperator Operator operator) {
        return OperatorResponse.from(operator);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        String token = (String) request.getAttribute(AuthInterceptor.ATTR_TOKEN);
        sessionService.logout(token);
        return ResponseEntity.noContent().build();
    }
}
