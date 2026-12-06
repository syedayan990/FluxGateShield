package in.FluxGateShield.Management.Entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * One secret key of a consumer. We NEVER store the key itself, only its SHA-256 hash
 * (like a password). If the database leaks, the keys still cannot be used.
 */
@Entity
@Table(name = "api_keys")
@Getter
@Setter
@NoArgsConstructor
public class ApiKey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "consumer_id", nullable = false)
    private ApiConsumer consumer;

    private String label;
    private String keyPrefix;
    private String keyHash;

    @Enumerated(EnumType.STRING)
    private ApiKeyStatus status;

    private LocalDateTime expiresAt;
    private LocalDateTime createdAt;
    private LocalDateTime revokedAt;
}
