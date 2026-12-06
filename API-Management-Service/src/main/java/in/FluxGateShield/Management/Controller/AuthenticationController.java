package in.FluxGateShield.Management.Controller;

import in.FluxGateShield.Management.DTOs.RequestDto.LoginRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.LoginResponse;
import in.FluxGateShield.Management.Exception.ApiException;
import in.FluxGateShield.Management.Service.AuthenticationService;
import in.FluxGateShield.Management.Service.LoginAttemptLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthenticationController {

    private final AuthenticationService authenticationService;
    private final LoginAttemptLimiter loginAttemptLimiter;   // SECURITY FIX (B9)

    public AuthenticationController(AuthenticationService authenticationService, LoginAttemptLimiter loginAttemptLimiter) {
        this.authenticationService = authenticationService;
        this.loginAttemptLimiter = loginAttemptLimiter;
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest loginRequest, HttpServletRequest request) {
        // BUG FIX (B9): limit failed logins. Direct TCP peer only (Management does not trust X-Forwarded-For).
        String clientIp = request.getRemoteAddr();
        loginAttemptLimiter.checkAllowed(loginRequest.getUsername(), clientIp);   // 429 even for a correct password
        try {
            LoginResponse response = authenticationService.login(loginRequest);
            loginAttemptLimiter.recordSuccess(loginRequest.getUsername(), clientIp);
            return ResponseEntity.status(HttpStatus.OK).body(response);
        } catch (ApiException exception) {
            if (exception.getStatus() == HttpStatus.UNAUTHORIZED) {   // wrong password OR unknown user (same 401)
                loginAttemptLimiter.recordFailure(loginRequest.getUsername(), clientIp);
            }
            throw exception;
        }
    }
}
