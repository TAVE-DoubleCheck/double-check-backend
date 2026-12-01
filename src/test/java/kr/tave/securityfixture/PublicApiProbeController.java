package kr.tave.securityfixture;

import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/** 보안 테스트 전용. 앱 스캔 범위 밖에 있어 실제 API에 등록되지 않는다. */
@RestController
public class PublicApiProbeController {
    @RequestMapping(value = {
            "/api/products", "/api/products/security-probe",
            "/api/simulator", "/api/simulator/security-probe",
            "/api/recommendations", "/api/recommendations/security-probe",
            "/api/me/recommendations", "/api/me/wishlist", "/api/admin/security-probe"
    }, method = {RequestMethod.GET, RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
    public String probe() {
        return "ok";
    }
}
