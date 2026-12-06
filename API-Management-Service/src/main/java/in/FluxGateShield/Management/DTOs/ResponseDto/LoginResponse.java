
package in.FluxGateShield.Management.DTOs.ResponseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class LoginResponse {

    private String token;
    private String tokenType;
    private Long userId;
    private Long expireInSeconds;
    private String role;
    private Long organizationId;
}
