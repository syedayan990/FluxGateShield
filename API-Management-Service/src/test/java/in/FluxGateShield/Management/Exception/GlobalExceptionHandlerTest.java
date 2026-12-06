package in.FluxGateShield.Management.Exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Client mistakes must be 4xx (not 500), and a real 500 must not leak exception details. No Spring context, no DB. */
class GlobalExceptionHandlerTest {

    @RestController
    static class ProbeController {
        @PostMapping("/probe/json")
        String json(@RequestBody Map<String, Object> body) {
            return "ok";
        }

        @GetMapping("/probe/item/{id}")
        String item(@PathVariable Long id) {
            return "ok";
        }

        @GetMapping("/probe/boom")
        String boom() {
            throw new IllegalStateException("internal detail jdbc:mysql://db-host secret-value");
        }

        @GetMapping("/probe/api")
        String api() {
            throw new ApiException(HttpStatus.CONFLICT, "Route already exists");
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void malformedJsonIs400() throws Exception {
        mvc.perform(post("/probe/json").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed or missing request body"));
    }

    @Test
    void typeMismatchIs400() throws Exception {
        mvc.perform(get("/probe/item/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for parameter 'id'"));
    }

    @Test
    void wrongMethodIs405() throws Exception {
        mvc.perform(put("/probe/item/1")).andExpect(status().isMethodNotAllowed());
    }

    @Test
    void unsupportedMediaTypeIs415() throws Exception {
        mvc.perform(post("/probe/json").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void unknownPathIs404() throws Exception {
        mvc.perform(get("/probe/does-not-exist")).andExpect(status().isNotFound());
    }

    @Test
    void apiExceptionKeepsItsStatusAndMessage() throws Exception {
        mvc.perform(get("/probe/api"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Route already exists"));
    }

    @Test
    void unexpectedErrorIs500WithoutLeakingDetails() throws Exception {
        mvc.perform(get("/probe/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Unexpected server error"))
                .andExpect(content().string(not(containsString("secret-value"))))
                .andExpect(content().string(not(containsString("jdbc:"))));
    }
}
