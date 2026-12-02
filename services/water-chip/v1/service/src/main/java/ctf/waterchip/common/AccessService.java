package ctf.waterchip.common;

import ctf.waterchip.operator.Operator;
import org.springframework.stereotype.Service;

@Service
public class AccessService {

    public void requireOwnership(long ownerId, Operator operator, String notFoundCode, String notFoundMessage) {
        if (ownerId != operator.id()) {
            throw ApiException.notFound(notFoundCode, notFoundMessage);
        }
    }
}
