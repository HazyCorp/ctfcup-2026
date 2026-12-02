package ctf.waterchip.operator;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

import ctf.waterchip.common.Times;
import org.springframework.stereotype.Service;

@Service
public class SessionService {

    private static final Duration SESSION_TTL = Duration.ofHours(24);

    private final SessionRepository sessions;
    private final OperatorRepository operators;
    private final SecureRandom random = new SecureRandom();

    public SessionService(SessionRepository sessions, OperatorRepository operators) {
        this.sessions = sessions;
        this.operators = operators;
    }

    public String createSession(long operatorId) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.insert(sha256Hex(token), operatorId, Times.now().plus(SESSION_TTL));
        return token;
    }

    public Optional<Operator> authenticate(String token) {
        Optional<Session> session = sessions.findByTokenHash(sha256Hex(token));
        if (session.isEmpty() || session.get().expiresAt().isBefore(Times.now())) {
            return Optional.empty();
        }
        return operators.findById(session.get().operatorId());
    }

    public void logout(String token) {
        sessions.deleteByTokenHash(sha256Hex(token));
    }

    static String sha256Hex(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
