package in.FluxGateShield.Management.Controller;

import in.FluxGateShield.Management.DTOs.RequestDto.LoginRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.LoginResponse;
import in.FluxGateShield.Management.Exception.ApiException;
import in.FluxGateShield.Management.Exception.GlobalExceptionHandler;
import in.FluxGateShield.Management.Service.AuthenticationService;
import in.FluxGateShield.Management.Service.LoginAttemptLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B9 through the real controller + GlobalExceptionHandler (AuthenticationService mocked, no DB). */
class LoginRateLimitTest {

    private final AuthenticationService authentication = mock(AuthenticationService.class);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new AuthenticationController(authentication, new LoginAttemptLimiter(5, 900, 20, 60)))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void sixthAttemptIs429WithRetryAfterAndCorrectPasswordIsBlockedToo() throws Exception {
        when(authentication.login(argThat(r -> r != null && "wrong".equals(r.getPassword()))))
                .thenThrow(new ApiException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));
        for (int i = 0; i < 5; i++) {
            login("alice", "wrong").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.message").value("Invalid credentials"));
        }
        login("alice", "wrong")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "900"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.message").value("Too many failed login attempts, try again later"));
        login("alice", "correct").andExpect(status().isTooManyRequests());
        verify(authentication, never()).login(argThat(r -> r != null && "correct".equals(r.getPassword())));
    }

    @Test
    void unknownUserCountsLikeWrongPasswordAndKeepsSameMessage() throws Exception {
        when(authentication.login(any(LoginRequest.class))).thenThrow(new ApiException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));
        for (int i = 0; i < 5; i++) {
            login("nobody", "x").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.message").value("Invalid credentials"));
        }
        login("nobody", "x").andExpect(status().isTooManyRequests());
    }

    @Test
    void inactiveOrganizationIsNotCountedAsFailure() throws Exception {
        when(authentication.login(any(LoginRequest.class))).thenThrow(new ApiException(HttpStatus.FORBIDDEN, "Organization is not active"));
        for (int i = 0; i < 7; i++) {
            login("bob", "right").andExpect(status().isForbidden());
        }
    }

    @Test
    void successfulLoginStillReturns200() throws Exception {
        when(authentication.login(any(LoginRequest.class))).thenReturn(new LoginResponse("t", "Bearer", 1L, 3600L, "PLATFORM_ADMIN", null));
        login("admin", "right").andExpect(status().isOk());
    }

    private ResultActions login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
    }
}
