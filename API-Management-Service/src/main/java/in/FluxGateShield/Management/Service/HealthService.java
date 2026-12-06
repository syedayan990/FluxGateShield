package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.DTOs.ResponseDto.HealthResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor     // it is for making constructor and autowired
public class HealthService {

    private final JdbcTemplate jdbcTemplate;

    public String getHealth() {
        String dataBaseStatus = "Down";

        try {
            Integer result = jdbcTemplate.queryForObject("Select 1", Integer.class);

            if (Integer.valueOf(1).equals(result)) {
                dataBaseStatus = "UP";
            }
        } catch (Exception e) {
            System.out.println("Health chack is failed" + e.getMessage());
        }
        return dataBaseStatus;
    }
}
