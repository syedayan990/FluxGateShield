package in.FluxGateShield.Management.Entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * A usage tier of ONE organization, e.g. FREE (60/min, 1 000/day) or PRO (600/min, no daily limit).
 * A null limit means "no limit for that window".
 */
@Entity
@Table(name = "consumer_plans")
@Getter
@Setter
@NoArgsConstructor
public class ConsumerPlan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    private String name;
    private String description;

    private Integer requestsPerMinute;
    private Integer requestsPerDay;
    private Integer requestsPerMonth;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
