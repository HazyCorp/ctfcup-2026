package ctf.waterchip.operator;

import java.util.Locale;

import ctf.waterchip.common.ApiException;
import ctf.waterchip.common.ErrorCodes;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperatorService {

    private final OperatorRepository operators;
    private final SessionService sessionService;
    private final BCryptPasswordEncoder passwordEncoder;

    public OperatorService(OperatorRepository operators, SessionService sessionService,
                           BCryptPasswordEncoder passwordEncoder) {
        this.operators = operators;
        this.sessionService = sessionService;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public AuthResult register(String callsign, String password) {
        String normalized = normalize(callsign);
        if (operators.findByNormalizedCallsign(normalized).isPresent()) {
            throw ApiException.conflict(ErrorCodes.CALLSIGN_TAKEN, "Callsign is already taken");
        }
        Operator operator;
        try {
            operator = operators.insert(callsign, normalized, passwordEncoder.encode(password));
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict(ErrorCodes.CALLSIGN_TAKEN, "Callsign is already taken");
        }
        return new AuthResult(operator, sessionService.createSession(operator.id()));
    }

    public AuthResult login(String callsign, String password) {
        Operator operator = operators.findByNormalizedCallsign(normalize(callsign))
                .filter(o -> passwordEncoder.matches(password, o.passwordHash()))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
                        ErrorCodes.INVALID_CREDENTIALS, "Invalid callsign or password"));
        return new AuthResult(operator, sessionService.createSession(operator.id()));
    }

    static String normalize(String callsign) {
        return callsign.toLowerCase(Locale.ROOT);
    }

    public record AuthResult(Operator operator, String token) {
    }
}
