package in.FluxGateShield.Management.Entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Somebody who calls the tenant's APIs through the gateway: a mobile app, a partner company, a script...
 * <p>
 * A consumer proves who it is with an API key (api_keys table) or with an OAuth JWT
 * whose client id equals {@link #jwtClientId}. Its plan decides its quota.
 */
@Entity
@Table(name = "api_consumers")
@Getter
@Setter
@NoArgsConstructor
public class ApiConsumer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_id", nullable = false)
    private ConsumerPlan plan;

    private String name;
    private String description;
    private String jwtClientId;
    private boolean enabled;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
