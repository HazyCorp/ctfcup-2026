package ctf.waterchip.operator;

import ctf.waterchip.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String ATTR_OPERATOR = "ctf.waterchip.currentOperator";
    public static final String ATTR_TOKEN = "ctf.waterchip.sessionToken";

    private final SessionService sessionService;

    public AuthInterceptor(SessionService sessionService) {
        this.sessionService = sessionService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ") || header.length() <= "Bearer ".length()) {
            throw ApiException.unauthorized("Authentication is required");
        }
        String token = header.substring("Bearer ".length());
        Operator operator = sessionService.authenticate(token)
                .orElseThrow(() -> ApiException.unauthorized("Session is invalid or expired"));
        request.setAttribute(ATTR_OPERATOR, operator);
        request.setAttribute(ATTR_TOKEN, token);
        return true;
    }
}
